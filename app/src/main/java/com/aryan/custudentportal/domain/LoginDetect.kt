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
        val passwordWasPresent: Boolean = false,
        val hasCaptchaField: Boolean = false,
        val hasUidField: Boolean = false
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

    /** Inspect visible controls only; never read values from password, CAPTCHA, or UID inputs. */
    const val PROBE_JS = """
(function(){
  var password=false, captcha=false, uid=false;
  var fields=document.querySelectorAll('input');
  for(var i=0;i<fields.length;i++){
    var field=fields[i], css=getComputedStyle(field);
    if(field.disabled || field.hidden || !field.getClientRects().length ||
       css.visibility!=='visible' || css.display==='none') continue;
    var type=(field.type||'').toLowerCase();
    if(type==='password'){password=true;continue;}
    if(type!=='text' && type!=='tel' && type!=='number') continue;
    var attrs=['id','name','placeholder','aria-label'].map(function(k){return field.getAttribute(k)||'';});
    var label=attrs.join(' ').toLowerCase().replace(/[_.-]+/g,' ');
    var compact=label.replace(/[^a-z0-9]/g,'');
    if(compact.indexOf('captcha')>=0 || compact.indexOf('verificationcode')>=0) captcha=true;
    if(label.indexOf('enter user id')>=0 || label.indexOf('enter userid')>=0 ||
       label.indexOf('enter uid')>=0 || compact==='userid' || compact==='uid') uid=true;
  }
  var txt=document.body?document.body.innerText:'';
  return JSON.stringify({pw:password,captcha:captcha,uid:uid,url:location.href,text:txt.slice(0,12000)});
})()
"""

    private val uidPrompt = Regex("""^(?:enter|type)\s+(?:your\s+)?(?:user\s*id|uid)\s*[:*]?\s*$""", RegexOption.IGNORE_CASE)
    private val captchaPrompt = Regex(
        """^(?:(?:enter|type|fill(?:\s+in)?)\s+(?:(?:your|the)\s+)?(?:captcha(?:\s+code)?|verification\s+code)|captcha\s+verification)\s*[:*]?\s*$""",
        RegexOption.IGNORE_CASE
    )

    fun isUidStep(s: Signals): Boolean = !s.hasPasswordField && !hasCaptcha(s) &&
        (s.hasUidField || s.text.lineSequence().any { uidPrompt.matches(it.trim()) })

    private fun hasCaptcha(s: Signals): Boolean =
        s.hasCaptchaField || s.text.lineSequence().any { captchaPrompt.matches(it.trim()) }

    fun requiresSignIn(s: Signals): Boolean =
        s.hasPasswordField || isUidStep(s) || hasCaptcha(s)

    /** A selected host must not destroy the current trusted page. */
    internal fun shouldOpenHost(currentUrl: String?, requestedHost: String, blocked: Boolean): Boolean =
        CuimsOrigin.host("https://$requestedHost") == requestedHost &&
            (blocked || CuimsOrigin.host(currentUrl) != requestedHost)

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
