package com.aryan.custudentportal

import com.aryan.custudentportal.domain.CuimsOrigin
import com.aryan.custudentportal.domain.LoginDetect
import com.aryan.custudentportal.ui.CuimsEntryRecovery
import org.junit.Assert.*
import org.junit.Test

class RetainedCuimsEntryRecoveryTest {
    private val entry = "https://${CuimsOrigin.STUDENTS}"
    private val detail = "$entry/sample-result"

    private fun result(url: String = detail) = LoginDetect.Signals(
        hasPasswordField = false, url = url, text = "Semester Results\nGrade"
    )

    @Test fun retainedOfficialDetailReopensSameEntryExactlyOnce() {
        val recovery = CuimsEntryRecovery(detail)
        val signals = result()
        assertFalse(LoginDetect.isLoggedIn(signals))
        assertEquals(entry, recovery.entryForRetainedDetail(detail, signals))
        assertNull(recovery.entryForRetainedDetail(detail, signals))
        assertNull(recovery.entryForRetainedDetail(entry, result(entry)))
    }

    @Test fun manualRetryReturnsToOfficialEntryWithoutKeepingDetailPathOrQuery() {
        val legacyDetail = "https://${CuimsOrigin.LEGACY}:443/sample-result?view=sample#table"
        assertEquals("https://${CuimsOrigin.LEGACY}",
            CuimsEntryRecovery.entryForRetry(legacyDetail, result(legacyDetail)))
        assertEquals(entry, CuimsEntryRecovery.entryForRetry(detail, result()))
    }

    @Test fun visibleSignInControlsHavePrecedenceEvenWithPreviousDashboardText() {
        val recovery = CuimsEntryRecovery(detail)
        val signals = result().copy(text = "Log out\nDashboard")
        listOf(signals.copy(hasUidField = true), signals.copy(hasPasswordField = true),
            signals.copy(hasCaptchaField = true)).forEach {
            assertNull(recovery.entryForRetainedDetail(detail, it))
            assertNull(CuimsEntryRecovery.entryForRetry(detail, it))
        }
        assertEquals(entry, recovery.entryForRetainedDetail(detail, result()))
    }

    @Test fun existingDashboardIsNotReloadedAndOnlyFreshProofCanAuthorizeSync() {
        val recovery = CuimsEntryRecovery(detail)
        val ready = result().copy(text = "Important Links\nStudent Facilitation")
        assertTrue(LoginDetect.isLoggedIn(ready))
        assertNull(recovery.entryForRetainedDetail(detail, ready))
        assertNull(CuimsEntryRecovery.entryForRetry(detail, ready))
        assertFalse(LoginDetect.isLoggedIn(result(entry)))
    }

    @Test fun missingRetainedHintAndStaleProbeCannotTriggerAutomaticReturn() {
        val anotherPage = "$entry/another-page"
        assertNull(CuimsEntryRecovery().entryForRetainedDetail(detail, result()))
        assertNull(CuimsEntryRecovery(detail).entryForRetainedDetail(anotherPage, result(anotherPage)))
        assertNull(CuimsEntryRecovery(detail).entryForRetainedDetail(detail, result(anotherPage)))
        assertNull(CuimsEntryRecovery.entryForRetry(anotherPage, result()))
        assertNull(CuimsEntryRecovery.entryForRetry(detail, null))
    }

    @Test fun untrustedOriginsCannotProduceRecoveryNavigation() {
        listOf("http://${CuimsOrigin.STUDENTS}", "$entry:444/sample", "$entry.evil.invalid/sample",
            "https://untrusted@${CuimsOrigin.STUDENTS}/sample", "about:blank").forEach { url ->
            assertNull(CuimsEntryRecovery(url).entryForRetainedDetail(url, result(url)))
            assertNull(CuimsEntryRecovery.entryForRetry(url, result(url)))
        }
    }
}
