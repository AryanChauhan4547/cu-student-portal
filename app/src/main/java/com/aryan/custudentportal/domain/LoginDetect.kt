package com.aryan.custudentportal.domain

/**
 * Login-success detection for the official CUIMS page inside the WebView.
 *
 * v1.5 bug (live photo 2026-12-18 23:05 IST): Aryan was logged in on the
 * CUIMS dashboard (Important Links / Student Facilitation / Anti Ragging /
 * CU LMS / My University Email) yet auto-sync never started, and tapping
 * Auto Sync said "Pehle login karo". Root causes: the marker list only knew
 * logout/dashboard/attendance+timetable, and detection ran once on
 * onPageFinished — before the SPA dashboard rendered — while the button
 * trusted that stale flag instead of re-probing the page.
 *
 * Fix: poll the page ~every second, decide with this pure predicate over
 * live signals, and re-probe at button-tap time. Password/captcha are never
 * read — only whether a password field exists.
 */
object LoginDetect {

    data class Signals(
        val hasPasswordField: Boolean,
        val url: String = "",
        val text: String = "",
        /** A password field was seen earlier in this visit and is now gone. */
        val passwordWasPresent: Boolean = false
    )

    /** Strong dashboard markers, lowercase. Exact strings seen on the live dashboard. */
    val strongMarkers = listOf(
        "important links", "student facilitation", "anti ragging", "cu lms",
        "my university email", "logout", "log out", "dashboard",
        "my profile", "mentor details", "pending documents"
    )

    /** Menu markers: only trusted when not on the UID entry page. */
    val menuMarkers = listOf("attendance", "timetable", "time table", "date sheet")

    val markers = strongMarkers + menuMarkers

    /** JS probe: returns JSON {pw,url,text}. Reads no input values. */
    const val PROBE_JS = """
(function(){
  var pw=document.querySelector('input[type=password]');
  var txt=document.body?document.body.innerText:'';
  return JSON.stringify({pw:!!pw,url:location.href,text:txt.slice(0,12000)});
})()
"""

    fun isUidStep(s: Signals): Boolean {
        val text = s.text.lowercase()
        return !s.hasPasswordField && !isCaptchaStep(text) &&
            listOf("enter user id", "enter userid", "enter uid").any { it in text }
    }

    private fun isCaptchaStep(text: String): Boolean =
        Regex("""\b(?:captcha|verification code)\b""").containsMatchIn(text)

    fun requiresSignIn(s: Signals): Boolean =
        s.hasPasswordField || isUidStep(s) || isCaptchaStep(s.text.lowercase())

    fun isLoggedIn(s: Signals): Boolean {
        if (CuimsOrigin.host(s.url) == null || requiresSignIn(s)) return false
        val text = s.text.lowercase()
        // Require positive evidence from the official document. A form disappearing,
        // a URL path alone, or a single menu label can also occur during sign-in.
        return Regex("""\blog\s*out\b""").containsMatchIn(text) ||
            strongMarkers.count { marker -> marker != "logout" && marker != "log out" && marker in text } >= 2 ||
            ("attendance" in text && ("timetable" in text || "time table" in text))
    }
}
