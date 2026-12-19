package com.aryan.custudentportal.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aryan.custudentportal.data.*
import com.aryan.custudentportal.domain.ParseResult
import com.aryan.custudentportal.security.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
    fun rememberLocalDashboard() = viewModelScope.launch { prefs.rememberLocalDashboard() }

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

    fun importParsed(r: ParseResult, origin: ImportSource, onDone: (PortalSyncReceipt) -> Unit = {}) =
        viewModelScope.launch { saveParsed(r, origin)?.let(onDone) }

    /** The caller owns the save; a UI route must not be reopened by a detached completion callback. */
    suspend fun saveParsed(r: ParseResult, origin: ImportSource): PortalSyncReceipt? {
        val rows = try {
            repo.importParsedRows(r, origin)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            toast("Records could not be saved. Previous records were kept.")
            return null
        }
        val receipt = try {
            prefs.commitImportFields(r.profile, r.reportedCgpa, rows, origin)
        } catch (e: CancellationException) {
            throw e
        } catch (e: java.io.IOException) {
            // Room already committed. Don't turn that into a zero-row result or pretend prefs succeeded.
            PortalSyncReceipt(rows, profileStoreUnavailable = true)
        }
        currentCoroutineContext().ensureActive()
        val details = buildList {
            if (rows.attendance > 0) add("${rows.attendance} attendance subjects")
            if (rows.history > 0) add("${rows.history} dated attendance entries")
            if (rows.timetable > 0) add("${rows.timetable} classes")
            if (rows.marks > 0) add("${rows.marks} marks")
            if (rows.results > 0) add("${rows.results} result rows")
            val moduleCount = rows.modulesByKind.values.sum()
            if (moduleCount > 0) add("$moduleCount module entries")
            if (receipt.profileFields.isNotEmpty()) add("${receipt.profileFields.size} profile fields confirmed")
            if (receipt.reportedCgpaSaved) add("CUIMS CGPA")
        }
        val report = if (details.isEmpty()) "Nothing new was saved. Existing data was kept."
            else "Saved from import: " + details.joinToString()
        toast(report + if (receipt.profileStoreUnavailable) " Profile and CGPA storage unavailable." else "")
        return receipt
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
        try {
            val receipt = repo.mergeJsonBackup(json)
            toast(buildList {
                add(when (receipt.added) {
                    0 -> "No new records were restored."
                    1 -> "Backup: 1 new record added."
                    else -> "Backup: ${receipt.added} new records added."
                })
                when (receipt.keptExisting) {
                    0 -> Unit
                    1 -> add("1 existing entry kept.")
                    else -> add("${receipt.keptExisting} existing entries kept.")
                }
                when (receipt.skipped) {
                    0 -> Unit
                    1 -> add("1 incomplete or ambiguous entry skipped.")
                    else -> add("${receipt.skipped} incomplete or ambiguous entries skipped.")
                }
            }.joinToString(" "))
            onDone(receipt.added)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            toast("Backup could not be imported. Existing records were kept.")
        }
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
