package com.aryan.custudentportal.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface PortalDao {
    @Query("""
        SELECT s.id, s.name, s.code, s.credits, s.teacher, s.leaves, s.targetOverride,
          CASE WHEN s.source = '$OFFICIAL_ATTENDANCE_SOURCE' THEN s.baseAttended ELSE 0 END AS attended,
          CASE WHEN s.source = '$OFFICIAL_ATTENDANCE_SOURCE' THEN s.baseTotal ELSE 0 END AS total,
          s.source, s.updatedAt
        FROM subjects s
        ORDER BY s.name COLLATE NOCASE
    """)
    fun subjectSummaries(): Flow<List<SubjectSummary>>

    @Query("SELECT * FROM subjects ORDER BY name COLLATE NOCASE")
    fun subjects(): Flow<List<Subject>>

    @Query("SELECT * FROM subjects WHERE id = :id")
    suspend fun subjectById(id: Long): Subject?

    @Query("SELECT * FROM subjects WHERE code = :code AND code != '' LIMIT 1")
    suspend fun subjectByCode(code: String): Subject?

    @Query("SELECT * FROM subjects WHERE name = :name COLLATE NOCASE LIMIT 1")
    suspend fun subjectByName(name: String): Subject?

    @Query("SELECT * FROM subjects WHERE code = :code LIMIT 1")
    suspend fun subjectByStoredCode(code: String): Subject?

    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertSubjectIfMissing(s: Subject): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertSubject(s: Subject): Long
    @Update suspend fun updateSubject(s: Subject): Int
    @Delete suspend fun deleteSubject(s: Subject)

    @Query("SELECT * FROM slots ORDER BY dayOfWeek, startMin")
    fun slots(): Flow<List<Slot>>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertSlot(s: Slot): Long
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertMissingSlot(s: Slot): Long
    @Delete suspend fun deleteSlot(s: Slot)

    @Query("SELECT * FROM attendance_records ORDER BY date DESC")
    fun records(): Flow<List<AttendanceRecord>>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertRecord(r: AttendanceRecord): Long

    @Query("SELECT * FROM cuims_attendance_history ORDER BY date DESC, sessionKey DESC")
    fun officialAttendanceHistory(): Flow<List<OfficialAttendanceEvent>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveOfficialAttendanceHistory(events: List<OfficialAttendanceEvent>)

    @Query("SELECT * FROM subjects WHERE trim(code) = :code COLLATE NOCASE AND trim(code) != '' LIMIT 2")
    suspend fun attendanceSubjectCandidatesByCode(code: String): List<Subject>

    @Query("SELECT * FROM subjects WHERE name = :name COLLATE NOCASE LIMIT 2")
    suspend fun attendanceSubjectCandidatesByName(name: String): List<Subject>

    @Query("SELECT * FROM assessments ORDER BY date DESC, name")
    fun assessments(): Flow<List<Assessment>>

    @Query("""
        SELECT s.id AS subjectId, s.name, s.code, COUNT(a.id) AS exams,
          COALESCE(SUM(a.marks),0) AS marks, COALESCE(SUM(a.maxMarks),0) AS maxMarks
        FROM subjects s LEFT JOIN assessments a ON a.subjectId = s.id
        GROUP BY s.id ORDER BY s.name COLLATE NOCASE
    """)
    fun marksSummaries(): Flow<List<MarksSummary>>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertAssessment(a: Assessment): Long
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertMissingAssessment(a: Assessment): Long
    @Query("SELECT EXISTS(SELECT 1 FROM assessments WHERE subjectId = :subjectId AND trim(name) = :name COLLATE NOCASE AND trim(date) = :date)")
    suspend fun assessmentKeyExists(subjectId: Long, name: String, date: String): Boolean
    @Delete suspend fun deleteAssessment(a: Assessment)

    @Query("SELECT * FROM semester_results ORDER BY semester, subjectName")
    fun results(): Flow<List<SemesterResult>>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertResult(r: SemesterResult): Long
    @Delete suspend fun deleteResult(r: SemesterResult)

    @Query("SELECT * FROM semester_results WHERE semester = :semester")
    suspend fun resultsForSemester(semester: Int): List<SemesterResult>

    @Query("SELECT * FROM module_items WHERE kind = :kind ORDER BY date DESC, updatedAt DESC")
    fun moduleItems(kind: String): Flow<List<ModuleItem>>

    @Query("SELECT * FROM module_items ORDER BY kind, date DESC")
    fun allModuleItems(): Flow<List<ModuleItem>>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertModuleItem(i: ModuleItem): Long

    @Query("SELECT * FROM module_items WHERE kind = :kind AND title = :title COLLATE NOCASE AND date = :date LIMIT 1")
    suspend fun moduleByKindTitleDate(kind: String, title: String, date: String): ModuleItem?
    @Delete suspend fun deleteModuleItem(i: ModuleItem)

    // Wall clocks may move backward or be carried across devices by a restore.
    // The local sequence, not a future wall-clock stamp, identifies the latest import.
    @Query("SELECT * FROM sync_log ORDER BY id DESC LIMIT 1")
    fun lastSync(): Flow<SyncLog?>

    @Insert suspend fun insertSyncLog(l: SyncLog)

    @Query("SELECT COUNT(*) FROM subjects") suspend fun subjectCount(): Int

    @Query("SELECT * FROM subjects") suspend fun subjectsOnce(): List<Subject>
    @Query("SELECT * FROM slots") suspend fun slotsOnce(): List<Slot>
    @Query("SELECT * FROM attendance_records") suspend fun recordsOnce(): List<AttendanceRecord>
    @Query("SELECT * FROM assessments") suspend fun assessmentsOnce(): List<Assessment>
    @Query("SELECT * FROM semester_results") suspend fun resultsOnce(): List<SemesterResult>
    @Query("SELECT * FROM module_items") suspend fun modulesOnce(): List<ModuleItem>

    @Query("DELETE FROM subjects") suspend fun clearSubjects()
    @Query("DELETE FROM module_items") suspend fun clearModules()
    @Query("DELETE FROM semester_results") suspend fun clearResults()
    @Query("DELETE FROM sync_log") suspend fun clearSync()
}
