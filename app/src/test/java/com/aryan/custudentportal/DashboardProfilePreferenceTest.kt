package com.aryan.custudentportal

import android.app.Application
import android.os.Handler
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.aryan.custudentportal.data.Prefs
import com.aryan.custudentportal.data.Profile
import com.aryan.custudentportal.ui.AppViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class DashboardProfilePreferenceTest {
    @Test fun observedDashboardDoesNotCopyAStaleUiSnapshotOverCurrentPreferences() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val prefs = Prefs(app)
        runBlocking { prefs.clear() }
        val before = Profile(name = "Fixture Student", section = "T3", course = "Fixture Course",
            mentor = "Fixture Mentor", uid = "FIXTURE-UID", photoPath = "fixture-portrait",
            darkTheme = false, basicTarget = 88, cgpaHidden = true, loggedIn = false)
        lateinit var save: Job
        val main = shadowOf(Looper.getMainLooper())
        Handler(Looper.getMainLooper()).post {
            val vm = AppViewModel(app)
            // Publish durable changes while this foreground turn is busy. The Room/DataStore
            // work is real; the eagerly-collected UI flow cannot receive them mid-callback.
            runBlocking(Dispatchers.IO) {
                prefs.save(before)
                prefs.saveOfficialCgpa(7.25)
                prefs.saveCuimsHost("uims.cuchd.in")
            }
            assertFalse(vm.profile.value.loggedIn)
            assertNotEquals("fixture must exercise an actually stale UI flow", before.uid, vm.profile.value.uid)
            save = vm.rememberLocalDashboard()
        }
        main.idle()
        runBlocking {
            withTimeout(10_000) {
                while (!save.isCompleted) { main.idle(); delay(5) }
            }
            assertFalse(save.isCancelled)
            assertEquals(before.copy(loggedIn = true), prefs.profile.first())
            assertEquals(7.25, prefs.officialCgpa.first()!!, 0.0)
            assertEquals("uims.cuchd.in", prefs.preferredCuimsHost.first())
        }
    }

    @Test fun repeatedDashboardConfirmationKeepsSubsequentUidPhotoAndDisplayEdits() = runBlocking {
        val prefs = Prefs(ApplicationProvider.getApplicationContext<Application>())
        prefs.clear()
        val first = Profile(name = "Fixture Student", course = "Fixture Course", basicTarget = 81)
        prefs.save(first)
        prefs.rememberLocalDashboard()
        prefs.saveUid("SYNTHETIC-NEW-ID")
        prefs.savePhotoPath("new-fixture-portrait")
        prefs.saveOfficialCgpa(0.0)
        prefs.saveCuimsHost("uims.cuchd.in")
        val afterEdits = prefs.profile.first()
        prefs.rememberLocalDashboard()
        assertEquals(first.copy(loggedIn = true, uid = "SYNTHETIC-NEW-ID", photoPath = "new-fixture-portrait"), afterEdits)
        assertEquals(afterEdits, prefs.profile.first())
        assertEquals(0.0, prefs.officialCgpa.first()!!, 0.0)
        assertEquals("uims.cuchd.in", prefs.preferredCuimsHost.first())
    }
}
