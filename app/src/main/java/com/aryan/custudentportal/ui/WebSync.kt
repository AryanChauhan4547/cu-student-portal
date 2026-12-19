package com.aryan.custudentportal.ui

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.aryan.custudentportal.domain.AutoSync
import com.aryan.custudentportal.data.ImportSource
import com.aryan.custudentportal.domain.CuimsOrigin
import com.aryan.custudentportal.domain.CuimsParser
import com.aryan.custudentportal.domain.LoginDetect
import com.aryan.custudentportal.domain.ParseResult
import com.aryan.custudentportal.domain.UidAutofill
import kotlinx.coroutines.delay
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * CUIMS sync: official portal inside WebView. The user enters UID/password/captcha
 * ON THE OFFICIAL PAGE. This app never reads input fields; extraction is read-only
 * visible-table parsing, only when the user taps Sync.
 */
/**
 * Single retained WebView for the whole app process. Recreating the WebView on
 * every visit (and reloading the portal root) was a root cause of "har data ke
 * liye wapas login mang raha hai": the logged-in page/session view was thrown
 * away each time. Cookies live in CookieManager, but the live page must also
 * survive navigation inside the app.
 */
object CuimsWebViewHolder {
    var webView: WebView? = null
    var loadedOnce: Boolean = false
}

private fun WebView.evaluatePortalJavascript(
    script: String,
    allowNavigation: Boolean = false,
    callback: (String?) -> Unit
) {
    val original = url
    val host = CuimsOrigin.host(original)
    if (host == null || CuimsWebViewHolder.webView !== this) { callback(null); return }
    val guarded = """(function(){
        if (window.top !== window || window.location.protocol !== 'https:' ||
            window.location.hostname !== '$host' ||
            (window.location.port !== '' && window.location.port !== '443')) return null;
        return (${script.trim()});
    })()"""
    evaluateJavascript(guarded) { raw ->
        callback(raw.takeIf {
            CuimsWebViewHolder.webView === this &&
                (url == original || (allowNavigation && CuimsOrigin.host(url) != null))
        })
    }
}

private fun navClickJs(keyword: String): String = navClickJs(listOf(keyword))

private fun navClickJs(keywords: List<String>, exactOnly: Boolean = false): String {
    val selector = if (exactOnly) "a,button,[role=link],[role=button]" else "a,button,li,div,span"
    return "(function(){var ks=" + org.json.JSONArray(keywords).toString() + ";" +
    "var els=document.querySelectorAll('$selector');" +
    "for(var j=0;j<ks.length;j++){var k=ks[j];" +
    "for(var i=0;i<els.length;i++){var e=els[i];var t=(e.innerText||e.textContent||'').trim().toLowerCase();" +
    "if(t===k||(!${exactOnly}&&t.length<40&&t.indexOf(k)>=0)){e.click();return 'clicked';}}}" +
    "return 'notfound';})()"
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun CuimsSyncScreen(vm: AppViewModel, back: () -> Unit, autoStart: Boolean = false, go: (String) -> Unit) {
    val preferredHost by vm.preferredCuimsHost.collectAsState()
    val initialHost = preferredHost
    var blockedPage by remember { mutableStateOf(false) }
    var currentUrl by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<ParseResult?>(null) }
    var pasteText by remember { mutableStateOf("") }
    var showPaste by remember { mutableStateOf(false) }
    var reviewOrigin by remember { mutableStateOf(ImportSource.PASTED_TEXT) }
    val profile by vm.profile.collectAsState()
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    var webView by remember { mutableStateOf<WebView?>(null) }
    var portalLoggedIn by remember { mutableStateOf(false) }
    var diag by remember { mutableStateOf<ParseResult?>(null) }
    // Guided one-tap sync: user picks Attendance/Timetable/Marks, app navigates
    // via the portal menu link, then auto-extracts on the new page -> review.
    var pendingTarget by remember { mutableStateOf<String?>(null) }
    var guidedBusy by remember { mutableStateOf(false) }
    val extractRef = remember { mutableStateOf<() -> Unit>({}) }
    val guidedRef = remember { mutableStateOf<(String) -> Unit>({}) }
    // Auto Sync sequence state
    var autoRunning by remember { mutableStateOf(false) }
    var autoStep by remember { mutableStateOf("") }
    var autoDone by remember { mutableStateOf<Set<String>>(emptySet()) }
    var autoUnavailable by remember { mutableStateOf<Set<String>>(emptySet()) }
    var autoArmed by remember { mutableStateOf(autoStart) }
    var autoTriggered by remember { mutableStateOf(false) }
    val autoRef = remember { mutableStateOf<() -> Unit>({}) }
    var autoJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    fun extractNow() {
        val wv = webView
        if (wv == null || !portalLoggedIn || CuimsOrigin.host(wv.url) == null) {
            vm.toast("Confirm CUIMS sign-in before importing")
            guidedBusy = false
            return
        }
        loading = true
        wv.evaluatePortalJavascript(CuimsParser.EXTRACT_JS) { raw ->
            scope.launch {
                val parsed = withContext(Dispatchers.Default) {
                    val json = try {
                        if (raw == null || raw == "null") "{}"
                        else JSONObject("{\"v\":$raw}").optString("v")
                    } catch (e: Exception) { "{}" }
                    CuimsParser.parseExtractorJson(json)
                }
                loading = false
                guidedBusy = false
                if (parsed.isEmpty) {
                    diag = parsed
                } else {
                    reviewOrigin = ImportSource.CUIMS_REVIEWED
                    result = parsed.copy(attendance = parsed.attendance.filter { it.exactCounts })
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                }
            }
        }
    }
    extractRef.value = { extractNow() }

    fun guidedSync(label: String) {
        val wv = webView
        if (wv == null) { vm.toast("Portal abhi load ho raha hai"); return }
        diag = null
        guidedBusy = true
        pendingTarget = label
        wv.evaluatePortalJavascript(navClickJs(label.lowercase()), allowNavigation = true) { r ->
            if (r == null || r.contains("notfound")) {
                pendingTarget = null
                guidedBusy = false
                vm.toast("$label ka link is page par nahi mila — portal menu (☰) se kholo, phir Sync dabao")
            } else {
                vm.toast("$label page khul raha hai… data khud sync hoga")
                // Safety: if navigation never finishes, extract whatever is open.
                scope.launch {
                    delay(12000)
                    if (pendingTarget == label) { pendingTarget = null; extractRef.value() }
                }
            }
        }
    }
    guidedRef.value = { guidedSync(it) }

    suspend fun extractSuspend(): ParseResult {
        val wv = webView ?: return ParseResult()
        val latch = kotlinx.coroutines.CompletableDeferred<String>()
        wv.evaluatePortalJavascript(CuimsParser.EXTRACT_JS) { raw ->
            val json = try {
                if (raw == null || raw == "null") "{}"
                else JSONObject("{\"v\":$raw}").optString("v")
            } catch (e: Exception) { "{}" }
            latch.complete(json)
        }
        val json = kotlinx.coroutines.withTimeoutOrNull(8000) { latch.await() } ?: "{}"
        return withContext(Dispatchers.Default) { CuimsParser.parseExtractorJson(json) }
    }

    suspend fun clickNav(keywords: List<String>, exactOnly: Boolean = false): Boolean {
        val wv = webView ?: return false
        val latch = kotlinx.coroutines.CompletableDeferred<Boolean>()
        wv.evaluatePortalJavascript(navClickJs(keywords, exactOnly), allowNavigation = true) { r ->
            latch.complete(r != null && r.contains("clicked"))
        }
        return kotlinx.coroutines.withTimeoutOrNull(4000) { latch.await() } ?: false
    }

    suspend fun probeSignals(): LoginDetect.Signals? {
        val wv = webView ?: return null
        val latch = kotlinx.coroutines.CompletableDeferred<String>()
        wv.evaluatePortalJavascript(LoginDetect.PROBE_JS) { raw ->
            val json = try {
                if (raw == null || raw == "null") "{}"
                else JSONObject("{\"v\":$raw}").optString("v")
            } catch (e: Exception) { "{}" }
            latch.complete(json)
        }
        val json = kotlinx.coroutines.withTimeoutOrNull(3000) { latch.await() } ?: return null
        return try {
            val o = JSONObject(json)
            val observed = o.optString("url", "")
            val host = CuimsOrigin.host(observed)
            if (host == null || host != CuimsOrigin.host(wv.url)) return null
            LoginDetect.Signals(
                hasPasswordField = o.optBoolean("pw", false),
                url = observed,
                text = o.optString("text", "")
            )
        } catch (e: Exception) { null }
    }

    suspend fun readSectionWhenReady(step: AutoSync.Step): ParseResult {
        var best = ParseResult()
        // Let a portal click start navigation. Then read the current visible page as
        // soon as the requested section is ready rather than sleeping on fast pages.
        if (step.navigate) delay(150)
        kotlinx.coroutines.withTimeoutOrNull(5_000) {
            while (true) {
                if (!loading) {
                    val candidate = extractSuspend()
                    if (!candidate.isEmpty) best = candidate
                    if (AutoSync.sectionCount(step, candidate) > 0) return@withTimeoutOrNull
                }
                delay(300)
            }
        }
        return best
    }

    fun startAutoSync() {
        if (autoRunning) return
        if (!portalLoggedIn) {
            autoArmed = true
            vm.toast("Pehle login karo — login hote hi Auto Sync khud chalega")
            return
        }
        autoArmed = false
        autoTriggered = true
        autoRunning = true
        autoDone = emptySet()
        autoUnavailable = emptySet()
        diag = null
        autoJob = scope.launch {
            val parts = mutableListOf<ParseResult>()
            val notes = mutableListOf<String>()
            try {
                for (step in AutoSync.steps) {
                    autoStep = AutoSync.progressText(step)
                    if (step.navigate) {
                        val history = step.label == "Attendance History"
                        val clicked = clickNav(step.keywords, exactOnly = history)
                        if (!clicked) {
                            if (history && parts.any { it.attendanceHistory.isNotEmpty() }) {
                                autoDone += step.label
                            } else {
                                notes += "${step.label}: portal menu me link nahi mila, skip kiya"
                                autoUnavailable += step.label
                            }
                            continue
                        }
                    }
                    val parsed = readSectionWhenReady(step)
                    if (!parsed.isEmpty) parts += parsed
                    if (AutoSync.sectionCount(step, parsed) == 0) {
                        autoUnavailable += step.label
                        notes += "${step.label}: is page se data nahi mila, skip kiya"
                    } else {
                        autoDone += step.label
                    }
                }
                val confirmed = probeSignals()?.let(LoginDetect::isLoggedIn) == true
                if (!confirmed) {
                    portalLoggedIn = false
                    autoRunning = false
                    autoStep = ""
                    vm.toast("CUIMS session verify nahi hua. Saved records nahi badle.")
                    return@launch
                }
                val merged = AutoSync.merge(parts, notes)
                autoRunning = false
                autoStep = ""
                if (merged.isEmpty) {
                    // Sirf total fail par dialog — warna koi review screen nahi.
                    diag = merged.copy(pageType = "dashboard")
                } else {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    vm.importParsed(merged, ImportSource.CUIMS_AUTO) { go("home") }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                autoRunning = false
                autoStep = ""
                vm.toast("Auto Sync band kar diya")
                throw e
            }
        }
    }
    autoRef.value = { startAutoSync() }

    fun handleSignals(sig: LoginDetect.Signals, triggerAuto: Boolean = true) {
        if (LoginDetect.requiresSignIn(sig)) {
            portalLoggedIn = false
            autoTriggered = false
            if (autoRunning) autoJob?.cancel()
            return
        }
        if (!LoginDetect.isLoggedIn(sig)) return
        val justLoggedIn = !portalLoggedIn
        portalLoggedIn = true
        if (justLoggedIn) {
            CookieManager.getInstance().flush()
            CuimsOrigin.host(sig.url)?.let { if (it != preferredHost) vm.savePreferredCuimsHost(it) }
        }
        if (!vm.profile.value.loggedIn)
            vm.saveProfile(vm.profile.value.copy(loggedIn = true))
        if (triggerAuto && !autoTriggered && !autoRunning) {
            autoTriggered = true
            if (justLoggedIn) vm.toast("Login ho gaya — Auto Sync shuru ho raha hai")
            startAutoSync()
        }
    }

    fun onAutoSyncTap() {
        if (autoRunning) return
        scope.launch {
            val sig = probeSignals()
            if (sig != null && LoginDetect.isLoggedIn(sig)) {
                handleSignals(sig, triggerAuto = false)
                startAutoSync()
            } else {
                portalLoggedIn = false
                autoArmed = true
                vm.toast("Official CUIMS page par login complete karo, phir Sync dabao")
            }
        }
    }
    val tapRef = remember { mutableStateOf<() -> Unit>({}) }
    tapRef.value = { onAutoSyncTap() }

    // Poll ~1s: SPA dashboard renders after onPageFinished, so one-shot
    // detection missed it. Login (or already-logged-in session) auto-starts
    // sync with no tap; autoTriggered guards double-runs and cancel loops.
    LaunchedEffect(webView) {
        if (webView == null) return@LaunchedEffect
        while (true) {
            if (!blockedPage) probeSignals()?.let { handleSignals(it) }
            delay(1000)
        }
    }

    fun openPortal(host: String) {
        val target = "https://$host"
        if (CuimsOrigin.host(target) != host) return
        val view = webView ?: return
        if (autoRunning) autoJob?.cancel()
        blockedPage = false
        portalLoggedIn = false
        autoTriggered = false
        error = null
        view.loadUrl(target)
    }

    fun retryPortal() {
        val view = webView ?: return
        if (!blockedPage && CuimsOrigin.host(view.url) != null) {
            error = null
            view.reload()
        } else {
            openPortal(initialHost ?: CuimsOrigin.STUDENTS)
        }
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        // Slim header only — official login page gets nearly the whole screen.
        Row(
            Modifier.fillMaxWidth()
                .padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = back) { Icon(Icons.Outlined.ArrowBack, "Back") }
            Icon(Icons.Outlined.Lock, null, tint = Palette.Green, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("Official CUIMS Login", style = MaterialTheme.typography.titleMedium, maxLines = 1)
                Text(
                    (CuimsOrigin.host(currentUrl) ?: initialHost ?: CuimsOrigin.STUDENTS) +
                        " · password app kabhi nahi leta",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1
                )
            }
            IconButton(onClick = { showPaste = !showPaste }) {
                Icon(Icons.Outlined.ContentPaste, "Paste data instead")
            }
            IconButton(onClick = { retryPortal() }) { Icon(Icons.Outlined.Refresh, "Reload portal") }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val selectedHost = CuimsOrigin.host(currentUrl) ?: initialHost
            listOf(CuimsOrigin.STUDENTS, CuimsOrigin.LEGACY).forEach { host ->
                FilterChip(selectedHost == host, {
                    vm.savePreferredCuimsHost(host)
                    openPortal(host)
                }, label = { Text(host, style = MaterialTheme.typography.labelSmall) },
                    enabled = webView != null, modifier = Modifier.height(32.dp))
            }
        }
        if (portalLoggedIn) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Text("Login ho gaya ✓ Auto Sync sab data khud le aayega — Profile, Attendance, Timetable, Marks, Result.",
                    style = MaterialTheme.typography.bodySmall, color = Palette.Green)
                Spacer(Modifier.height(6.dp))
                Button(onClick = { tapRef.value() }, enabled = !autoRunning,
                    modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(12.dp)) {
                    Icon(Icons.Outlined.Sync, null); Spacer(Modifier.width(8.dp))
                    Text("Auto Sync — sab data ek saath", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
        error?.let {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Portal load nahi hua: $it", Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall, color = Palette.Red, maxLines = 2)
                TextButton(onClick = { retryPortal() }) { Text("Retry") }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (initialHost != null) AndroidView(factory = { ctx ->
                (CuimsWebViewHolder.webView ?: WebView(ctx).also { CuimsWebViewHolder.webView = it }).apply {
                    // Detach from any previous parent before re-attaching.
                    (parent as? android.view.ViewGroup)?.removeView(this)
                    settings.javaScriptEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    settings.javaScriptCanOpenWindowsAutomatically = false
                    settings.setSupportMultipleWindows(true)
                    settings.domStorageEnabled = true
                    settings.databaseEnabled = true
                    settings.cacheMode = android.webkit.WebSettings.LOAD_DEFAULT
                    settings.loadWithOverviewMode = true
                    settings.useWideViewPort = true
                    settings.setSupportZoom(true)
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
                    settings.textZoom = 100
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webChromeClient = WebChromeClient()
                    webViewClient = object : WebViewClient() {
                        private var uidJob: kotlinx.coroutines.Job? = null

                        override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                            if (!request.isForMainFrame || CuimsOrigin.host(request.url.toString()) != null) return false
                            error = "Only official CUIMS pages open in this app"
                            return true
                        }

                        override fun onPageStarted(v: WebView?, u: String?, f: android.graphics.Bitmap?) {
                            uidJob?.cancel()
                            if (v == null || v !== CuimsWebViewHolder.webView) return
                            if (CuimsOrigin.host(u) == null) {
                                v.stopLoading()
                                loading = false
                                portalLoggedIn = false
                                autoJob?.cancel()
                                currentUrl = ""
                                blockedPage = true
                                error = "Only official CUIMS pages open in this app"
                                return
                            }
                            loading = true
                            currentUrl = u.orEmpty()
                        }
                        override fun onPageFinished(v: WebView?, u: String?) {
                            val host = CuimsOrigin.host(u) ?: return
                            if (v == null || v !== CuimsWebViewHolder.webView ||
                                CuimsOrigin.host(v.url) != host || blockedPage) return
                            loading = false
                            currentUrl = v.url.orEmpty()
                            CookieManager.getInstance().flush()
                            // Guided sync: user chose a target, we navigated via the
                            // portal menu — now auto-extract once the page settles.
                            if (pendingTarget != null) {
                                pendingTarget = null
                                scope.launch { delay(1500); extractRef.value() }
                            }
                            // UID saved in-app -> fill ONLY the User Id field and click
                            // NEXT once, landing directly on password + captcha.
                            // Password/captcha are never touched; final login is never clicked.
                            // Login detection also runs on the 1s poll; probe now too.
                            scope.launch { probeSignals()?.let { handleSignals(it) } }
                            val uid = vm.profile.value.uid.trim()
                            if (uid.isNotEmpty()) {
                                uidJob?.cancel()
                                uidJob = scope.launch {
                                    for (wait in listOf(0L, 400L, 900L, 1600L, 2500L)) {
                                        if (wait > 0) delay(wait)
                                        val sig = probeSignals() ?: continue
                                        if (LoginDetect.isLoggedIn(sig)) break
                                        if (!LoginDetect.isUidStep(sig)) continue
                                        val latch = kotlinx.coroutines.CompletableDeferred<String>()
                                        v.evaluatePortalJavascript(UidAutofill.script(uid), allowNavigation = true) { r ->
                                            latch.complete(r?.trim('"') ?: "")
                                        }
                                        val status = kotlinx.coroutines.withTimeoutOrNull(2000) { latch.await() }
                                        if (status in listOf("password", "next", "already")) break
                                    }
                                }
                            }
                        }
                        override fun onReceivedError(v: WebView?, req: WebResourceRequest?, e: WebResourceError?) {
                            if (req?.isForMainFrame == true) {
                                loading = false
                                error = e?.description?.toString() ?: "Network error — internet check karo"
                            }
                        }
                    }
                    webView = this
                    if (!CuimsWebViewHolder.loadedOnce || CuimsOrigin.host(this.url) == null) {
                        loadUrl("https://$initialHost")
                        CuimsWebViewHolder.loadedOnce = true
                    } else {
                        currentUrl = this.url.orEmpty()
                    }
                }
            }, modifier = Modifier.fillMaxSize())
            if (initialHost == null) CircularProgressIndicator(Modifier.align(Alignment.Center))
            if (blockedPage) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface),
                    contentAlignment = Alignment.Center) {
                    OutlinedButton(onClick = { retryPortal() }) { Text("Return to official CUIMS") }
                }
            }
            if (autoRunning) {
                Box(
                    Modifier.fillMaxSize().background(Color(0xFF050505)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(32.dp)) {
                        Box(
                            Modifier.size(64.dp).background(Palette.BrandRed, RoundedCornerShape(16.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("CU", style = MaterialTheme.typography.headlineSmall, color = Color.White)
                        }
                        Spacer(Modifier.height(16.dp))
                        Text(autoStep.ifBlank { "Auto Sync ho raha hai…" },
                            style = MaterialTheme.typography.titleMedium, color = Color.White)
                        Spacer(Modifier.height(12.dp))
                        AutoSync.steps.forEach { step ->
                            val done = step.label in autoDone
                            val unavailable = step.label in autoUnavailable
                            val active = !unavailable && autoStep.startsWith(step.label)
                            Row(verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth(0.7f).padding(vertical = 3.dp)) {
                                if (done) Icon(Icons.Outlined.CheckCircle, null,
                                    tint = Palette.Green, modifier = Modifier.size(20.dp))
                                else if (active) CircularProgressIndicator(
                                    color = Palette.BrandRedBright, modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp)
                                else Icon(Icons.Outlined.RadioButtonUnchecked, null,
                                    tint = Color(0xFF666666), modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(10.dp))
                                Text(if (unavailable) "${step.label} · not available" else step.label,
                                    color = if (done || active) Color.White else Color(0xFF888888),
                                    style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text("Kuch dabana nahi hai — data aate hi app khud Home par le jayegi",
                            style = MaterialTheme.typography.bodySmall, color = Color(0xFFBDBDBD))
                        Spacer(Modifier.height(20.dp))
                        OutlinedButton(onClick = { autoJob?.cancel() }) {
                            Text("Cancel", color = Color.White)
                        }
                    }
                }
            }
        }
        Text(
            "Login ke baad sab data khud sync hoga — website ghumna nahi padega.",
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Button(onClick = { tapRef.value() }, enabled = !autoRunning,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 12.dp).height(54.dp), shape = RoundedCornerShape(14.dp)) {
            Icon(Icons.Outlined.Sync, null); Spacer(Modifier.width(8.dp))
            Text("Auto Sync — sab data ek saath", style = MaterialTheme.typography.labelLarge)
        }
        if (showPaste) {
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(pasteText, { pasteText = it }, label = { Text("CUIMS page ka text paste karo") },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(120.dp))
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = {
                scope.launch {
                    val parsed = withContext(Dispatchers.Default) { CuimsParser.parse(pasteText) }
                    val localData = parsed.copy(attendance = emptyList())
                    if (localData.isEmpty)
                        vm.toast("Official attendance can only be refreshed from CUIMS.")
                    else {
                        reviewOrigin = ImportSource.PASTED_TEXT
                        result = localData
                    }
                }
            }, Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { Text("Parse & review") }
        }
    }

    DisposableEffect(Unit) {
        onDispose { CookieManager.getInstance().flush() }
    }
    diag?.let { d ->
        val isDashboard = d.pageType == "dashboard"
        AlertDialog(onDismissRequest = { diag = null },
            title = { Text("Data nahi mila") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (isDashboard)
                            "Auto Sync me koi data nahi mila. Dobara try karo — sahi pages khud khulenge, data khud sync hoga."
                        else
                            "Auto Sync me koi data nahi mila. Login pakka karke dobara Auto Sync dabao.",
                        style = MaterialTheme.typography.bodyMedium)
                    if (portalLoggedIn) {
                        Button(onClick = { diag = null; tapRef.value() },
                                Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(12.dp)) {
                                Text("Auto Sync — sab data ek saath", style = MaterialTheme.typography.labelLarge)
                            }
                    }
                    Text("Abhi khula page: ${d.pageTitle.ifBlank { "(title nahi mila)" }} (${d.pageType})",
                        style = MaterialTheme.typography.bodySmall)
                    Text("Portal: ${CuimsOrigin.host(d.pageUrl) ?: CuimsOrigin.host(currentUrl) ?: "—"}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Tables: ${d.tablesFound} · Rows: ${d.rowsFound} · Subjects: 0" +
                        if (d.filteredCount > 0) " · ${d.filteredCount} bakwas rows filter hue" else "",
                        style = MaterialTheme.typography.bodySmall)
                    if (!portalLoggedIn)
                        Text("Lagta hai login abhi pura nahi hua — pehle UID, password aur captcha bhar kar login karo.",
                            style = MaterialTheme.typography.bodySmall, color = Palette.Orange)
                }
            },
            confirmButton = { TextButton(onClick = { diag = null }) { Text("Band karo") } })
    }
    result?.let { r ->
        AlertDialog(onDismissRequest = { result = null }, title = { Text("Review sync data") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${r.attendance.size} subjects · ${r.slots.size} classes · ${r.marks.size} marks · ${r.results.size} results mile. (Tables: ${r.tablesFound}, rows: ${r.rowsFound})",
                        style = MaterialTheme.typography.bodyMedium)
                    r.profile?.takeIf { !it.isEmpty }?.let { p ->
                        Text("Profile: " + listOf(p.name, p.course, p.section, p.mentor)
                            .filter { it.isNotBlank() }.joinToString(" · ") +
                            " (sirf khali fields bharenge)",
                            style = MaterialTheme.typography.bodySmall, color = Palette.Green)
                    }
                    if (r.filteredCount > 0)
                        Text("${r.filteredCount} bakwas rows filter hue (survey/documents/notice) — import nahi honge.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    r.warnings.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = Palette.Orange) }
                    if (r.attendanceHistory.isNotEmpty()) {
                        Text("CUIMS attendance history: ${r.attendanceHistory.size} dated entries",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    r.attendance.take(20).forEach { a ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(a.name, style = MaterialTheme.typography.bodyMedium)
                                if (a.code.isNotBlank())
                                    Text(a.code, style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text("${a.attended}/${a.total}", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    if (r.slots.isNotEmpty()) Text("Timetable: ${r.slots.size} slots import honge", style = MaterialTheme.typography.bodySmall)
                    if (r.marks.isNotEmpty()) Text("Marks: ${r.marks.size} entries import hongi", style = MaterialTheme.typography.bodySmall)
                    Text(
                        if (reviewOrigin.verifiedPortal) "Attendance totals match the latest CUIMS records."
                        else "Pasted text cannot change official attendance.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    scope.launch {
                        val origin = reviewOrigin
                        if (origin.verifiedPortal && probeSignals()?.let(LoginDetect::isLoggedIn) != true) {
                            vm.toast("CUIMS session could not be verified. Nothing was imported.")
                            return@launch
                        }
                        vm.importParsed(r, origin) { result = null; go("home") }
                    }
                }) { Text("Confirm import") }
            },
            dismissButton = { TextButton(onClick = { result = null }) { Text("Cancel") } })
    }
}
