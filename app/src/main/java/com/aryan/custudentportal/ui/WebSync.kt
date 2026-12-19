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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.aryan.custudentportal.domain.AutoSync
import com.aryan.custudentportal.data.ImportSource
import com.aryan.custudentportal.data.PortalSyncReceipt
import com.aryan.custudentportal.domain.CuimsOrigin
import com.aryan.custudentportal.domain.CuimsParser
import com.aryan.custudentportal.domain.LoginDetect
import com.aryan.custudentportal.domain.ParseResult
import com.aryan.custudentportal.domain.UidAutofill
import kotlinx.coroutines.delay
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** A committed Room write may outlive a cancelled screen. Do not reopen that screen or announce a stale receipt. */
internal suspend fun finishVisibleImport(
    save: suspend () -> PortalSyncReceipt?, deliver: (PortalSyncReceipt) -> Unit
) {
    val receipt = save() ?: return
    currentCoroutineContext().ensureActive()
    deliver(receipt)
}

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
    internal var navigation = CuimsNavigationEpoch()
        private set
    var webView: WebView? = null
        set(value) {
            if (field !== value) {
                navigation = CuimsNavigationEpoch()
                lastVerifiedDetailUrl = null
            }
            field = value
        }
    var loadedOnce: Boolean = false
    // Navigation hint only. A new screen must still observe a fresh official
    // dashboard; this hint never authenticates a session or permits imports.
    internal var lastVerifiedDetailUrl: String? = null
}

/** UI-thread-only state for one retained WebView, not authentication evidence. */
internal class CuimsNavigationEpoch {
    data class Stamp(val url: String, val epoch: Long)

    private var epoch = 0L
    private var startedUrl: String? = null
    private var committed = false

    fun start(url: String? = null) {
        epoch++
        startedUrl = url?.takeIf { CuimsOrigin.host(it) != null }
        committed = false
    }

    private fun matches(currentUrl: String?, eventUrl: String?): Boolean =
        currentUrl == eventUrl && CuimsOrigin.host(eventUrl) != null

    fun commitVisible(currentUrl: String?, eventUrl: String?): Boolean {
        if (committed || !matches(currentUrl, eventUrl) ||
            (startedUrl != null && startedUrl != eventUrl)) return false
        committed = true
        return true
    }

    fun isReadyCallback(currentUrl: String?, eventUrl: String?): Boolean =
        committed && matches(currentUrl, eventUrl)

    fun failLoading(currentUrl: String?, eventUrl: String?): Boolean {
        if (committed || !matches(currentUrl, eventUrl) ||
            (startedUrl != null && startedUrl != eventUrl)) return false
        start()
        return true
    }

    // For correlating an HTTP diagnostic only. This does not make an uncommitted document readable.
    fun identifyResponse(currentUrl: String?, eventUrl: String?): Stamp? =
        if (eventUrl != null && matches(currentUrl, eventUrl) && (startedUrl == null || startedUrl == eventUrl))
            Stamp(eventUrl, epoch) else null

    fun capture(url: String?): Stamp? =
        url?.takeIf { committed && CuimsOrigin.host(it) != null }?.let { Stamp(it, epoch) }

    fun isCurrent(stamp: Stamp, currentUrl: String?): Boolean =
        committed && stamp.epoch == epoch && matches(currentUrl, stamp.url)

    // A click can start a real main-frame navigation before its JS callback
    // arrives. Preserve that signal, never the discarded document's JS data.
    fun startedAfter(stamp: Stamp, currentUrl: String?): Boolean =
        epoch > stamp.epoch && startedUrl != null && CuimsOrigin.host(currentUrl) != null
}

internal class CuimsEntryRecovery(private val retainedDetailUrl: String? = null) {
    private var returnedToEntry = false

    /** One automatic return per screen, only from the retained verified detail. */
    fun entryForRetainedDetail(currentUrl: String?, signals: LoginDetect.Signals, preserveHumanStep: Boolean = false): String? {
        if (returnedToEntry || retainedDetailUrl == null || currentUrl != retainedDetailUrl) return null
        val entry = entryForRetry(currentUrl, signals, preserveHumanStep) ?: return null
        returnedToEntry = true
        return entry
    }

    companion object {
        /** Never navigate an active sign-in step, a confirmed dashboard, or a stale probe. */
        fun entryForRetry(currentUrl: String?, signals: LoginDetect.Signals?, preserveHumanStep: Boolean = false): String? {
            if (preserveHumanStep) return null
            val host = CuimsOrigin.host(currentUrl) ?: return null
            if (signals == null || signals.url != currentUrl ||
                LoginDetect.requiresSignIn(signals) || LoginDetect.isLoggedIn(signals)) return null
            return "https://$host"
        }
    }
}

private fun WebView.capturePortalDocument(): CuimsNavigationEpoch.Stamp? =
    if (CuimsWebViewHolder.webView === this) CuimsWebViewHolder.navigation.capture(url) else null

private fun WebView.isCurrentPortalDocument(stamp: CuimsNavigationEpoch.Stamp): Boolean =
    CuimsWebViewHolder.webView === this && CuimsWebViewHolder.navigation.isCurrent(stamp, url)

private data class CuimsJsReply(val value: String? = null, val navigationStarted: Boolean = false)

private fun WebView.evaluatePortalJavascript(
    script: String,
    allowNavigation: Boolean = false,
    callback: (CuimsJsReply) -> Unit
) {
    val navigation = CuimsWebViewHolder.navigation
    val stamp = capturePortalDocument()
    val host = CuimsOrigin.host(stamp?.url)
    if (stamp == null || host == null) { callback(CuimsJsReply()); return }
    val expectedUrl = JSONObject.quote(stamp.url)
    val guarded = """(function(){
        if (window.top !== window || window.location.protocol !== 'https:' ||
            window.location.hostname !== '$host' ||
            (window.location.port !== '' && window.location.port !== '443') ||
            window.location.href !== new URL($expectedUrl).href ||
            document.readyState === 'loading') return null;
        return (${script.trim()});
    })()"""
    evaluateJavascript(guarded) { raw ->
        callback(when {
            CuimsWebViewHolder.webView !== this || CuimsWebViewHolder.navigation !== navigation -> CuimsJsReply()
            isCurrentPortalDocument(stamp) -> CuimsJsReply(raw)
            allowNavigation && navigation.startedAfter(stamp, url) -> CuimsJsReply(navigationStarted = true)
            else -> CuimsJsReply()
        })
    }
}

private fun navClickJs(keyword: String): String = navClickJs(listOf(keyword))

private fun navClickJs(keywords: List<String>, exactOnly: Boolean = false): String {
    val selector = "a,button,[role=link],[role=button],[role=menuitem]"
    return "(function(){var ks=" + org.json.JSONArray(keywords).toString() + ";" +
    "var els=document.querySelectorAll('$selector');" +
    "for(var j=0;j<ks.length;j++){var k=ks[j];" +
    "for(var i=0;i<els.length;i++){var e=els[i];var css=getComputedStyle(e);" +
    "if(e.disabled||e.getAttribute('aria-disabled')==='true'||!e.getClientRects().length||css.visibility!=='visible'||css.display==='none')continue;" +
    "var t=(e.innerText||e.getAttribute('aria-label')||'').trim().toLowerCase();" +
    "if(t===k||(!${exactOnly}&&t.length<40&&t.indexOf(k)>=0)){e.click();return 'clicked';}}}" +
    "return 'notfound';})()"
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun CuimsSyncScreen(vm: AppViewModel, back: () -> Unit, autoStart: Boolean = false, resultsOnly: Boolean = false, go: (String) -> Unit) {
    val steps = if (resultsOnly) AutoSync.steps.filter { it.label in setOf("Profile", "Result") } else AutoSync.steps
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
    var autoRead by remember { mutableStateOf<Set<String>>(emptySet()) }
    var autoUnavailable by remember { mutableStateOf<Set<String>>(emptySet()) }
    var autoArmed by remember { mutableStateOf(autoStart || !vm.profile.value.loggedIn) }
    var officialChallenge by remember { mutableStateOf(false) }
    var showOfficialStep by remember { mutableStateOf(false) }
    var verifiedSessionHost by remember { mutableStateOf<String?>(null) }
    var entryRecovery by remember { mutableStateOf(CuimsEntryRecovery()) }
    var initialCheck by remember(resultsOnly) { mutableStateOf(InitialResultsCheck()) }
    var httpHint by remember { mutableStateOf<Pair<CuimsNavigationEpoch.Stamp, Int>?>(null) }
    val initialUnavailable = resultsOnly && initialCheck.retryAvailable
    val showPortalUi = !resultsOnly || officialChallenge || showOfficialStep ||
        initialCheck.stage == InitialResultsCheck.Stage.HUMAN_STEP
    var attemptedUidStep by remember { mutableStateOf(false) }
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
        val document = wv.capturePortalDocument()
        if (document == null) {
            guidedBusy = false
            return
        }
        loading = true
        wv.evaluatePortalJavascript(CuimsParser.EXTRACT_JS) { reply ->
            scope.launch {
                val raw = reply.value
                val parsed = withContext(Dispatchers.Default) {
                    val json = try {
                        if (raw == null || raw == "null") "{}"
                        else JSONObject("{\"v\":$raw}").optString("v")
                    } catch (e: Exception) { "{}" }
                    CuimsParser.parseExtractorJson(json)
                }
                guidedBusy = false
                if (!wv.isCurrentPortalDocument(document)) return@launch
                loading = false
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
        wv.evaluatePortalJavascript(navClickJs(label.lowercase()), allowNavigation = true) { reply ->
            if (reply.value?.contains("clicked") != true && !reply.navigationStarted) {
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
        wv.evaluatePortalJavascript(CuimsParser.EXTRACT_JS) { reply ->
            val raw = reply.value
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
        wv.evaluatePortalJavascript(navClickJs(keywords, exactOnly), allowNavigation = true) { reply ->
            latch.complete(reply.value?.contains("clicked") == true || reply.navigationStarted)
        }
        return kotlinx.coroutines.withTimeoutOrNull(4000) { latch.await() } ?: false
    }

    suspend fun probeSignals(): LoginDetect.Signals? {
        val attempt = initialCheck.attempt
        if (resultsOnly && !initialCheck.accepts(attempt)) return null
        val wv = webView ?: return null
        val document = wv.capturePortalDocument() ?: return null
        val latch = kotlinx.coroutines.CompletableDeferred<String>()
        wv.evaluatePortalJavascript(LoginDetect.PROBE_JS) { reply ->
            val raw = reply.value
            val json = try {
                if (raw == null || raw == "null") "{}"
                else JSONObject("{\"v\":$raw}").optString("v")
            } catch (e: Exception) { "{}" }
            latch.complete(json)
        }
        val json = kotlinx.coroutines.withTimeoutOrNull(3000) { latch.await() } ?: return null
        if (!wv.isCurrentPortalDocument(document) || (resultsOnly && !initialCheck.accepts(attempt))) return null
        return try {
            val o = JSONObject(json)
            val observed = o.optString("url", "")
            val host = CuimsOrigin.host(observed)
            if (host == null || host != CuimsOrigin.host(wv.url)) return null
            LoginDetect.Signals(
                hasPasswordField = o.optBoolean("pw", false),
                url = observed,
                text = o.optString("text", ""),
                hasCaptchaField = o.optBoolean("captcha"),
                hasUidField = o.optBoolean("uid")
            )
        } catch (e: Exception) { null }
    }

    suspend fun readSectionWhenReady(step: AutoSync.Step, previousUrl: String? = null): ParseResult {
        var best = ParseResult()
        // Let a portal click start navigation. Then read the current visible page as
        // soon as the requested section is ready rather than sleeping on fast pages.
        if (step.navigate) delay(150)
        kotlinx.coroutines.withTimeoutOrNull(5_000) {
            while (true) {
                if (!loading) {
                    val view = webView
                    val document = view?.capturePortalDocument()
                    if (view == null || document == null) {
                        delay(300)
                        continue
                    }
                    val before = probeSignals()
                    val host = CuimsOrigin.host(before?.url)
                    if (before == null || host == null || LoginDetect.requiresSignIn(before)) {
                        delay(300)
                        continue
                    }
                    val candidate = extractSuspend()
                    val after = probeSignals()
                    val identifiesSection = AutoSync.identifiesSection(step, candidate)
                    val dashboardConfirmed = LoginDetect.isLoggedIn(before) &&
                        after?.let(LoginDetect::isLoggedIn) == true
                    // Detail pages may omit dashboard links. Only read those after an
                    // observed login on this exact official host and a matching heading.
                    val knownDetail = verifiedSessionHost == host && identifiesSection
                    val matchesNavigation = !step.navigate || identifiesSection ||
                        (previousUrl != null && previousUrl != before.url)
                    if (after == null || after.url != before.url || LoginDetect.requiresSignIn(after) ||
                        !view.isCurrentPortalDocument(document) ||
                        !(dashboardConfirmed || knownDetail) || !matchesNavigation) {
                        delay(300)
                        continue
                    }
                    if (knownDetail && !dashboardConfirmed) {
                        CuimsWebViewHolder.lastVerifiedDetailUrl = after.url
                    }
                    if (!candidate.isEmpty || candidate.resultGaps.isNotEmpty()) best = if ((best.isEmpty && best.resultGaps.isEmpty()) || step.label !in setOf("Profile", "Result"))
                        candidate else AutoSync.merge(listOf(best, candidate), emptyList())
                    if (when (step.label) {
                        "Result" -> AutoSync.missingFields(step, best).isEmpty()
                        "Profile" -> candidate.profile?.let { p ->
                            listOf(p.name, p.course, p.section, p.mentor).none { it.isBlank() }
                        } == true
                        else -> AutoSync.sectionCount(step, candidate) > 0
                    }) return@withTimeoutOrNull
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
        autoRead = emptySet()
        autoUnavailable = emptySet()
        diag = null
        autoJob = scope.launch {
            val parts = mutableListOf<ParseResult>()
            val notes = mutableListOf<String>()
            try {
                for (step in steps) {
                    autoStep = AutoSync.progressText(step)
                    val previousUrl = webView?.url
                    if (step.navigate) {
                        val history = step.label == "Attendance History"
                        val clicked = clickNav(step.keywords, exactOnly = history) || run {
                            delay(600)
                            clickNav(step.keywords, exactOnly = history) ||
                                (clickNav(listOf("dashboard", "home"), exactOnly = true) && run {
                                    delay(850)
                                    clickNav(step.keywords, exactOnly = history)
                                })
                        }
                        if (!clicked) {
                            if (history && parts.any { it.attendanceHistory.isNotEmpty() }) {
                                autoRead += step.label
                            } else {
                                notes += "${step.label}: portal menu me link nahi mila, skip kiya"
                                autoUnavailable += step.label
                            }
                            continue
                        }
                    }
                    val parsed = readSectionWhenReady(step, previousUrl)
                    if (!parsed.isEmpty || parsed.resultGaps.isNotEmpty()) parts += parsed
                    if (step.label == "Profile") {
                        val p = parsed.profile
                        if (p == null || listOf(p.name, p.course, p.section, p.mentor).any { it.isBlank() }) {
                            val profileStep = AutoSync.Step("Profile", listOf("my profile", "student profile", "profile"), true)
                            val profilePreviousUrl = webView?.url
                            if (clickNav(profileStep.keywords, exactOnly = true)) {
                                val detail = readSectionWhenReady(profileStep, profilePreviousUrl)
                                if (!detail.isEmpty) parts += detail
                            }
                        }
                    }
                    val observed = if (step.label == "Profile") AutoSync.merge(parts, emptyList()) else parsed
                    val missing = AutoSync.missingFields(step, observed)
                    if (missing.isNotEmpty()) {
                        autoUnavailable += step.label
                        notes += "${step.label}: missing ${missing.joinToString()}"
                    } else {
                        autoRead += step.label
                    }
                }
                val confirmed = probeSignals()?.let(LoginDetect::isLoggedIn) == true
                if (!confirmed) {
                    portalLoggedIn = false
                    notes += "Final CUIMS page could not be verified; only data verified while reading was kept."
                }
                val merged = AutoSync.merge(parts, notes)
                if (merged.isEmpty) {
                    // Sirf total fail par dialog — warna koi review screen nahi.
                    if (resultsOnly) {
                        val why = merged.resultGaps.takeIf { it.isNotEmpty() }?.joinToString()
                        vm.toast(if (why == null) "CUIMS did not return any new results or CGPA. Saved data was kept."
                            else "Result sync incomplete: $why. Any previously saved data was kept.")
                        back()
                    } else diag = merged.copy(pageType = "dashboard")
                } else {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    autoStep = "Saving records…"
                    finishVisibleImport({ vm.saveParsed(merged, ImportSource.CUIMS_AUTO) }) { receipt ->
                        val storage = if (receipt.profileStoreUnavailable) " Profile and CGPA storage unavailable." else ""
                        if (resultsOnly) {
                            val missing = receipt.incompleteParts(steps.last(), merged)
                            if (missing.isNotEmpty()) vm.toast("Result sync incomplete. Not fully saved: " + missing.joinToString() + storage)
                        } else if (receipt.savedAnything) {
                            val incomplete = steps.filter { receipt.incompleteParts(it, merged).isNotEmpty() }
                            if (incomplete.isNotEmpty()) vm.toast("Sync incomplete: " + incomplete.joinToString { it.label } + storage)
                        }
                        go(if (resultsOnly) "result" else "home")
                    }
                }
            } finally {
                autoRunning = false
                autoStep = ""
            }
        }
    }
    autoRef.value = { startAutoSync() }

    fun loadPortalEntry(host: String) {
        val target = "https://$host"
        val view = webView ?: return
        if (CuimsOrigin.host(target) != host) return
        if (autoRunning) autoJob?.cancel()
        blockedPage = false
        loading = true
        portalLoggedIn = false
        verifiedSessionHost = null
        officialChallenge = false
        attemptedUidStep = false
        autoTriggered = false
        error = null
        CuimsWebViewHolder.lastVerifiedDetailUrl = null
        CuimsWebViewHolder.navigation.start()
        view.loadUrl(target)
    }

    fun handleSignals(sig: LoginDetect.Signals, triggerAuto: Boolean = true) {
        val url = webView?.url
        if (loading || blockedPage || sig.url != url || CuimsOrigin.host(url) == null) return
        if (resultsOnly) {
            if (!initialCheck.accepts(initialCheck.attempt)) return
            initialCheck = initialCheck.observe(initialCheck.attempt, url, sig)
            val hint = httpHint
            if (initialCheck.acceptsEarlyLoadFailure() && hint != null &&
                webView?.isCurrentPortalDocument(hint.first) == true &&
                InitialResultsCheck.confirmsUnavailableResponse(hint.second, sig)) {
                initialCheck = initialCheck.timedOut(initialCheck.attempt)
                autoArmed = false
                return
            }
        }
        if (LoginDetect.requiresSignIn(sig)) {
            if (LoginDetect.isUidStep(sig)) {
                val uid = vm.profile.value.uid.trim()
                val view = webView
                if (sig.hasUidField && !attemptedUidStep && uid.isNotEmpty() && view != null) {
                    attemptedUidStep = true
                    view.evaluatePortalJavascript(UidAutofill.script(uid), allowNavigation = true) { }
                }
            } else attemptedUidStep = false
            officialChallenge = true
            CuimsWebViewHolder.lastVerifiedDetailUrl = null
            verifiedSessionHost = null
            portalLoggedIn = false
            autoTriggered = false
            if (autoRunning) {
                autoArmed = true
                autoJob?.cancel()
            }
            return
        }
        if (!LoginDetect.isLoggedIn(sig)) {
            if (triggerAuto && autoArmed && !autoTriggered && !autoRunning &&
                !officialChallenge && !showOfficialStep && error == null) {
                entryRecovery.entryForRetainedDetail(url, sig, resultsOnly && initialCheck.humanStepActive)
                    ?.let(CuimsOrigin::host)?.let { loadPortalEntry(it) }
            }
            return
        }
        CuimsWebViewHolder.lastVerifiedDetailUrl = null
        val justLoggedIn = !portalLoggedIn
        if (resultsOnly) error = null
        officialChallenge = false
        showOfficialStep = false
        attemptedUidStep = false
        verifiedSessionHost = CuimsOrigin.host(sig.url)
        portalLoggedIn = true
        if (justLoggedIn) {
            CookieManager.getInstance().flush()
            CuimsOrigin.host(sig.url)?.let { if (it != preferredHost) vm.savePreferredCuimsHost(it) }
        }
        if (!vm.profile.value.loggedIn) vm.rememberLocalDashboard()
        if (triggerAuto && autoArmed && !autoTriggered && !autoRunning) {
            autoTriggered = true
            startAutoSync()
        }
    }

    fun onAutoSyncTap() {
        val attempt = initialCheck.attempt
        if (autoRunning || loading || blockedPage || (resultsOnly && !initialCheck.accepts(attempt))) return
        autoArmed = true
        scope.launch {
            val view = webView ?: return@launch
            val sig = probeSignals()
            val liveUrl = view.url
            if (view !== webView || autoRunning || loading || blockedPage ||
                (resultsOnly && !initialCheck.accepts(attempt)) || (sig != null && sig.url != liveUrl)) return@launch
            if (sig != null && LoginDetect.isLoggedIn(sig)) {
                handleSignals(sig, triggerAuto = false)
                startAutoSync()
            } else if (sig != null && LoginDetect.requiresSignIn(sig)) {
                handleSignals(sig, triggerAuto = false)
                vm.toast("Complete the CUIMS step. Sync will resume automatically.")
            } else {
                portalLoggedIn = false
                val entryHost = if (!officialChallenge) {
                    CuimsEntryRecovery.entryForRetry(liveUrl, sig, resultsOnly && initialCheck.humanStepActive)?.let(CuimsOrigin::host)
                } else null
                if (entryHost != null) loadPortalEntry(entryHost)
                else vm.toast("Could not confirm the CUIMS session yet. Retry or return to saved data.")
            }
        }
    }
    val tapRef = remember { mutableStateOf<() -> Unit>({}) }
    tapRef.value = { onAutoSyncTap() }

    // Poll ~1s: SPA dashboard renders after onPageFinished, so one-shot
    // detection missed it. Login (or already-logged-in session) auto-starts
    // sync with no tap; autoTriggered guards double-runs and cancel loops.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, webView) {
        val listener = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && webView != null) {
                scope.launch(Dispatchers.IO) { CookieManager.getInstance().flush() }
            }
        }
        lifecycle.addObserver(listener)
        onDispose { lifecycle.removeObserver(listener) }
    }

    // Independent of onPageFinished, JS callbacks, or the preferred-host load. A silent
    // renderer or a maintenance page must leave a usable path back to cached results.
    LaunchedEffect(resultsOnly, initialCheck.attempt, initialCheck.stage) {
        if (!resultsOnly || initialCheck.stage != InitialResultsCheck.Stage.CHECKING) return@LaunchedEffect
        val token = initialCheck.attempt
        delay(InitialResultsCheck.DEADLINE_MS)
        val next = initialCheck.timedOut(token)
        if (next.retryAvailable && next != initialCheck) {
            initialCheck = next
            autoArmed = false
        }
    }

    LaunchedEffect(webView, initialUnavailable) {
        if (webView == null || initialUnavailable) return@LaunchedEffect
        while (true) {
            if (!blockedPage && !loading) probeSignals()?.let { handleSignals(it) }
            delay(1000)
        }
    }

    fun openPortal(host: String) {
        val view = webView ?: return
        if (LoginDetect.shouldOpenHost(view.url, host, blockedPage)) loadPortalEntry(host)
    }

    fun retryPortal() {
        if (autoRunning) return
        if (resultsOnly) {
            initialCheck = initialCheck.retry()
            httpHint = null
            error = null
        }
        val token = initialCheck.attempt
        if (autoStart || resultsOnly) {
            autoArmed = true
            autoTriggered = false
        }
        val view = webView ?: return
        if (blockedPage || CuimsOrigin.host(view.url) == null) {
            openPortal(initialHost ?: CuimsOrigin.STUDENTS)
            return
        }
        if (loading) {
            // Explicit refresh can retry a stalled load; don't infer the page state.
            CuimsWebViewHolder.navigation.start()
            view.reload()
            return
        }
        scope.launch {
            val sig = probeSignals()
            if (view !== webView || autoRunning || loading || blockedPage ||
                (resultsOnly && !initialCheck.accepts(token)) || (sig != null && sig.url != view.url)) return@launch
            if (resultsOnly && sig != null && (LoginDetect.requiresSignIn(sig) || LoginDetect.isLoggedIn(sig))) {
                handleSignals(sig)
                return@launch
            }
            val entryHost = if (!officialChallenge) {
                CuimsEntryRecovery.entryForRetry(view.url, sig, resultsOnly && initialCheck.humanStepActive)?.let(CuimsOrigin::host)
            } else null
            if (entryHost != null) loadPortalEntry(entryHost)
            else {
                error = null
                loading = true
                CuimsWebViewHolder.navigation.start()
                view.reload()
            }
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
                Text(if (resultsOnly && !officialChallenge) "Sync results" else "Official CUIMS", style = MaterialTheme.typography.titleMedium, maxLines = 1)
                Text(
                    (CuimsOrigin.host(currentUrl) ?: initialHost ?: CuimsOrigin.STUDENTS) +
                        " · password app kabhi nahi leta",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1
                )
            }
            if (!resultsOnly) IconButton(onClick = { showPaste = !showPaste }) {
                Icon(Icons.Outlined.ContentPaste, "Paste data instead")
            }
            IconButton(onClick = { retryPortal() }) { Icon(Icons.Outlined.Refresh, "Reload portal") }
        }
        if (showPortalUi) Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val selectedHost = CuimsOrigin.host(currentUrl) ?: initialHost
            listOf(CuimsOrigin.STUDENTS, CuimsOrigin.LEGACY).forEach { host ->
                FilterChip(selectedHost == host, { openPortal(host) },
                    label = { Text(host, style = MaterialTheme.typography.labelSmall) },
                    enabled = webView != null, modifier = Modifier.height(32.dp))
            }
        }
        if (loading && !initialUnavailable) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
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

                        override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                            if (!request.isForMainFrame) return false
                            val target = request.url.toString()
                            if (CuimsOrigin.host(target) != null) {
                                if (request.isRedirect && v === CuimsWebViewHolder.webView) {
                                    CuimsWebViewHolder.navigation.start(target)
                                    loading = true
                                }
                                return false
                            }
                            error = "Only official CUIMS pages open in this app"
                            return true
                        }

                        override fun onPageStarted(v: WebView?, u: String?, f: android.graphics.Bitmap?) {
                            if (v == null || v !== CuimsWebViewHolder.webView) return
                            CuimsWebViewHolder.navigation.start(u)
                            if (!resultsOnly || !initialCheck.humanStepActive) officialChallenge = false
                            CuimsWebViewHolder.lastVerifiedDetailUrl = null
                            if (CuimsOrigin.host(u) == null) {
                                v.stopLoading()
                                loading = false
                                portalLoggedIn = false
                                autoJob?.cancel()
                                currentUrl = ""
                                blockedPage = true
                                verifiedSessionHost = null
                                error = "Only official CUIMS pages open in this app"
                                return
                            }
                            loading = true
                            currentUrl = u.orEmpty()
                        }
                        private fun documentReady(v: WebView) {
                            val document = v.capturePortalDocument() ?: return
                            loading = false
                            currentUrl = document.url
                            CookieManager.getInstance().flush()
                            if (pendingTarget != null) {
                                pendingTarget = null
                                scope.launch {
                                    delay(1500)
                                    if (v.isCurrentPortalDocument(document)) extractRef.value()
                                }
                            }
                            // A commit only makes the new document available; its
                            // visible sign-in/dashboard signals still decide what can sync.
                            scope.launch { probeSignals()?.let { handleSignals(it) } }
                        }

                        override fun onPageCommitVisible(v: WebView?, u: String?) {
                            if (v == null || v !== CuimsWebViewHolder.webView || blockedPage ||
                                !CuimsWebViewHolder.navigation.commitVisible(v.url, u)) return
                            documentReady(v)
                        }

                        override fun onPageFinished(v: WebView?, u: String?) {
                            if (v == null || v !== CuimsWebViewHolder.webView || blockedPage ||
                                !CuimsWebViewHolder.navigation.isReadyCallback(v.url, u)) return
                            // A late finish (even for the same URL) cannot make
                            // the previous document readable before a fresh commit.
                            if (!loading) scope.launch { probeSignals()?.let { handleSignals(it) } }
                        }
                        private fun currentLoadError(v: WebView?, req: WebResourceRequest?, message: String) {
                            if (v == null || v !== CuimsWebViewHolder.webView || req?.isForMainFrame != true) return
                            val initial = resultsOnly && initialCheck.stage == InitialResultsCheck.Stage.CHECKING
                            if (resultsOnly && (initialCheck.retryAvailable ||
                                (initial && !initialCheck.acceptsEarlyLoadFailure()))) return
                            if (!CuimsWebViewHolder.navigation.failLoading(v.url, req.url.toString())) return
                            if (initial) initialCheck = initialCheck.timedOut(initialCheck.attempt)
                            CuimsWebViewHolder.lastVerifiedDetailUrl = null
                            loading = false
                            portalLoggedIn = false
                            if (!resultsOnly || !initialCheck.humanStepActive) {
                                officialChallenge = false
                                autoArmed = false
                            }
                            verifiedSessionHost = null
                            autoJob?.cancel()
                            error = message
                        }
                        override fun onReceivedError(v: WebView?, req: WebResourceRequest?, e: WebResourceError?) {
                            currentLoadError(v, req, e?.description?.toString() ?: "Couldn’t reach CUIMS.")
                        }
                        override fun onReceivedHttpError(v: WebView?, req: WebResourceRequest?, response: android.webkit.WebResourceResponse?) {
                            val code = response?.statusCode ?: return
                            if (!resultsOnly || !initialCheck.acceptsEarlyLoadFailure() ||
                                !InitialResultsCheck.isHardHttpFailure(code) || v == null ||
                                v !== CuimsWebViewHolder.webView || req?.isForMainFrame != true) return
                            val stamp = CuimsWebViewHolder.navigation.identifyResponse(v.url, req.url.toString()) ?: return
                            httpHint = stamp to code
                        }
                    }
                    webView = this
                    if (!CuimsWebViewHolder.loadedOnce || CuimsOrigin.host(this.url) == null) {
                        loadPortalEntry(initialHost)
                        CuimsWebViewHolder.loadedOnce = true
                    } else {
                        currentUrl = this.url.orEmpty()
                        entryRecovery = CuimsEntryRecovery(CuimsWebViewHolder.lastVerifiedDetailUrl)
                    }
                }
            }, update = { view ->
                val hidePortal = !showPortalUi
                view.alpha = if (hidePortal) 0f else 1f
                view.importantForAccessibility = if (hidePortal)
                    android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                else android.view.View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                view.setOnTouchListener(if (hidePortal) android.view.View.OnTouchListener { _, _ -> true } else null)
            }, modifier = Modifier.fillMaxSize())
            if (initialHost == null && !initialUnavailable) CircularProgressIndicator(Modifier.align(Alignment.Center))
            if (blockedPage) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface),
                    contentAlignment = Alignment.Center) {
                    OutlinedButton(onClick = { retryPortal() }) { Text("Return to official CUIMS") }
                }
            }
            if (resultsOnly && !showPortalUi && !autoRunning && !blockedPage) {
                ResultsEntryPanel(initialUnavailable || error != null,
                    failedAfterVerification = error != null && initialCheck.stage == InitialResultsCheck.Stage.VERIFIED,
                    onBack = back, onShowOfficial = {
                    showOfficialStep = true
                    if (initialCheck.retryAvailable) initialCheck = initialCheck.retry()
                    initialCheck = initialCheck.showHumanStep(initialCheck.attempt)
                    autoArmed = true
                })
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
                        steps.forEach { step ->
                            val read = step.label in autoRead
                            val unavailable = step.label in autoUnavailable
                            val active = !read && !unavailable && autoStep.startsWith(step.label)
                            Row(verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth(0.7f).padding(vertical = 3.dp)) {
                                if (read) Icon(Icons.Outlined.CheckCircle, null,
                                    tint = Color(0xFFBDBDBD), modifier = Modifier.size(20.dp))
                                else if (active) CircularProgressIndicator(
                                    color = Palette.BrandRedBright, modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp)
                                else Icon(Icons.Outlined.RadioButtonUnchecked, null,
                                    tint = Color(0xFF666666), modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(10.dp))
                                Text(when {
                                    read -> "${step.label} · read"
                                    unavailable -> "${step.label} · not fully read"
                                    else -> step.label
                                }, color = if (read || active) Color.White else Color(0xFF888888),
                                    style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(if (resultsOnly) "Saved results stay available while CUIMS is checked." else "Kuch dabana nahi hai — data aate hi app khud Home par le jayegi",
                            style = MaterialTheme.typography.bodySmall, color = Color(0xFFBDBDBD))
                        Spacer(Modifier.height(20.dp))
                        OutlinedButton(onClick = {
                            autoArmed = false
                            autoJob?.cancel()
                        }) {
                            Text("Cancel", color = Color.White)
                        }
                    }
                }
            }
        }
        Text(
            when {
                initialUnavailable -> "No new results were fetched."
                officialChallenge -> "Complete the step shown by CUIMS. Your saved data stays available."
                resultsOnly && initialCheck.humanStepActive -> "Official CUIMS is open in the app."
                loading -> "Checking your CUIMS session…"
                portalLoggedIn -> "CUIMS session active. Sync available records when needed."
                else -> "Sync waits for a verified CUIMS session."
            },
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        val explicitInitialRetry = resultsOnly && (initialCheck.stage == InitialResultsCheck.Stage.CHECKING ||
            initialUnavailable || error != null)
        Button(onClick = { if (explicitInitialRetry) retryPortal() else tapRef.value() },
            enabled = !autoRunning && (!loading || explicitInitialRetry) && !blockedPage,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 12.dp).height(54.dp), shape = RoundedCornerShape(14.dp)) {
            Icon(Icons.Outlined.Sync, null); Spacer(Modifier.width(8.dp))
            Text(if (resultsOnly) "Retry result sync" else "Sync available data", style = MaterialTheme.typography.labelLarge)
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
                                Text(if (resultsOnly) "Retry result sync" else "Sync available data", style = MaterialTheme.typography.labelLarge)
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
                    if (r.slots.isNotEmpty()) Text("Timetable: ${r.slots.size} classes found", style = MaterialTheme.typography.bodySmall)
                    if (r.marks.isNotEmpty()) Text("Marks: ${r.marks.size} entries found", style = MaterialTheme.typography.bodySmall)
                    Text(
                        if (reviewOrigin.verifiedPortal) "Only matched CUIMS records can update official attendance."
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
                        finishVisibleImport({ vm.saveParsed(r, origin) }) { result = null; go("home") }
                    }
                }) { Text("Confirm import") }
            },
            dismissButton = { TextButton(onClick = { result = null }) { Text("Cancel") } })
    }
}


/** Pure screen state: the last saved results remain accessible even if CUIMS never responds. */
@Composable
internal fun ResultsEntryPanel(
    unavailable: Boolean, failedAfterVerification: Boolean, onBack: () -> Unit, onShowOfficial: () -> Unit
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (unavailable) {
                Text(if (failedAfterVerification) "CUIMS couldn’t finish refreshing results." else "CUIMS didn’t confirm a session.")
                Text("Any previously saved results and CGPA were kept.", style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = onBack) { Text("Back to saved results") }
            } else {
                Text("Checking CUIMS for your results…")
            }
            OutlinedButton(onClick = onShowOfficial) { Text("Open official sign-in in app") }
        }
    }
}
