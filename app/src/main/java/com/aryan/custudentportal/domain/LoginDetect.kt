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

    fun isLoggedIn(s: Signals): Boolean {
        if (s.hasPasswordField) return false
        val text = s.text.lowercase()
        // UID entry page: no password field yet, but it is NOT logged in.
        // Its markers ("enter user id" / registration) must veto weak signals.
        val onUidPage = text.contains("enter user id") || text.contains("enter userid")
        if (strongMarkers.any { text.contains(it) }) return true
        if (onUidPage) return false
        if (menuMarkers.any { text.contains(it) }) return true
        if (isPortalContentUrl(s.url)) return true
        // Password step completed: field was there, now gone, and we are not
        // back on the UID page -> login went through.
        if (s.passwordWasPresent) return true
        return false
    }

    /** cuchd.in URL whose path is a real content page, not login/root. */
    fun isPortalContentUrl(url: String): Boolean {
        val u = url.lowercase()
        if (!u.contains("cuchd.in")) return false
        val path = u.substringAfter("cuchd.in", "").substringBefore("?").substringBefore("#")
            .trim('/')
        if (path.isBlank()) return false
        val loginish = listOf("login", "signin", "sign-in", "auth", "forgot", "register")
        if (loginish.any { path.contains(it) }) return false
        return true
    }
}
