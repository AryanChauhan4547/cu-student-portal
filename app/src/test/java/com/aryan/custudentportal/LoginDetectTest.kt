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
            text = "Enter User Id NEXT New Registration"
        )))
    }

    @Test fun passwordDisappearingMeansLoggedIn() {
        assertTrue(LoginDetect.isLoggedIn(LoginDetect.Signals(
            hasPasswordField = false,
            url = "https://students.cuchd.in/",
            text = "Welcome",
            passwordWasPresent = true
        )))
    }

    @Test fun contentUrlIsLoggedInLoginUrlIsNot() {
        assertTrue(LoginDetect.isLoggedIn(LoginDetect.Signals(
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
}
