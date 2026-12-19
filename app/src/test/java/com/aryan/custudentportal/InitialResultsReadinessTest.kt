package com.aryan.custudentportal

import com.aryan.custudentportal.domain.CuimsOrigin
import com.aryan.custudentportal.domain.LoginDetect
import com.aryan.custudentportal.ui.CuimsNavigationEpoch
import com.aryan.custudentportal.ui.CuimsEntryRecovery
import com.aryan.custudentportal.ui.InitialResultsCheck
import com.aryan.custudentportal.ui.InitialResultsCheck.Stage
import org.junit.Assert.*
import org.junit.Test

class InitialResultsReadinessTest {
    private val route = "https://${CuimsOrigin.STUDENTS}/sample-results"
    private val ordinary = LoginDetect.Signals(false, route, "Please wait")
    private val dashboard = ordinary.copy(text = "Dashboard\nAttendance and Timetable")
    private val maintenance = ordinary.copy(text = "Service temporarily unavailable")

    @Test fun silentOrUnrecognizedPageGivesRetryWithoutAutomaticallyAcceptingALateDashboard() {
        val first = InitialResultsCheck()
        assertEquals(first, first.observe(first.attempt, route, ordinary))
        assertEquals(first, first.observe(first.attempt, route, maintenance))
        val timeout = first.timedOut(first.attempt)
        assertEquals(Stage.RETRY_AVAILABLE, timeout.stage)
        assertFalse(timeout.accepts(first.attempt))
        assertEquals(timeout, timeout.observe(first.attempt, route, dashboard))
        assertEquals(timeout, timeout.timedOut(first.attempt))
    }

    @Test fun explicitRetryOfSameUrlRejectsBothOldDeadlineAndOldSignals() {
        val first = InitialResultsCheck()
        val next = first.retry()
        assertEquals(Stage.CHECKING, next.stage)
        assertNotEquals(first.attempt, next.attempt)
        assertEquals(next, next.timedOut(first.attempt))
        assertEquals(next, next.observe(first.attempt, route, dashboard))
        assertEquals(Stage.VERIFIED, next.observe(next.attempt, route, dashboard).stage)
        assertEquals(next.copy(stage = Stage.RETRY_AVAILABLE), next.timedOut(next.attempt))
    }

    @Test fun retryFromExpiredAttemptStartsANewBoundedAttemptOnlyOnRequest() {
        val first = InitialResultsCheck()
        val timedOut = first.timedOut(first.attempt)
        val next = timedOut.retry()
        assertTrue(next.accepts(next.attempt))
        assertFalse(next.accepts(first.attempt))
        assertEquals(Stage.CHECKING, next.stage)
        assertNotEquals(timedOut.attempt, next.attempt)
    }

    @Test fun eachObservedHumanStepOutlastsTheDeadlineAndNeverAuthenticatesByItself() {
        for (signal in listOf(dashboard.copy(hasUidField = true), dashboard.copy(hasPasswordField = true),
            dashboard.copy(hasCaptchaField = true))) {
            val first = InitialResultsCheck()
            val human = first.observe(first.attempt, route, signal)
            assertEquals(Stage.HUMAN_STEP, human.stage)
            assertEquals(human, human.timedOut(first.attempt))
            assertEquals(human, human.observe(human.attempt, route, ordinary))
            assertFalse(human.acceptsEarlyLoadFailure())
            val userReload = human.retry()
            assertEquals(Stage.HUMAN_STEP, userReload.stage)
            assertEquals(Stage.VERIFIED, userReload.observe(userReload.attempt, route, dashboard).stage)
        }
    }

    @Test fun retainedNavigationHintCannotDisplaceHumanStepDuringSameRouteTransitions() {
        val first = InitialResultsCheck()
        val human = first.observe(first.attempt, route, ordinary.copy(hasCaptchaField = true))
        val transitioning = human.observe(human.attempt, route, ordinary)
        assertTrue(transitioning.humanStepActive)
        val recovery = CuimsEntryRecovery(route)
        assertNull(recovery.entryForRetainedDetail(route, ordinary, transitioning.humanStepActive))
        assertNull(CuimsEntryRecovery.entryForRetry(route, ordinary, transitioning.humanStepActive))
        assertEquals("https://${CuimsOrigin.STUDENTS}", recovery.entryForRetainedDetail(route, ordinary))
    }

    @Test fun explicitOpenShowsOfficialStepWithoutCreatingVerifiedState() {
        val first = InitialResultsCheck()
        val open = first.showHumanStep(first.attempt)
        assertEquals(Stage.HUMAN_STEP, open.stage)
        assertEquals(open, open.timedOut(open.attempt))
        assertNotEquals(Stage.VERIFIED, open.stage)
    }

    @Test fun onlyCurrentAllowlistedDocumentCanSupplyDashboardOrChallenge() {
        val first = InitialResultsCheck()
        assertEquals(first, first.observe(first.attempt, "$route/other", dashboard))
        val foreign = "https://unrelated.invalid/results"
        assertEquals(first, first.observe(first.attempt, foreign, dashboard.copy(url = foreign)))
        assertEquals(first, first.observe(first.attempt, null, dashboard.copy(hasCaptchaField = true)))
        assertEquals(Stage.VERIFIED, first.observe(first.attempt, route, dashboard).stage)
    }

    @Test fun hardHttpStatusRequiresVisibleUnavailableResponseAndNeverOverridesActualHumanSignal() {
        assertTrue(InitialResultsCheck.confirmsUnavailableResponse(503, maintenance))
        assertTrue(InitialResultsCheck.confirmsUnavailableResponse(404, ordinary.copy(text = "Page not found")))
        for (code in listOf(401, 403, 429, 200)) {
            assertFalse(InitialResultsCheck.confirmsUnavailableResponse(code, maintenance))
        }
        assertFalse(InitialResultsCheck.confirmsUnavailableResponse(503, ordinary))
        assertFalse(InitialResultsCheck.confirmsUnavailableResponse(503, maintenance.copy(hasCaptchaField = true)))
        assertFalse(InitialResultsCheck.confirmsUnavailableResponse(503, dashboard))
        val first = InitialResultsCheck()
        assertTrue(first.acceptsEarlyLoadFailure())
        assertFalse(first.retry().acceptsEarlyLoadFailure())
    }

    @Test fun httpHintCannotAuthorizeUncommittedContentAndCannotCrossAReload() {
        val nav = CuimsNavigationEpoch()
        nav.start(route)
        assertNull(nav.identifyResponse(route, "https://unrelated.invalid"))
        val hint = requireNotNull(nav.identifyResponse(route, route))
        assertNull(nav.capture(route))
        assertFalse(nav.isCurrent(hint, route))
        assertTrue(nav.commitVisible(route, route))
        assertTrue(nav.isCurrent(hint, route))
        nav.start(route)
        assertTrue(nav.commitVisible(route, route))
        assertFalse(nav.isCurrent(hint, route))
    }
}
