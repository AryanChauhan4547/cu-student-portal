package com.aryan.custudentportal.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aryan.custudentportal.data.*
import com.aryan.custudentportal.domain.ParseResult
import com.aryan.custudentportal.security.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val db = PortalDb.get(app)
    val repo = Repo(db)
    private val prefs = Prefs(app)
    private val secPrefs = SecurityPrefs(app)
    private val appContext = app.applicationContext
    private val dao = db.dao()

    private fun <T> Flow<T>.state(initial: T): StateFlow<T> =
        distinctUntilChanged().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initial)

    // Local profile readiness is independent of whether the CUIMS web session is valid.
    val storedProfile: StateFlow<Profile?> = prefs.profile
        .map<Profile, Profile?> { it }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val profile = storedProfile.filterNotNull()
        .stateIn(viewModelScope, SharingStarted.Eagerly, Profile())

    val preferredCuimsHost: StateFlow<String?> = prefs.preferredCuimsHost
        .map<String, String?> { it }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun savePreferredCuimsHost(host: String) = viewModelScope.launch { prefs.saveCuimsHost(host) }
    /** null while loading — UI shows splash, never data, until security state is known. */
    val security: StateFlow<SecurityState?> =
        secPrefs.state.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val summaries = repo.summaries.state(emptyList())
    val slots = repo.slots.state(emptyList())
    val records = repo.records.state(emptyList())
    val officialAttendanceRecords = repo.officialAttendanceRecords.state(emptyList())
    val assessments = repo.assessments.state(emptyList())
    val marksSummaries = repo.marksSummaries.state(emptyList())
    val results = repo.results.state(emptyList())
    val officialCgpa = prefs.officialCgpa.state(null)
    fun clearOfficialCgpa() = viewModelScope.launch { prefs.clearOfficialCgpa() }
    val lastSync = repo.lastSync.state(null)
    val modules = repo.allModuleItems.state(emptyList())

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message
    fun toast(m: String) { _message.value = m }
    fun clearToast() { _message.value = null }

    init {
        // v1.5 cleanup: purane dashboard-garbage subjects hatao, manual bache rahenge.
        viewModelScope.launch { repo.cleanGarbageSubjects() }
    }

    fun saveProfile(p: Profile) = viewModelScope.launch { prefs.save(p) }

    fun openCuimsWithUid(uid: String, onReady: () -> Unit) = viewModelScope.launch {
        val normalized = uid.trim()
        prefs.saveUid(normalized)
        profile.first { it.uid == normalized }
        onReady()
    }

    fun chooseStudentPhoto(uri: android.net.Uri) = viewModelScope.launch {
        val path = ProfilePhotoFiles.save(appContext, uri)
        if (path == null) {
            toast("Photo could not be opened. Choose a different image.")
        } else {
            val previous = profile.value.photoPath
            prefs.savePhotoPath(path)
            if (previous != path) ProfilePhotoFiles.removeOwnedCopy(appContext, previous)
        }
    }


    fun clearAll() = viewModelScope.launch {
        repo.clearAll()
        prefs.clearOfficialCgpa()
        prefs.save(profile.value)
        toast("All local data cleared")
    }

    fun importParsed(r: ParseResult, origin: ImportSource, onDone: (Int) -> Unit = {}) =
        viewModelScope.launch {
            val n = repo.importParsed(r, origin)
            val cgpa = r.reportedCgpa?.takeIf { origin.verifiedPortal && it in 0.0..10.0 }
            if (cgpa != null) prefs.saveOfficialCgpa(cgpa)
            // Profile auto-fill: only empty fields, never overwrite user-edited.
            val cur = profile.value
            val p = r.profile
            // A prior generic Name match could save Mentor Name as the student.
            // Replace that specific collision only with newly verified portal data.
            val wrongName = origin.verifiedPortal && p?.name?.isNotBlank() == true &&
                cur.name.isNotBlank() && sequenceOf(cur.mentor, p?.mentor.orEmpty())
                    .any { it.isNotBlank() && cur.name.equals(it, ignoreCase = true) }
            val filled = if (p != null) cur.copy(
                name = if (wrongName) p.name else cur.name.ifBlank { p.name },
                course = cur.course.ifBlank { p.course },
                section = cur.section.ifBlank { p.section }, mentor = cur.mentor.ifBlank { p.mentor },
                loggedIn = true
            ) else cur.copy(loggedIn = true)
            if (n > 0 || (p != null && !p.isEmpty) || cgpa != null) {
                prefs.save(filled)
                val attendanceCount = if (origin.verifiedPortal) r.attendance.count { it.exactCounts && it.total >= 0 && it.attended in 0..it.total } else 0
                toast("Sync ho gaya: $attendanceCount attendance subjects, ${r.slots.size} classes, " +
                    "${r.marks.size} marks, ${r.results.size} results, ${r.moduleItems.size} module items" +
                    if (p != null && !p.isEmpty) ", profile bhar gaya" else "")
            } else {
                toast("Kuch import nahi hua — data wala page khol kar phir Sync dabao")
            }
            onDone(n)
        }

    fun upsertSubject(s: Subject) = viewModelScope.launch {
        if (!repo.upsertLocalSubject(s)) toast("CUIMS subjects are read-only, and subject codes cannot be duplicated")
    }
    fun deleteSubject(s: Subject) = viewModelScope.launch {
        if (!repo.deleteLocalSubject(s.id)) toast("Official CUIMS subjects are read-only")
    }
    fun upsertSlot(s: Slot) = viewModelScope.launch { dao.upsertSlot(s) }
    fun deleteSlot(s: Slot) = viewModelScope.launch { dao.deleteSlot(s) }
    // Compatibility until the old controls are replaced by the approved prediction UI.
    @Deprecated("Actual attendance is read-only")
    fun mark(@Suppress("UNUSED_PARAMETER") subjectId: Long, @Suppress("UNUSED_PARAMETER") date: String,
             @Suppress("UNUSED_PARAMETER") status: String) {
        viewModelScope.launch { toast("Actual attendance is read-only. Refresh from CUIMS to update it.") }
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

    // ---- Security pack (app PIN lock; CUIMS password is never stored) ----
    fun setPin(pin: String, onDone: () -> Unit = {}) = viewModelScope.launch {
        val salt = PinHasher.newSalt()
        val hash = withContext(Dispatchers.Default) { PinHasher.hash(pin, salt) }
        val cur = security.value ?: SecurityState()
        secPrefs.save(cur.copy(pinEnabled = true, pinHash = hash, pinSalt = salt,
            pinLength = pin.length, failedAttempts = 0, setupPrompted = true))
        toast("App PIN set ho gaya")
        onDone()
    }

    fun disablePin(currentPin: String, onResult: (Boolean) -> Unit) = viewModelScope.launch {
        val cur = security.value ?: SecurityState()
        val ok = withContext(Dispatchers.Default) { PinHasher.verify(currentPin, cur.pinSalt, cur.pinHash) }
        if (ok) secPrefs.save(cur.copy(pinEnabled = false, pinHash = "", pinSalt = "",
            biometricEnabled = false, failedAttempts = 0))
        onResult(ok)
    }

    fun changePin(currentPin: String, newPin: String, onResult: (Boolean) -> Unit) = viewModelScope.launch {
        val cur = security.value ?: SecurityState()
        val ok = withContext(Dispatchers.Default) { PinHasher.verify(currentPin, cur.pinSalt, cur.pinHash) }
        if (ok) {
            val salt = PinHasher.newSalt()
            val hash = withContext(Dispatchers.Default) { PinHasher.hash(newPin, salt) }
            secPrefs.save(cur.copy(pinHash = hash, pinSalt = salt, pinLength = newPin.length, failedAttempts = 0))
            toast("PIN badal gaya")
        }
        onResult(ok)
    }

    /** Verify unlock PIN. Wrong PIN increments the persisted counter; 5th failure wipes everything. */
    fun verifyPin(pin: String, onResult: (PinResult) -> Unit) = viewModelScope.launch {
        val cur = security.value ?: SecurityState()
        val ok = withContext(Dispatchers.Default) { PinHasher.verify(pin, cur.pinSalt, cur.pinHash) }
        when {
            ok -> { if (cur.failedAttempts != 0) secPrefs.save(cur.copy(failedAttempts = 0)); onResult(PinResult.OK) }
            else -> {
                val failed = cur.failedAttempts + 1
                if (AttemptPolicy.shouldWipe(failed)) { wipeEverything(); onResult(PinResult.WIPED) }
                else { secPrefs.save(cur.copy(failedAttempts = failed)); onResult(PinResult.WRONG) }
            }
        }
    }

    fun updateSecurity(transform: (SecurityState) -> SecurityState) = viewModelScope.launch {
        secPrefs.save(transform(security.value ?: SecurityState()))
    }

    fun markSetupPrompted() = updateSecurity { it.copy(setupPrompted = true) }

    /** Wipe ALL local data: Room tables, profile/UID, PIN, WebView cookies/session/cache, files. */
    suspend fun wipeEverything() {
        repo.clearAll()
        prefs.clear()
        secPrefs.clear()
        withContext(Dispatchers.Main) {
            try {
                android.webkit.CookieManager.getInstance().removeAllCookies(null)
                android.webkit.CookieManager.getInstance().flush()
                android.webkit.WebStorage.getInstance().deleteAllData()
                CuimsWebViewHolder.loadedOnce = false
                CuimsWebViewHolder.webView?.loadUrl("about:blank")
            } catch (e: Exception) { /* best effort */ }
        }
        withContext(Dispatchers.IO) {
            // Delete user files (photo etc.) but keep DataStore dirs managed above.
            appContext.filesDir.listFiles()?.forEach { f ->
                if (f.name != "datastore") f.deleteRecursively()
            }
            appContext.cacheDir.deleteRecursively()
            ProfilePhotoFiles.removeAllOwnedCopies(appContext)
        }
    }

    fun wipeNow(onDone: () -> Unit = {}) = viewModelScope.launch {
        wipeEverything(); toast("Saara local data wipe ho gaya"); onDone()
    }
}

enum class PinResult { OK, WRONG, WIPED }
