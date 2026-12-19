package com.aryan.custudentportal.data

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.withTransaction
import com.aryan.custudentportal.domain.CuimsParser
import com.aryan.custudentportal.domain.ResultEvidence
import com.aryan.custudentportal.domain.ParseResult
import com.aryan.custudentportal.domain.ParsedProfile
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
    /** Merge only the fields in this observation against the latest persisted values,
     * not a possibly unloaded or stale ViewModel snapshot. Other local settings stay unchanged. */
    suspend fun commitImportFields(
        observed: ParsedProfile?, reportedCgpa: Double?, rows: SavedImportRows, origin: ImportSource
    ): PortalSyncReceipt {
        val cgpa = reportedCgpa?.takeIf { origin.verifiedPortal && it in 0.0..10.0 }
        val name = stringPreferencesKey("name")
        val course = stringPreferencesKey("course")
        val section = stringPreferencesKey("section")
        val mentor = stringPreferencesKey("mentor")
        val after = context.ds.edit { values ->
            if (observed != null) {
                val currentName = values[name].orEmpty()
                // Repair only the prior mentor-as-student collision, and only from a verified portal.
                val wrongName = origin.verifiedPortal && observed.name.isNotBlank() && currentName.isNotBlank() &&
                    listOf(values[mentor].orEmpty(), observed.mentor).any {
                        it.isNotBlank() && currentName.equals(it, ignoreCase = true)
                    }
                fun fill(key: Preferences.Key<String>, value: String, replace: Boolean = false) {
                    if (value.isNotBlank() && (values[key].isNullOrBlank() || replace)) values[key] = value
                }
                fill(name, observed.name, wrongName)
                fill(course, observed.course)
                fill(section, observed.section)
                fill(mentor, observed.mentor)
            }
            if (cgpa != null) values[officialCgpaKey] = cgpa
            val fields = confirmedProfileFields(observed, Profile(name = values[name].orEmpty(),
                course = values[course].orEmpty(), section = values[section].orEmpty(), mentor = values[mentor].orEmpty()))
            if (rows.total > 0 || fields.isNotEmpty() || cgpa != null) values[booleanPreferencesKey("loggedIn")] = true
        }
        val confirmed = confirmedProfileFields(observed, Profile(name = after[name].orEmpty(),
            course = after[course].orEmpty(), section = after[section].orEmpty(), mentor = after[mentor].orEmpty()))
        return PortalSyncReceipt(rows, confirmed, cgpa != null && after[officialCgpaKey] == cgpa)
    }

    suspend fun save(p: Profile) = context.ds.edit {
        it[stringPreferencesKey("name")] = p.name; it[stringPreferencesKey("section")] = p.section
        it[stringPreferencesKey("course")] = p.course; it[stringPreferencesKey("mentor")] = p.mentor
        it[stringPreferencesKey("uid")] = p.uid; it[stringPreferencesKey("photo")] = p.photoPath
        it[booleanPreferencesKey("dark")] = p.darkTheme; it[intPreferencesKey("target")] = p.basicTarget
        it[booleanPreferencesKey("cgpaHidden")] = p.cgpaHidden
        it[booleanPreferencesKey("loggedIn")] = p.loggedIn
    }
    /** A previously verified dashboard displayed in the local app, not account identity or session proof. */
    suspend fun rememberLocalDashboard() = context.ds.edit { values ->
        values[booleanPreferencesKey("loggedIn")] = true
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

    private data class SubjectMatch(val existing: Subject? = null, val ambiguous: Boolean = false)
    private val subjectNameWhitespace = Regex("""\s+""")

    private fun subjectNameKey(name: String): String =
        name.trim().replace(subjectNameWhitespace, " ").lowercase()

    private fun subjectCodeKey(code: String): String = code.trim().lowercase()

    private fun verifiedSubjectCodesByName(r: ParseResult): Map<String, Set<String>> = sequence {
        // Conflicting observations are a veto, not authority to create a code.
        // Only the respective write loop can import its actual coded record.
        for (row in r.attendance) yield(row.name to row.code)
        for (row in r.marks) yield(row.subject to row.code)
        for (row in r.attendanceHistory) yield(row.subjectName to row.subjectCode)
        for (row in r.results) yield(row.subject to row.code)
    }.map { (name, code) -> subjectNameKey(name) to subjectCodeKey(code) }
        .filter { (name, code) -> name.isNotBlank() && code.isNotBlank() }
        .groupBy({ it.first }, { it.second })
        .mapValues { (_, codes) -> codes.toSet() }

    // Nonblank code outranks name. An exact, unique blank-code name may be
    // promoted by verified data, but a different reported code is not a match.
    // A code-less row must never attach to an arbitrary one of two same names.
    private suspend fun matchSubject(name: String, code: String, promoteCode: Boolean): SubjectMatch {
        if (code.isNotEmpty()) {
            val matches = dao.attendanceSubjectCandidatesByCode(code)
            if (matches.size > 1) return SubjectMatch(ambiguous = true)
            matches.singleOrNull()?.let { return SubjectMatch(it) }
        }
        if (name.isBlank()) return SubjectMatch(ambiguous = true)
        val matches = dao.attendanceSubjectCandidatesByName(name)
        if (code.isEmpty()) return SubjectMatch(matches.singleOrNull(), ambiguous = matches.size > 1)
        return SubjectMatch(matches.singleOrNull()?.takeIf { promoteCode && it.code.isBlank() })
    }

    private suspend fun subjectIdFor(
        rawName: String, rawCode: String, source: String, promoteCode: Boolean = false
    ): Long? {
        val name = rawName.trim()
        val code = rawCode.trim()
        if (name.isBlank()) return null
        val match = matchSubject(name, code, promoteCode)
        if (match.ambiguous) return null
        val existing = match.existing
        if (existing != null) {
            if (code.isNotBlank() && existing.code.isBlank() &&
                dao.updateSubject(existing.copy(code = code)) != 1
            ) return null
            return existing.id
        }
        return dao.insertSubjectIfMissing(Subject(name = name, code = code, source = source)).takeIf { it > 0 }
    }

    suspend fun upsertLocalSubject(subject: Subject): Boolean = db.withTransaction {
        val current = if (subject.id == 0L) null else dao.subjectById(subject.id)
        if (subject.id != 0L && current == null) return@withTransaction false
        if (current?.source == OFFICIAL_ATTENDANCE_SOURCE) return@withTransaction false
        if (current != null && current.source in setOf(ImportSource.CUIMS_AUTO.tag, ImportSource.CUIMS_REVIEWED.tag) &&
            subjectCodeKey(subject.code) != subjectCodeKey(current.code)
        ) return@withTransaction false
        val code = subject.code.trim()
        val sameCode = if (code.isEmpty()) listOfNotNull(dao.subjectByStoredCode(""))
            else dao.attendanceSubjectCandidatesByCode(code)
        val sameName = dao.attendanceSubjectCandidatesByName(subject.name.trim())
        if ((sameCode + sameName).any { it.id != subject.id }) return@withTransaction false
        val local = subject.copy(
            name = subject.name.trim(), code = code,
            source = current?.source ?: "manual",
            baseAttended = current?.baseAttended ?: 0,
            baseTotal = current?.baseTotal ?: 0
        )
        if (current == null) dao.insertSubjectIfMissing(local) > 0
        else dao.updateSubject(local) == 1
    }

    suspend fun deleteLocalSubject(id: Long): Boolean = db.withTransaction {
        val subject = dao.subjectById(id) ?: return@withTransaction false
        if (subject.source == OFFICIAL_ATTENDANCE_SOURCE) return@withTransaction false
        dao.deleteSubject(subject)
        true
    }

    /** Only verified portal reads update attendance. Both upward and downward corrections are exact. */
    suspend fun importParsed(r: ParseResult, origin: ImportSource): Int = importParsedRows(r, origin).total

    suspend fun importParsedRows(r: ParseResult, origin: ImportSource): SavedImportRows =
        withContext(Dispatchers.IO) {
            val source = origin.tag
            // Preflight the complete verified batch, before an attendance or
            // marks row can give an ambiguous stored name its first code.
            val codesByName = if (origin.verifiedPortal) verifiedSubjectCodesByName(r) else emptyMap()
            fun permitsPromotion(name: String, code: String) =
                codesByName[subjectNameKey(name)]?.singleOrNull() == subjectCodeKey(code)
            val resultCodesBySemesterName = r.results.mapNotNull { row ->
                val name = subjectNameKey(row.subject)
                val code = subjectCodeKey(ResultEvidence.courseCode(row.code))
                if (name.isBlank() || code.isBlank()) null else (row.semester to name) to code
            }.groupBy({ it.first }, { it.second }).mapValues { (_, codes) -> codes.toSet() }
            db.withTransaction {
                val attendance = mutableSetOf<Long>()
                var history = 0
                val timetable = mutableSetOf<Triple<Int, Int, Long>>()
                val marks = mutableSetOf<Pair<Long, String>>()
                val results = mutableSetOf<Long>()
                val modules = mutableMapOf<String, MutableSet<Long>>()
                val startingResults = r.results.map { it.semester }.distinct()
                    .associateWith { dao.resultsForSemester(it) }
                for (a in r.attendance.takeIf { origin.verifiedPortal }.orEmpty()) {
                    if (!a.exactCounts || a.total < 0 || a.attended !in 0..a.total) continue
                    val name = a.name.trim()
                    val code = a.code.trim()
                    val match = matchSubject(name, code, promoteCode = permitsPromotion(name, code))
                    if (match.ambiguous) continue
                    val existing = match.existing
                    if (existing == null) {
                        if (name.isBlank()) continue
                        val inserted = dao.insertSubjectIfMissing(Subject(name = name, code = code,
                            baseAttended = a.attended, baseTotal = a.total, source = OFFICIAL_ATTENDANCE_SOURCE))
                        if (inserted > 0) attendance += inserted
                    } else {
                        val updated = dao.updateSubject(existing.copy(
                            name = name.ifBlank { existing.name },
                            code = existing.code.ifBlank { code },
                            baseAttended = a.attended, baseTotal = a.total, source = OFFICIAL_ATTENDANCE_SOURCE,
                            updatedAt = System.currentTimeMillis()))
                        if (updated == 1) attendance += existing.id
                    }
                }
                if (origin.verifiedPortal && r.attendanceHistory.isNotEmpty()) {
                    val dated = mutableListOf<OfficialAttendanceEvent>()
                    for (event in r.attendanceHistory) {
                        val subject = if (event.subjectCode.isNotBlank()) {
                            dao.attendanceSubjectCandidatesByCode(event.subjectCode.trim()).singleOrNull()
                        } else {
                            dao.attendanceSubjectCandidatesByName(event.subjectName.trim()).singleOrNull()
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
                        history = confirmed.size
                    }
                }
                for (s in r.slots) {
                    val sid = subjectIdFor(s.subject, "", source) ?: continue
                    val written = dao.upsertSlot(Slot(subjectId = sid, dayOfWeek = s.day, startMin = s.startMin, endMin = s.endMin,
                        room = s.room, teacher = s.teacher, groupName = s.group, type = s.type,
                        source = if (origin.verifiedPortal) "cuims-timetable" else source))
                    if (written > 0) timetable += Triple(s.day, s.startMin, sid)
                }
                for (m in r.marks) {
                    val sid = subjectIdFor(m.subject, m.code, source,
                        promoteCode = permitsPromotion(m.subject, m.code)) ?: continue
                    val written = dao.upsertAssessment(Assessment(subjectId = sid, name = m.exam, marks = m.marks,
                        maxMarks = m.maxMarks, source = source))
                    if (written > 0) marks += sid to m.exam
                }
                for (res in r.results) {
                    if (res.semester !in ResultEvidence.terms) continue
                    val name = res.subject.trim()
                    if (name.isBlank()) continue
                    val nameKey = subjectNameKey(name)
                    val code = ResultEvidence.courseCode(res.code)
                    val codeKey = subjectCodeKey(code)
                    val semester = dao.resultsForSemester(res.semester)
                    val sameName = semester.filter { subjectNameKey(it.subjectName) == nameKey }
                    val incomingCodes = resultCodesBySemesterName[res.semester to nameKey].orEmpty()
                    // A same-code refresh can change the display name. That
                    // must not erase conflicting evidence for a later row.
                    val previouslyCodedName = startingResults.getValue(res.semester).any {
                        it.code.isNotBlank() && subjectNameKey(it.subjectName) == nameKey
                    }
                    val existing = if (codeKey.isNotEmpty()) {
                        val exact = semester.filter { subjectCodeKey(ResultEvidence.courseCode(it.code)) == codeKey }
                        if (exact.size > 1) continue // Do not choose arbitrarily among legacy duplicates.
                        exact.singleOrNull() ?: sameName.singleOrNull()?.takeIf {
                            origin.verifiedPortal && it.code.isBlank() && !previouslyCodedName &&
                                incomingCodes.singleOrNull() == codeKey
                        }
                    } else {
                        // A name-only row cannot replace a coded result or become a duplicate
                        // of one seen in this semester, including later in this same import.
                        if (previouslyCodedName || incomingCodes.isNotEmpty() || sameName.size > 1 ||
                            sameName.any { it.code.isNotBlank() }) continue
                        sameName.singleOrNull()
                    }
                    // Never attach an older numeric point to a new letter or erase more
                    // complete stored evidence. A retained row is not a new write receipt.
                    if (existing != null && ((existing.credits >= 0 && res.credits < 0) ||
                            (existing.gradePoint in 0.0..10.0 && res.gradePoint !in 0.0..10.0))) continue
                    val written = dao.upsertResult(SemesterResult(
                        id = existing?.id ?: 0, semester = res.semester, subjectName = name,
                        code = existing?.code?.takeIf { it.isNotBlank() } ?: code,
                        grade = res.grade, gradePoint = res.gradePoint,
                        credits = res.credits, source = source))
                    if (written > 0) results += written
                }
                for (mi in r.moduleItems) {
                    val existing = dao.moduleByKindTitleDate(mi.kind, mi.title, mi.date)
                    if (existing?.source == "cuims-course-plan" && !origin.verifiedPortal) continue
                    val moduleSource = if (origin.verifiedPortal && mi.kind == "syllabus") "cuims-course-plan" else source
                    val written = dao.upsertModuleItem(ModuleItem(
                        id = existing?.id ?: 0, kind = mi.kind, title = mi.title, body = mi.body,
                        date = mi.date, amount = mi.amount, source = moduleSource))
                    if (written > 0) modules.getOrPut(mi.kind) { mutableSetOf() }.add(written)
                }
                // REPLACE can return a new positive row ID for the same unique key.
                // A later observation may replace the first; count surviving identities, not writes.
                val receipt = SavedImportRows(attendance.size, history, timetable.size, marks.size, results.size,
                    modules.mapValues { (_, ids) -> ids.size })
                val count = receipt.total
                if (count > 0) dao.insertSyncLog(SyncLog(source = source,
                    detail = "Imported $count records", count = count))
                receipt
            }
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
        val subjects = dao.subjectsOnce()
        root.put("subjects", JSONArray(subjects.map { JSONObject().put("name", it.name).put("code", it.code)
            .put("credits", it.credits).put("teacher", it.teacher).put("leaves", it.leaves)
            .put("baseAttended", it.baseAttended).put("baseTotal", it.baseTotal).put("source", it.source) }))
        val subjectById = subjects.associateBy { it.id }
        root.put("slots", JSONArray(dao.slotsOnce().map {
            val subject = subjectById[it.subjectId]
            JSONObject().put("subject", subject?.name.orEmpty()).put("subjectCode", subject?.code.orEmpty())
                .put("day", it.dayOfWeek).put("startMin", it.startMin).put("endMin", it.endMin).put("room", it.room)
                .put("teacher", it.teacher).put("teacherCode", it.teacherCode).put("group", it.groupName).put("type", it.type)
        }))
        root.put("assessments", JSONArray(dao.assessmentsOnce().map {
            val subject = subjectById[it.subjectId]
            JSONObject().put("subject", subject?.name.orEmpty()).put("subjectCode", subject?.code.orEmpty())
                .put("name", it.name).put("marks", it.marks).put("maxMarks", it.maxMarks).put("date", it.date)
        }))
        root.put("results", JSONArray(dao.resultsOnce().map { JSONObject().put("semester", it.semester)
            .put("subjectName", it.subjectName).put("code", it.code).put("grade", it.grade)
            .put("gradePoint", it.gradePoint).put("credits", it.credits) }))
        root.put("modules", JSONArray(dao.modulesOnce().map { JSONObject().put("kind", it.kind).put("title", it.title)
            .put("body", it.body).put("date", it.date).put("amount", it.amount).put("paid", it.paid).put("status", it.status) }))
        root.toString(2)
    }

    suspend fun importJson(json: String): Int = mergeJsonBackup(json).added

    /** Merge an explicitly selected local backup into known missing keys only. */
    suspend fun mergeJsonBackup(json: String): BackupMergeReceipt = withContext(Dispatchers.IO) {
        val root = JSONObject(json)
        fun JSONArray.objects(): List<JSONObject> = (0 until length()).map(::getJSONObject)
        db.withTransaction {
            var added = 0
            var kept = 0
            var skipped = 0
            val source = BACKUP_IMPORT_SOURCE
            // A code-less backup child can only reattach to an unambiguous,
            // already code-less parent. A coincident display name is not a code.
            suspend fun childSubject(name: String, code: String): Long? {
                val existing = matchSubject(name, code, promoteCode = false).existing ?: return null
                if (code.isBlank() && existing.code.isNotBlank()) return null
                // The export includes parent subjects. A child with no known parent
                // must not create a default course that never appeared in the file.
                return existing.id
            }

            for (o in (root.optJSONArray("subjects") ?: JSONArray()).objects()) {
                val name = o.optString("name").trim()
                val code = o.optString("code").trim()
                if (name.isBlank()) { skipped++; continue }
                // A backup can't assign an identity to a cached course or replace its fields.
                val match = matchSubject(name, code, promoteCode = false)
                if (match.ambiguous || (code.isBlank() && match.existing?.code?.isNotBlank() == true)) {
                    skipped++; continue
                }
                if (match.existing != null) { kept++; continue }
                val written = dao.insertSubjectIfMissing(Subject(
                    name = name, code = code, credits = o.optInt("credits", 3),
                    teacher = o.optString("teacher"), leaves = o.optInt("leaves"),
                    baseAttended = o.optInt("baseAttended"), baseTotal = o.optInt("baseTotal"), source = source
                ))
                if (written > 0) added++ else kept++
            }
            for (o in (root.optJSONArray("slots") ?: JSONArray()).objects()) {
                val day = o.optString("day").trim().toIntOrNull() ?: -1
                val start = o.optString("startMin").trim().toIntOrNull() ?: -1
                val end = o.optString("endMin").trim().toIntOrNull() ?: -1
                if (day !in 1..7 || start !in 0..1439 || end !in (start + 1)..1440) { skipped++; continue }
                val sid = childSubject(o.optString("subject").trim(), o.optString("subjectCode").trim())
                if (sid == null) { skipped++; continue }
                val written = dao.insertMissingSlot(Slot(
                    subjectId = sid, dayOfWeek = day, startMin = start, endMin = end,
                    room = o.optString("room"), teacher = o.optString("teacher"),
                    teacherCode = o.optString("teacherCode"), groupName = o.optString("group"),
                    type = o.optString("type", "Lecture"), source = source
                ))
                if (written > 0) added++ else kept++
            }
            data class RestoreMark(val subject: String, val code: String, val name: String,
                                   val date: String, val earned: Double, val possible: Double)
            val marks = (root.optJSONArray("assessments") ?: JSONArray()).objects().mapNotNull { o ->
                val name = o.optString("name").trim()
                val subject = o.optString("subject").trim()
                val earned = o.optDouble("marks")
                val maximum = o.optDouble("maxMarks")
                if (subject.isBlank() || name.isBlank() || o.isNull("date") || !earned.isFinite() || !maximum.isFinite()) {
                    skipped++; null
                } else RestoreMark(subject, o.optString("subjectCode").trim(), name, o.optString("date").trim(), earned, maximum)
            }
            for ((_, group) in marks.groupBy {
                val parent = if (it.code.isBlank()) "name:" + subjectNameKey(it.subject) else "code:" + subjectCodeKey(it.code)
                Triple(parent, it.name.lowercase(), it.date)
            }) {
                val m = group.first()
                if (group.map { it.earned to it.possible }.distinct().size != 1) { skipped += group.size; continue }
                val sid = childSubject(m.subject, m.code)
                if (sid == null) { skipped += group.size; continue }
                if (dao.assessmentKeyExists(sid, m.name, m.date)) { kept += group.size; continue }
                val written = dao.insertMissingAssessment(Assessment(
                    subjectId = sid, name = m.name, marks = m.earned, maxMarks = m.possible, date = m.date, source = source
                ))
                if (written > 0) { added++; kept += group.size - 1 } else kept += group.size
            }

            // The current schema intentionally permits legacy rows without a course code.
            // Preflight this entire backup and never manufacture or promote a result identity.
            val candidates = (root.optJSONArray("results") ?: JSONArray()).objects().mapNotNull { o ->
                val term = o.optString("semester").trim().toIntOrNull()?.takeIf { it >= 0 }
                val name = o.optString("subjectName").trim()
                val letter = o.optString("grade").trim()
                if (term == null || name.isBlank()) {
                    skipped++; null
                } else SemesterResult(
                    semester = term, subjectName = name, code = ResultEvidence.courseCode(o.optString("code")), grade = letter,
                    gradePoint = ResultEvidence.points(o.optString("gradePoint")) ?: ResultEvidence.NO_POINTS,
                    credits = ResultEvidence.credits(o.optString("credits")) ?: ResultEvidence.NO_CREDITS,
                    source = source, updatedAt = 0L
                )
            }
            fun codeKey(row: SemesterResult) = subjectCodeKey(ResultEvidence.courseCode(row.code))
            fun nameKey(row: SemesterResult) = subjectNameKey(row.subjectName)
            for ((term, rows) in candidates.groupBy { it.semester }) {
                val existing = dao.resultsForSemester(term).toMutableList()
                val codedNames = rows.filter { it.code.isNotBlank() }.map(::nameKey).toSet()
                for ((_, group) in rows.groupBy {
                    if (it.code.isBlank()) "name:" + nameKey(it) else "code:" + codeKey(it)
                }) {
                    val first = group.first()
                    val code = codeKey(first)
                    val name = nameKey(first)
                    val sameName = existing.filter { nameKey(it) == name }
                    val alreadySaved = if (code.isBlank()) sameName.singleOrNull()?.code?.isBlank() == true
                        else existing.any { codeKey(it) == code }
                    if (alreadySaved) { kept += group.size; continue }
                    val ambiguousAlias = if (code.isBlank()) name in codedNames || sameName.isNotEmpty()
                        else sameName.any { it.code.isBlank() }
                    if (ambiguousAlias || group.distinct().size > 1) {
                        skipped += group.size
                        continue
                    }
                    val row = first.copy(updatedAt = System.currentTimeMillis())
                    if (dao.upsertResult(row) > 0) {
                        existing += row
                        added++
                        kept += group.size - 1
                    } else skipped += group.size
                }
            }
            val modules = (root.optJSONArray("modules") ?: JSONArray()).objects().mapNotNull { o ->
                val kind = o.optString("kind").trim()
                val title = o.optString("title").trim()
                if (kind.isBlank() || title.isBlank() || o.isNull("date")) { skipped++; null }
                else ModuleItem(
                    kind = kind, title = title, body = o.optString("body"), date = o.optString("date").trim(),
                    amount = o.optDouble("amount", 0.0), paid = o.optDouble("paid", 0.0), status = o.optString("status"),
                    source = source, updatedAt = 0L
                )
            }
            fun moduleKey(row: ModuleItem) = Triple(row.kind.trim().lowercase(), row.title.trim().lowercase(), row.date.trim())
            val storedModules = dao.modulesOnce().map(::moduleKey).toSet()
            for ((key, group) in modules.groupBy(::moduleKey)) {
                if (key in storedModules) { kept += group.size; continue }
                if (group.map { it.copy(kind = key.first, title = key.second) }.distinct().size != 1) {
                    skipped += group.size
                    continue
                }
                if (dao.upsertModuleItem(group.first().copy(updatedAt = System.currentTimeMillis())) > 0) {
                    added++; kept += group.size - 1
                } else skipped += group.size
            }
            if (added > 0) dao.insertSyncLog(SyncLog(source = source, detail = "Backup merge added $added records", count = added))
            BackupMergeReceipt(added, kept, skipped)
        }
    }
}
