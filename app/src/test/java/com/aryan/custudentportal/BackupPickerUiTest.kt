package com.aryan.custudentportal

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.aryan.custudentportal.data.ImportSource
import com.aryan.custudentportal.data.PortalDb
import com.aryan.custudentportal.data.Prefs
import com.aryan.custudentportal.data.Repo
import com.aryan.custudentportal.data.SemesterResult
import com.aryan.custudentportal.data.SyncLog
import com.aryan.custudentportal.ui.AppViewModel
import com.aryan.custudentportal.ui.CuTheme
import com.aryan.custudentportal.ui.HomeScreen
import com.aryan.custudentportal.ui.ResultScreen
import com.aryan.custudentportal.ui.SettingsScreen
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A synthetic picker document; no device backup, account, network, or user files. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h873dp", application = Application::class)
class BackupPickerUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val db get() = PortalDb.get(app)
    private val dao get() = db.dao()
    private val shown = ConcurrentLinkedQueue<String>()
    private val dismissed = ConcurrentLinkedQueue<String>()
    private val route = mutableStateOf("home")
    private lateinit var previousLocale: Locale
    private lateinit var original: SemesterResult
    private lateinit var originalSync: SyncLog
    private var pickerNumber = 0

    @Before fun setUp() {
        previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.US)
        runBlocking {
            Repo(db).clearAll()
            dao.upsertResult(SemesterResult(semester = 4, subjectName = "Verified systems", code = "CS-901",
                grade = "A", gradePoint = 9.0, credits = 4, source = ImportSource.CUIMS_AUTO.tag))
            original = dao.resultsOnce().single()
            Prefs(app).saveOfficialCgpa(8.35)
            dao.insertSyncLog(SyncLog(at = System.currentTimeMillis() - 48 * 60 * 60 * 1000L,
                source = ImportSource.CUIMS_AUTO.tag, detail = "Invented prior portal table import", count = 1))
            originalSync = requireNotNull(dao.lastSync().first())
        }
    }

    @After fun tearDown() {
        try { runBlocking { Repo(db).clearAll(); Prefs(app).clearOfficialCgpa() } }
        finally { Locale.setDefault(previousLocale) }
    }

    private fun waitFor(condition: () -> Boolean) {
        compose.waitUntil(timeoutMillis = 15_000) {
            shadowOf(Looper.getMainLooper()).idle()
            condition()
        }
    }

    private fun importThroughSettings(json: String) {
        val uri = Uri.parse("content://synthetic-backup.test/backup-${++pickerNumber}.json")
        shadowOf(compose.activity.contentResolver).registerInputStream(uri, json.byteInputStream())
        compose.onNodeWithText("Import backup").performScrollTo().performClick()
        waitFor { shadowOf(compose.activity).peekNextStartedActivityForResult() != null }
        val picker = shadowOf(compose.activity).nextStartedActivityForResult
        assertNotNull("Settings must request a local document", picker)
        val request = requireNotNull(picker).intent
        assertEquals(Intent.ACTION_GET_CONTENT, request.action)
        assertEquals("application/json", request.type)
        compose.runOnUiThread {
            shadowOf(compose.activity).receiveResult(request, Activity.RESULT_OK, Intent().setData(uri))
        }
    }

    private fun verifyStatus(after: Int, wording: (String) -> Boolean) {
        waitFor { shown.size > after && shown.lastOrNull()?.let(wording) == true }
        val message = requireNotNull(shown.lastOrNull())
        compose.onNodeWithText(message).assertIsDisplayed()
        // The full-width snackbar overlays controls near the bottom. Wait for
        // its normal timeout and removal rather than tapping through it.
        compose.mainClock.advanceTimeBy(8_000)
        waitFor { message in dismissed }
        compose.waitForIdle()
        compose.onNodeWithText(message).assertDoesNotExist()
    }

    @Test fun backupPickerExplainsLocalChangesWithoutReplacingOfficialResultOrClaimingNewCuimsSync() {
        val vm = AppViewModel(app)
        compose.setContent { CuTheme(dark = true) {
            val message by vm.message.collectAsState()
            val snackbar = remember { SnackbarHostState() }
            LaunchedEffect(message) {
                message?.let {
                    shown.add(it)
                    snackbar.showSnackbar(it)
                    dismissed.add(it)
                    vm.clearToast()
                }
            }
            Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding -> Box(Modifier.padding(padding)) {
                when (route.value) {
                    "settings" -> SettingsScreen(vm, back = { route.value = "home" }, go = { route.value = it })
                    "result" -> ResultScreen(vm) { route.value = it }
                    else -> HomeScreen(vm) { route.value = it }
                }
            } }
        } }
        waitFor { vm.lastSync.value == originalSync }
        compose.onNodeWithText("app-wide CUIMS table import", substring = true, ignoreCase = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Settings").performClick()

        val beforeEmpty = shown.size
        importThroughSettings("""{"subjects":[],"modules":[]}""")
        verifyStatus(beforeEmpty) { it == "No new records were restored." }
        assertEquals(originalSync, runBlocking { dao.lastSync().first() })
        assertEquals(listOf(original), runBlocking { dao.resultsOnce() })

        val mixed = """{"results":[
            {"semester":4,"subjectName":"Stale conflicting title","code":"cs-901 ","grade":"F","gradePoint":0,"credits":4},
            {"subjectName":"Missing term","code":"CS-999","grade":"A","gradePoint":9,"credits":4},
            {"semester":3,"subjectName":"Local recovered seminar","code":"LC-101","grade":"B","gradePoint":6,"credits":2}
        ]}"""
        val beforeMixed = shown.size
        importThroughSettings(mixed)
        verifyStatus(beforeMixed) {
            it == "Backup: 1 new record added. 1 existing entry kept. 1 incomplete or ambiguous entry skipped."
        }
        val mixedSync = requireNotNull(runBlocking { dao.lastSync().first() })
        assertTrue("A mixed backup did not create a separate local import entry", mixedSync.source != originalSync.source)
        val savedRows = runBlocking { dao.resultsOnce() }
        assertEquals(setOf("CS-901", "LC-101"), savedRows.map { it.code }.toSet())
        assertEquals(2, savedRows.size)
        assertEquals(original, savedRows.single { it.code == "CS-901" })
        assertEquals(8.35, runBlocking { Prefs(app).officialCgpa.first() }!!, 0.0)

        val beforeRepeat = shown.size
        importThroughSettings(mixed)
        verifyStatus(beforeRepeat) {
            it == "No new records were restored. 2 existing entries kept. 1 incomplete or ambiguous entry skipped."
        }
        assertEquals(mixedSync, runBlocking { dao.lastSync().first() })
        assertEquals(savedRows, runBlocking { dao.resultsOnce() })

        compose.runOnUiThread { route.value = "home" }
        waitFor { vm.lastSync.value == mixedSync }
        compose.onNodeWithText("app-wide local backup import", substring = true, ignoreCase = true).assertIsDisplayed()
        compose.onNodeWithText("app-wide CUIMS table import", substring = true, ignoreCase = true).assertDoesNotExist()
        compose.runOnUiThread { route.value = "result" }
        waitFor { vm.results.value.size == 2 && vm.officialCgpa.value == 8.35 }
        compose.onNodeWithText("Verified systems").assertIsDisplayed()
        compose.onNodeWithText("A").assertIsDisplayed()
        compose.onNodeWithText("8.35").assertIsDisplayed()
        compose.onNodeWithText("Stale conflicting title").assertDoesNotExist()
        compose.onNodeWithText("Missing term").assertDoesNotExist()
    }
}
