package com.aryan.custudentportal

import com.aryan.custudentportal.domain.CuimsOrigin
import com.aryan.custudentportal.domain.LoginDetect
import com.aryan.custudentportal.ui.CuimsEntryRecovery
import com.aryan.custudentportal.ui.CuimsNavigationEpoch
import org.junit.Assert.*
import org.junit.Test

class CuimsMainFrameEpochTest {
    private val first = "https://${CuimsOrigin.STUDENTS}/first"
    private val second = "https://${CuimsOrigin.STUDENTS}/second"

    @Test fun sameHostDifferentPathCallbacksCannotCompleteOrFailTheCurrentLoad() {
        val navigation = CuimsNavigationEpoch()
        navigation.start(second)
        assertFalse(navigation.commitVisible(second, first))
        assertFalse(navigation.failLoading(second, first))
        assertFalse(navigation.commitVisible(first, first))
        assertNull(navigation.capture(second))
        assertTrue(navigation.commitVisible(second, second))
        assertTrue(navigation.isReadyCallback(second, second))
        assertFalse(navigation.isReadyCallback(second, first))
        assertFalse(navigation.failLoading(second, first))
    }

    @Test fun sameUrlNavigationDropsOutstandingJsAndWaitsForVisibleCommit() {
        val navigation = CuimsNavigationEpoch()
        navigation.start(first)
        assertTrue(navigation.commitVisible(first, first))
        val old = requireNotNull(navigation.capture(first))
        assertTrue(navigation.isCurrent(old, first))
        navigation.start(first)
        // URL equality (including a matching onPageFinished) isn't readiness.
        assertFalse(navigation.isReadyCallback(first, first))
        assertFalse(navigation.isCurrent(old, first))
        assertNull(navigation.capture(first))
        assertTrue(navigation.commitVisible(first, first))
        val fresh = requireNotNull(navigation.capture(first))
        assertTrue(navigation.isCurrent(fresh, first))
        assertFalse(navigation.isCurrent(old, first))
        assertFalse(navigation.commitVisible(first, first))
    }

    @Test fun aClickCanObserveOfficialNavigationWithoutTrustingTheOldScriptResult() {
        val navigation = CuimsNavigationEpoch()
        navigation.start(first)
        navigation.commitVisible(first, first)
        val old = requireNotNull(navigation.capture(first))
        navigation.start()
        assertFalse(navigation.startedAfter(old, first))
        navigation.start(second)
        assertTrue(navigation.startedAfter(old, second))
        assertFalse(navigation.isCurrent(old, second))
        assertNull(navigation.capture(second))
        assertFalse(navigation.startedAfter(old, "https://untrusted.invalid/"))
    }

    @Test fun currentErrorInvalidatesReadinessAndUntrustedCallbacksCannotRestoreIt() {
        val navigation = CuimsNavigationEpoch()
        navigation.start(first)
        assertTrue(navigation.failLoading(first, first))
        assertNull(navigation.capture(first))
        val external = "https://untrusted.invalid/sample"
        assertFalse(navigation.commitVisible(external, external))
        assertFalse(navigation.isReadyCallback(external, external))
        assertNull(navigation.capture(external))
    }

    @Test fun visibleCommitAndOfficialRouteNeverOverrideAnObservedChallenge() {
        val navigation = CuimsNavigationEpoch()
        val recovery = CuimsEntryRecovery(first)
        navigation.start(first)
        assertTrue(navigation.commitVisible(first, first))
        val document = requireNotNull(navigation.capture(first))
        val challenge = LoginDetect.Signals(
            hasPasswordField = false, url = first, text = "Dashboard\nLog out", hasCaptchaField = true
        )
        assertTrue(navigation.isCurrent(document, first))
        assertTrue(LoginDetect.requiresSignIn(challenge))
        assertFalse(LoginDetect.isLoggedIn(challenge))
        assertNull(recovery.entryForRetainedDetail(first, challenge))
        assertNull(CuimsEntryRecovery.entryForRetry(first, challenge))
    }
}
