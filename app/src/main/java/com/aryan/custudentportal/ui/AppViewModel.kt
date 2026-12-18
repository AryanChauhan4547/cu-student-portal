package com.aryan.custudentportal.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aryan.custudentportal.data.*
import com.aryan.custudentportal.domain.ParseResult
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val db = PortalDb.get(app)
    val repo = Repo(db)
    private val prefs = Prefs(app)
    private val dao = db.dao()

    private fun <T> Flow<T>.state(initial: T): StateFlow<T> =
        distinctUntilChanged().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initial)

    val profile = prefs.profile.state(Profile())
    val summaries = repo.summaries.state(emptyList())
    val slots = repo.slots.state(emptyList())
    val records = repo.records.state(emptyList())
    val assessments = repo.assessments.state(emptyList())
    val marksSummaries = repo.marksSummaries.state(emptyList())
    val results = repo.results.state(emptyList())
    val lastSync = repo.lastSync.state(null)
    val modules = repo.allModuleItems.state(emptyList())

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message
    fun toast(m: String) { _message.value = m }
    fun clearToast() { _message.value = null }

    fun saveProfile(p: Profile) = viewModelScope.launch { prefs.save(p) }

    fun startDemo() = viewModelScope.launch {
        repo.seedDemo()
        prefs.save(profile.value.copy(loggedIn = true, demo = true,
            name = profile.value.name.ifBlank { "Student" },
            course = profile.value.course.ifBlank { "B.Tech (Demo)" },
            section = profile.value.section.ifBlank { "Demo Section" }))
        toast("Demo data loaded")
    }

    fun clearAll() = viewModelScope.launch {
        repo.clearAll()
        prefs.save(profile.value.copy(demo = false))
        toast("All local data cleared")
    }

    fun importParsed(r: ParseResult, replace: Boolean, source: String, onDone: (Int) -> Unit = {}) =
        viewModelScope.launch {
            val n = repo.importParsed(r, replace, source)
            prefs.save(profile.value.copy(loggedIn = true, demo = false))
            toast("Synced $n records")
            onDone(n)
        }

    fun upsertSubject(s: Subject) = viewModelScope.launch { dao.upsertSubject(s) }
    fun deleteSubject(s: Subject) = viewModelScope.launch {
        summaries.value.firstOrNull { it.id == s.id }?.let {
            dao.deleteSubject(Subject(id = it.id, name = it.name, code = it.code))
        }
    }
    fun upsertSlot(s: Slot) = viewModelScope.launch { dao.upsertSlot(s) }
    fun deleteSlot(s: Slot) = viewModelScope.launch { dao.deleteSlot(s) }
    fun mark(subjectId: Long, date: String, status: String) = viewModelScope.launch {
        dao.upsertRecord(AttendanceRecord(subjectId = subjectId, date = date, status = status))
    }
    fun upsertAssessment(a: Assessment) = viewModelScope.launch { dao.upsertAssessment(a) }
    fun deleteAssessment(a: Assessment) = viewModelScope.launch { dao.deleteAssessment(a) }
    fun upsertResult(r: SemesterResult) = viewModelScope.launch { dao.upsertResult(r) }
    fun deleteResult(r: SemesterResult) = viewModelScope.launch { dao.deleteResult(r) }
    fun upsertModule(i: ModuleItem) = viewModelScope.launch { dao.upsertModuleItem(i) }
    fun deleteModule(i: ModuleItem) = viewModelScope.launch { dao.deleteModuleItem(i) }

    suspend fun exportJson(): String = repo.exportJson()
    fun importJson(json: String, onDone: (Int) -> Unit = {}) = viewModelScope.launch {
        try { val n = repo.importJson(json); toast("Imported $n records"); onDone(n) }
        catch (e: Exception) { toast("Import failed: ${e.message}") }
    }
}
