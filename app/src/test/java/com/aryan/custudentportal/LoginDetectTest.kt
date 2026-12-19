package com.aryan.custudentportal

import com.aryan.custudentportal.domain.LoginDetect
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LoginDetectTest {

    // Exact dashboard text from Aryan's live photo 2026-12-18 23:05 IST.
    private val dashboardText = """
        CUIMS
        Important Links
        CLICK HERE
        Student Facilitation
        CLICK TO VIEW
        Anti Ragging
        READ NOW
        CU LMS
        CLICK HERE
        My University Email
        VIEW DETAILS
        CHANDIGARH UNIVERSITY
        10°C
    """.trimIndent()

    @Test fun liveDashboardIsLoggedIn() {
        assertTrue(LoginDetect.isLoggedIn(LoginDetect.Signals(
            hasPasswordField = false,
            url = "https://students.cuchd.in/",
            text = dashboardText
        )))
    }

    @Test fun passwordPageIsNotLoggedIn() {
        assertFalse(LoginDetect.isLoggedIn(LoginDetect.Signals(
            hasPasswordField = true,
            url = "https://students.cuchd.in/login",
            text = "Enter Password Captcha Important Links"
        )))
    }

    @Test fun uidPageIsNotLoggedIn() {
        assertFalse(LoginDetect.isLoggedIn(LoginDetect.Signals(
            hasPasswordField = false,
            url = "https://students.cuchd.in/",
            text = "Enter User Id\nNEXT\nNew Registration",
            hasUidField = true
        )))
    }

    @Test fun passwordDisappearingIsNotProofOfLogin() {
        assertFalse(LoginDetect.isLoggedIn(LoginDetect.Signals(
            hasPasswordField = false,
            url = "https://students.cuchd.in/",
            text = "Welcome",
            passwordWasPresent = true
        )))
    }

    @Test fun contentUrlAloneIsNotProofOfLogin() {
        assertFalse(LoginDetect.isLoggedIn(LoginDetect.Signals(
            false, "https://students.cuchd.in/student/attendance", "")))
        assertFalse(LoginDetect.isLoggedIn(LoginDetect.Signals(
            false, "https://students.cuchd.in/login", "")))
        assertFalse(LoginDetect.isLoggedIn(LoginDetect.Signals(
            false, "https://students.cuchd.in/", "")))
    }

    @Test fun menuMarkersCountWhenNotOnUidPage() {
        assertTrue(LoginDetect.isLoggedIn(LoginDetect.Signals(
            false, "https://students.cuchd.in/", "Attendance Timetable Marks Result")))
    }
    @Test fun captchaOnAnOfficialPageTakesPriorityOverDashboardLabels() {
        val challenge = LoginDetect.Signals(
            false, "https://students.cuchd.in/", "Enter CAPTCHA\nDashboard Attendance Timetable",
            hasCaptchaField = true)
        assertTrue(LoginDetect.requiresSignIn(challenge))
        assertFalse(LoginDetect.isLoggedIn(challenge))
        assertFalse(LoginDetect.isUidStep(challenge))
    }

    @Test fun dashboardTextOnAnUnapprovedOriginIsRejected() {
        listOf(
            "http://students.cuchd.in/",
            "https://students.cuchd.in.invalid/",
            "https://untrusted@students.cuchd.in/",
            "https://students.cuchd.in:8443/",
            "https://students.cuchd.in@untrusted.invalid/",
            "intent://students.cuchd.in/",
            "about:blank"
        ).forEach { url ->
            assertFalse(url, LoginDetect.isLoggedIn(LoginDetect.Signals(false, url, dashboardText)))
        }
    }

    @Test fun bothOfficialHttpsHostsAreAccepted() {
        listOf("https://uims.cuchd.in/", "https://students.cuchd.in:443/").forEach { url ->
            assertTrue(url, LoginDetect.isLoggedIn(LoginDetect.Signals(false, url, dashboardText)))
        }
    }
    @Test fun helpTextMentioningCaptchaDoesNotResetVerifiedSession() {
        val shown = LoginDetect.Signals(false, "https://students.cuchd.in/attendance",
            dashboardText + "\nIf CAPTCHA or a verification code fails, contact student support.")
        assertFalse(LoginDetect.requiresSignIn(shown))
        assertTrue(LoginDetect.isLoggedIn(shown))
    }

    @Test fun visibleChallengeFieldTakesPriorityEvenWithoutTextPrompt() {
        val shown = LoginDetect.Signals(false, "https://students.cuchd.in/attendance",
            dashboardText, hasCaptchaField = true)
        assertTrue(LoginDetect.requiresSignIn(shown))
        assertFalse(LoginDetect.isLoggedIn(shown))
    }

    @Test fun loneOfficialPromptIsRecognizedButUnknownPageDoesNotForceCredentials() {
        val url = "https://students.cuchd.in/"
        assertTrue(LoginDetect.requiresSignIn(LoginDetect.Signals(false, url, "Enter the CAPTCHA code")))
        assertFalse(LoginDetect.requiresSignIn(LoginDetect.Signals(false, url, "Loading…")))
        assertFalse(LoginDetect.isLoggedIn(LoginDetect.Signals(false, url, "Loading…")))
    }

    @Test fun selectingSameTrustedPortalDoesNotReloadIt() {
        val current = "https://students.cuchd.in/dashboard"
        assertFalse(LoginDetect.shouldOpenHost(current, "students.cuchd.in", blocked = false))
        assertTrue(LoginDetect.shouldOpenHost(current, "students.cuchd.in", blocked = true))
        assertTrue(LoginDetect.shouldOpenHost(current, "uims.cuchd.in", blocked = false))
        assertFalse(LoginDetect.shouldOpenHost(current, "students.cuchd.in.invalid", blocked = false))
    }
}
