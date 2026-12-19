package com.aryan.custudentportal.data

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.withTransaction
import com.aryan.custudentportal.domain.CuimsParser
import com.aryan.custudentportal.domain.ParseResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private val Context.ds by preferencesDataStore("settings")

data class Profile(
    val name: String = "", val section: String = "", val course: String = "",
    val mentor: String = "", val uid: String = "", val photoPath: String = "",
    val darkTheme: Boolean = true, val basicTarget: Int = 75,
    val cgpaHidden: Boolean = false, val loggedIn: Boolean = false
)

class Prefs(private val context: Context) {
    private val officialCgpaKey = doublePreferencesKey("lastReportedCuimsCgpa")
    val officialCgpa: Flow<Double?> = context.ds.data.map { p -> p[officialCgpaKey] }
    suspend fun saveOfficialCgpa(value: Double) {
        if (value in 0.0..10.0) context.ds.edit { it[officialCgpaKey] = value }
    }
    suspend fun clearOfficialCgpa() = context.ds.edit { it.remove(officialCgpaKey) }

    private val cuimsHostKey = stringPreferencesKey("preferredCuimsHost")
    val preferredCuimsHost: Flow<String> = context.ds.data.map { p ->
        if (p[cuimsHostKey] == "uims.cuchd.in") "uims.cuchd.in" else "students.cuchd.in"
    }
    suspend fun saveCuimsHost(host: String) {
        if (host != "uims.cuchd.in" && host != "students.cuchd.in") return
        context.ds.edit { it[cuimsHostKey] = host }
    }

    val profile: Flow<Profile> = context.ds.data.map { p ->
        Profile(
            p[stringPreferencesKey("name")] ?: "", p[stringPreferencesKey("section")] ?: "",
            p[stringPreferencesKey("course")] ?: "", p[stringPreferencesKey("mentor")] ?: "",
            p[stringPreferencesKey("uid")] ?: "", p[stringPreferencesKey("photo")] ?: "",
            p[booleanPreferencesKey("dark")] ?: true, p[intPreferencesKey("target")] ?: 75,
            p[booleanPreferencesKey("cgpaHidden")] ?: false,
            p[booleanPreferencesKey("loggedIn")] ?: false
        )
    }
    suspend fun save(p: Profile) = context.ds.edit {
        it[stringPreferencesKey("name")] = p.name; it[stringPreferencesKey("section")] = p.section
        it[stringPreferencesKey("course")] = p.course; it[stringPreferencesKey("mentor")] = p.mentor
        it[stringPreferencesKey("uid")] = p.uid; it[stringPreferencesKey("photo")] = p.photoPath
        it[booleanPreferencesKey("dark")] = p.darkTheme; it[intPreferencesKey("target")] = p.basicTarget
        it[booleanPreferencesKey("cgpaHidden")] = p.cgpaHidden
        it[booleanPreferencesKey("loggedIn")] = p.loggedIn
    }
    suspend fun saveUid(uid: String) = context.ds.edit {
        it[stringPreferencesKey("uid")] = uid
    }
    suspend fun savePhotoPath(path: String) = context.ds.edit {
        it[stringPreferencesKey("photo")] = path
    }
    suspend fun clear() = context.ds.edit { it.clear() }
}

class Repo(private val db: PortalDb) {
    private val dao = db.dao()
    val summaries = dao.subjectSummaries()
    val subjects = dao.subjects()
    val slots = dao.slots()
    val records = dao.records()
    val officialAttendanceRecords = dao.officialAttendanceHistory().map { events ->
        events.map { e -> AttendanceRecord(subjectId = e.subjectId, date = e.date,
            status = e.status, source = "cuims-history", updatedAt = 0L) }
    }
    val assessments = dao.assessments()
    val marksSummaries = dao.marksSummaries()
    val results = dao.results()
    val lastSync = dao.lastSync()
    fun moduleItems(kind: String) = dao.moduleItems(kind)
    val allModuleItems = dao.allModuleItems()

    private suspend fun subjectIdFor(name: String, code: String, source: String): Long? {
        val existing = (if (code.isNotBlank()) dao.subjectByCode(code) else null) ?: dao.subjectByName(name)
        if (existing != null) return existing.id
        return dao.insertSubjectIfMissing(Subject(name = name, code = code, source = source)).takeIf { it > 0 }
    }

    suspend fun upsertLocalSubject(subject: Subject): Boolean = db.withTransaction {
        val current = if (subject.id == 0L) null else dao.subjectById(subject.id)
        if (subject.id != 0L && current == null) return@withTransaction false
        if (current?.source == OFFICIAL_ATTENDANCE_SOURCE) return@withTransaction false
        val byCode = dao.subjectByStoredCode(subject.code)
        val byName = dao.subjectByName(subject.name)
        if (listOfNotNull(byCode, byName).any { it.id != subject.id }) return@withTransaction false
        val local = subject.copy(
            source = current?.source ?: "manual",
            baseAttended = current?.baseAttended ?: 0,
            baseTotal = current?.baseTotal ?: 0
        )
        if (current == null) dao.insertSubjectIfMissing(local) > 0
        else {
            dao.updateSubject(local)
            true
        }
    }

    suspend fun deleteLocalSubject(id: Long): Boolean = db.withTransaction {
        val subject = dao.subjectById(id) ?: return@withTransaction false
        if (subject.source == OFFICIAL_ATTENDANCE_SOURCE) return@withTransaction false
        dao.deleteSubject(subject)
        true
    }

    /** Only verified portal reads update attendance. Both upward and downward corrections are exact. */
    suspend fun importParsed(r: ParseResult, origin: ImportSource): Int =
        withContext(Dispatchers.IO) {
            var count = 0
            val source = origin.tag
            db.withTransaction {
                for (a in r.attendance.takeIf { origin.verifiedPortal }.orEmpty()) {
                    if (!a.exactCounts || a.total < 0 || a.attended !in 0..a.total) continue
                    val existing = (if (a.code.isNotBlank()) dao.subjectByCode(a.code) else null) ?: dao.subjectByName(a.name)
                    if (existing == null) {
                        val inserted = dao.insertSubjectIfMissing(Subject(name = a.name, code = a.code,
                            baseAttended = a.attended, baseTotal = a.total, source = OFFICIAL_ATTENDANCE_SOURCE))
                        if (inserted <= 0) continue
                    } else {
                        dao.updateSubject(existing.copy(
                            name = a.name.ifBlank { existing.name },
                            code = a.code.ifBlank { existing.code },
                            baseAttended = a.attended, baseTotal = a.total, source = OFFICIAL_ATTENDANCE_SOURCE,
                            updatedAt = System.currentTimeMillis()))
                    }
                    count++
                }
                if (origin.verifiedPortal && r.attendanceHistory.isNotEmpty()) {
                    val dated = mutableListOf<OfficialAttendanceEvent>()
                    for (event in r.attendanceHistory) {
                        val subject = if (event.subjectCode.isNotBlank()) {
                            dao.attendanceSubjectCandidatesByCode(event.subjectCode).singleOrNull()
                        } else {
                            dao.attendanceSubjectCandidatesByName(event.subjectName).singleOrNull()
                        } ?: continue
                        if (event.status !in setOf("P", "A", "L", "C", "Q") ||
                            runCatching { java.time.LocalDate.parse(event.date) }.getOrNull()?.toString() != event.date
                        ) continue
                        dated += OfficialAttendanceEvent(subject.id, event.date, event.sessionKey, event.status)
                    }
                    val confirmed = dated.groupBy { Triple(it.subjectId, it.date, it.sessionKey) }
                        .values.mapNotNull { it.distinctBy { event -> event.status }.singleOrNull() }
                    if (confirmed.isNotEmpty()) {
                        dao.saveOfficialAttendanceHistory(confirmed)
                        count += confirmed.size
                    }
                }
                for (s in r.slots) {
                    val sid = subjectIdFor(s.subject, "", source) ?: continue
                    dao.upsertSlot(Slot(subjectId = sid, dayOfWeek = s.day, startMin = s.startMin, endMin = s.endMin,
                        room = s.room, teacher = s.teacher, groupName = s.group, type = s.type,
                        source = if (origin.verifiedPortal) "cuims-timetable" else source))
                    count++
                }
                for (m in r.marks) {
                    val sid = subjectIdFor(m.subject, m.code, source) ?: continue
                    dao.upsertAssessment(Assessment(subjectId = sid, name = m.exam, marks = m.marks,
                        maxMarks = m.maxMarks, source = source))
                    count++
                }
                for (res in r.results) {
                    val existing = (if (res.code.isNotBlank()) dao.resultBySemCode(res.semester, res.code) else null)
                        ?: dao.resultBySemName(res.semester, res.subject)
                    dao.upsertResult(SemesterResult(
                        id = existing?.id ?: 0, semester = res.semester, subjectName = res.subject,
                        code = res.code, grade = res.grade, gradePoint = res.gradePoint,
                        credits = res.credits, source = source))
                    count++
                }
                for (mi in r.moduleItems) {
                    val existing = dao.moduleByKindTitleDate(mi.kind, mi.title, mi.date)
                    if (existing?.source == "cuims-course-plan" && !origin.verifiedPortal) continue
                    val moduleSource = if (origin.verifiedPortal && mi.kind == "syllabus") "cuims-course-plan" else source
                    dao.upsertModuleItem(ModuleItem(
                        id = existing?.id ?: 0, kind = mi.kind, title = mi.title, body = mi.body,
                        date = mi.date, amount = mi.amount, source = moduleSource))
                    count++
                }
                dao.insertSyncLog(SyncLog(source = source, detail = "Imported $count records", count = count))
            }
            count
        }


    /** Delete previously-imported dashboard garbage subjects; manual rows preserved. */
    suspend fun cleanGarbageSubjects(): Int = withContext(Dispatchers.IO) {
        var removed = 0
        db.withTransaction {
            for (sub in dao.subjectsOnce()) {
                if (sub.source != OFFICIAL_ATTENDANCE_SOURCE && CuimsParser.isGarbageSubject(sub.name, sub.code, sub.source)) {
                    dao.deleteSubject(sub); removed++
                }
            }
        }
        removed
    }

    suspend fun clearAll() = withContext(Dispatchers.IO) {
        db.withTransaction { dao.clearSubjects(); dao.clearModules(); dao.clearResults(); dao.clearSync() }
    }

    suspend fun exportJson(): String = withContext(Dispatchers.IO) {
        val root = JSONObject(); root.put("app", "cu-student-portal"); root.put("version", 1)
        root.put("exported_at", System.currentTimeMillis())
        root.put("subjects", JSONArray(dao.subjectsOnce().map { JSONObject().put("name", it.name).put("code", it.code)
            .put("credits", it.credits).put("teacher", it.teacher).put("leaves", it.leaves)
            .put("baseAttended", it.baseAttended).put("baseTotal", it.baseTotal).put("source", it.source) }))
        val subjName = dao.subjectsOnce().associate { it.id to it.name }
        root.put("slots", JSONArray(dao.slotsOnce().map { JSONObject().put("subject", subjName[it.subjectId] ?: "")
            .put("day", it.dayOfWeek).put("startMin", it.startMin).put("endMin", it.endMin).put("room", it.room)
            .put("teacher", it.teacher).put("teacherCode", it.teacherCode).put("group", it.groupName).put("type", it.type) }))
        root.put("assessments", JSONArray(dao.assessmentsOnce().map { JSONObject().put("subject", subjName[it.subjectId] ?: "")
            .put("name", it.name).put("marks", it.marks).put("maxMarks", it.maxMarks).put("date", it.date) }))
        root.put("results", JSONArray(dao.resultsOnce().map { JSONObject().put("semester", it.semester)
            .put("subjectName", it.subjectName).put("code", it.code).put("grade", it.grade)
            .put("gradePoint", it.gradePoint).put("credits", it.credits) }))
        root.put("modules", JSONArray(dao.modulesOnce().map { JSONObject().put("kind", it.kind).put("title", it.title)
            .put("body", it.body).put("date", it.date).put("amount", it.amount).put("paid", it.paid).put("status", it.status) }))
        root.toString(2)
    }

    suspend fun importJson(json: String): Int = withContext(Dispatchers.IO) {
        val root = JSONObject(json); var count = 0
        db.withTransaction {
            val subs = root.optJSONArray("subjects") ?: JSONArray()
            for (i in 0 until subs.length()) { val o = subs.getJSONObject(i)
                val name = o.optString("name"); if (name.isBlank()) continue
                val code = o.optString("code")
                val ex = (if (code.isNotBlank()) dao.subjectByCode(code) else null) ?: dao.subjectByName(name)
                if (ex?.source == OFFICIAL_ATTENDANCE_SOURCE) continue
                val s = Subject(id = ex?.id ?: 0, name = name, code = code, credits = o.optInt("credits", 3),
                    teacher = o.optString("teacher"), leaves = o.optInt("leaves"),
                    baseAttended = o.optInt("baseAttended"), baseTotal = o.optInt("baseTotal"), source = "import")
                val codeOwner = dao.subjectByStoredCode(code)
                if (codeOwner != null && codeOwner.id != ex?.id) continue
                if (ex == null) {
                    if (dao.insertSubjectIfMissing(s) <= 0) continue
                } else dao.updateSubject(s)
                count++ }
            val slots = root.optJSONArray("slots") ?: JSONArray()
            for (i in 0 until slots.length()) { val o = slots.getJSONObject(i)
                val sid = subjectIdFor(o.optString("subject"), "", "import") ?: continue
                dao.upsertSlot(Slot(subjectId = sid, dayOfWeek = o.optInt("day", 1), startMin = o.optInt("startMin", 540),
                    endMin = o.optInt("endMin", 590), room = o.optString("room"), teacher = o.optString("teacher"),
                    teacherCode = o.optString("teacherCode"), groupName = o.optString("group"),
                    type = o.optString("type", "Lecture"), source = "import")); count++ }
            val asm = root.optJSONArray("assessments") ?: JSONArray()
            for (i in 0 until asm.length()) { val o = asm.getJSONObject(i)
                val sid = subjectIdFor(o.optString("subject"), "", "import") ?: continue
                dao.upsertAssessment(Assessment(subjectId = sid, name = o.optString("name", "Exam"),
                    marks = o.optDouble("marks"), maxMarks = o.optDouble("maxMarks", 100.0),
                    date = o.optString("date"), source = "import")); count++ }
            val res = root.optJSONArray("results") ?: JSONArray()
            for (i in 0 until res.length()) { val o = res.getJSONObject(i)
                dao.upsertResult(SemesterResult(semester = o.optInt("semester", 1), subjectName = o.optString("subjectName"),
                    code = o.optString("code"), grade = o.optString("grade"), gradePoint = o.optDouble("gradePoint"),
                    credits = o.optInt("credits", 3), source = "import")); count++ }
            val mods = root.optJSONArray("modules") ?: JSONArray()
            for (i in 0 until mods.length()) { val o = mods.getJSONObject(i)
                val kind = o.optString("kind", "notices")
                val existing = dao.moduleByKindTitleDate(kind, o.optString("title"), o.optString("date"))
                if (existing?.source == "cuims-course-plan") continue
                dao.upsertModuleItem(ModuleItem(kind = o.optString("kind", "notices"), title = o.optString("title"),
                    body = o.optString("body"), date = o.optString("date"), amount = o.optDouble("amount"),
                    paid = o.optDouble("paid"), status = o.optString("status"), source = "import")); count++ }
            dao.insertSyncLog(SyncLog(source = "import", detail = "JSON import  records", count = count))
        }
        count
    }
}
