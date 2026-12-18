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
import com.aryan.custudentportal.domain.CuimsParser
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

private const val LOGIN_STATE_JS = """
(function(){
  var pw=document.querySelector('input[type=password]');
  var txt=(document.body?document.body.innerText:'').toLowerCase();
  var loggedIn=!pw && (txt.indexOf('logout')>=0||txt.indexOf('dashboard')>=0||txt.indexOf('attendance')>=0&&txt.indexOf('timetable')>=0);
  return loggedIn?'loggedin':'login';
})()
"""

private fun navClickJs(keyword: String): String =
    "(function(){var k=" + org.json.JSONObject.quote(keyword) + ";" +
    "var els=document.querySelectorAll('a,button,li,div,span');" +
    "for(var i=0;i<els.length;i++){var e=els[i];var t=(e.innerText||e.textContent||'').trim().toLowerCase();" +
    "if(t===k||(t.length<40&&t.indexOf(k)>=0)){e.click();return 'clicked';}}" +
    "return 'notfound';})()"

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun CuimsSyncScreen(vm: AppViewModel, back: () -> Unit, go: (String) -> Unit) {
    var url by remember { mutableStateOf("https://students.cuchd.in") }
    var currentUrl by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<ParseResult?>(null) }
    var pasteText by remember { mutableStateOf("") }
    var showPaste by remember { mutableStateOf(false) }
    var replace by remember { mutableStateOf(false) }
    val profile by vm.profile.collectAsState()
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    var webView by remember { mutableStateOf<WebView?>(null) }
    var advancing by remember { mutableStateOf(false) }
    var portalLoggedIn by remember { mutableStateOf(false) }
    var diag by remember { mutableStateOf<ParseResult?>(null) }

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
                    currentUrl.removePrefix("https://").substringBefore("/").ifBlank { "students.cuchd.in" } +
                        " · password app kabhi nahi leta",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1
                )
            }
            IconButton(onClick = { showPaste = !showPaste }) {
                Icon(Icons.Outlined.ContentPaste, "Paste data instead")
            }
            IconButton(onClick = { webView?.reload() }) { Icon(Icons.Outlined.Refresh, "Reload portal") }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(url.contains("students"), { url = "https://students.cuchd.in"; webView?.loadUrl(url) },
                label = { Text("students.cuchd.in", style = MaterialTheme.typography.labelSmall) },
                modifier = Modifier.height(32.dp))
            FilterChip(url.contains("uims"), {
                url = "https://uims.cuchd.in"; portalLoggedIn = false
                vm.toast("Domain badla hai — dobara login karna pad sakta hai")
                webView?.loadUrl(url)
            },
                label = { Text("uims.cuchd.in", style = MaterialTheme.typography.labelSmall) },
                modifier = Modifier.height(32.dp))
        }
        if (portalLoggedIn) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Text("Login ho gaya ✓ Ab data wala page kholo, phir neeche Sync dabao.",
                    style = MaterialTheme.typography.bodySmall, color = Palette.Green)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Attendance", "Timetable", "Marks").forEach { label ->
                        OutlinedButton(onClick = {
                            webView?.evaluateJavascript(navClickJs(label.lowercase())) { r ->
                                if (r == null || r.contains("notfound"))
                                    vm.toast("$label ka link is page par nahi mila — portal menu se kholo")
                            }
                        }, Modifier.height(38.dp)) { Text(label, style = MaterialTheme.typography.labelMedium) }
                    }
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
                TextButton(onClick = { error = null; webView?.reload() }) { Text("Retry") }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(factory = { ctx ->
                (CuimsWebViewHolder.webView ?: WebView(ctx).also { CuimsWebViewHolder.webView = it }).apply {
                    // Detach from any previous parent before re-attaching.
                    (parent as? android.view.ViewGroup)?.removeView(this)
                    settings.javaScriptEnabled = true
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
                        override fun onPageStarted(v: WebView?, u: String?, f: android.graphics.Bitmap?) {
                            loading = true; currentUrl = u ?: ""
                        }
                        override fun onPageFinished(v: WebView?, u: String?) {
                            loading = false; currentUrl = u ?: ""
                            CookieManager.getInstance().flush()
                            // UID saved in-app -> fill ONLY the User Id field and click
                            // NEXT once, landing directly on password + captcha.
                            // Password/captcha are never touched; final login is never clicked.
                            // Login success detection: no password field + dashboard markers.
                            v?.evaluateJavascript(LOGIN_STATE_JS) { r ->
                                if (r != null && r.contains("loggedin")) {
                                    if (!portalLoggedIn) vm.toast("Login ho gaya — Attendance page kholo, phir Sync dabao")
                                    portalLoggedIn = true
                                    advancing = false
                                    if (!vm.profile.value.loggedIn)
                                        vm.saveProfile(vm.profile.value.copy(loggedIn = true))
                                }
                            }
                            val uid = vm.profile.value.uid.trim()
                            if (uid.isNotEmpty() && v != null) {
                                advancing = true
                                scope.launch {
                                    var done = false
                                    for (wait in listOf(0L, 400L, 900L, 1600L, 2500L)) {
                                        if (wait > 0) delay(wait)
                                        var status = ""
                                        val latch = kotlinx.coroutines.CompletableDeferred<String>()
                                        v.evaluateJavascript(UidAutofill.script(uid)) { r ->
                                            latch.complete(r?.trim('"') ?: "")
                                        }
                                        status = try {
                                            kotlinx.coroutines.withTimeout(2000) { latch.await() }
                                        } catch (e: Exception) { "" }
                                        if (status == "password") { advancing = false; done = true; break }
                                        if (status == "next") { done = true; break }
                                        if (status == "already") { advancing = false; done = true; break }
                                        // "filled"/"notfound": page may still be rendering, retry.
                                    }
                                    if (!done) advancing = false
                                    // If NEXT was clicked, next onPageFinished (password step)
                                    // clears the overlay via status "password"; safety timeout:
                                    if (done && advancing) { delay(6000); advancing = false }
                                }
                            } else {
                                advancing = false
                            }
                        }
                        override fun onReceivedError(v: WebView?, req: WebResourceRequest?, e: WebResourceError?) {
                            if (req?.isForMainFrame == true) {
                                loading = false
                                error = e?.description?.toString() ?: "Network error — internet check karo"
                            }
                        }
                    }
                    if (!CuimsWebViewHolder.loadedOnce) {
                        loadUrl(url)
                        CuimsWebViewHolder.loadedOnce = true
                    }
                    webView = this
                }
            }, modifier = Modifier.fillMaxSize())
            if (advancing) {
                Box(
                    Modifier.fillMaxSize().background(Color(0xE6050505)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = Palette.BrandRed)
                        Spacer(Modifier.height(16.dp))
                        Text("Password page khul raha hai…",
                            style = MaterialTheme.typography.titleMedium, color = Color.White)
                        Spacer(Modifier.height(4.dp))
                        Text("UID bhar diya hai, sirf password + captcha dalna hoga",
                            style = MaterialTheme.typography.bodySmall, color = Color(0xFFBDBDBD))
                    }
                }
            }
        }
        Text(
            "Login ke baad Attendance / Timetable / Marks page kholo, phir Sync dabao.",
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Button(onClick = {
            val wv = webView
            if (wv == null) { vm.toast("Portal abhi load ho raha hai"); return@Button }
            loading = true
            wv.evaluateJavascript(CuimsParser.EXTRACT_JS) { raw ->
                scope.launch {
                    val parsed = withContext(Dispatchers.Default) {
                        val json = try {
                            if (raw == null || raw == "null") "{}"
                            else JSONObject("{\"v\":$raw}").optString("v")
                        } catch (e: Exception) { "{}" }
                        CuimsParser.parseExtractorJson(json)
                    }
                    loading = false
                    if (parsed.isEmpty) {
                        diag = parsed
                    } else {
                        result = parsed
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    }
                }
            }
        }, Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 12.dp).height(54.dp), shape = RoundedCornerShape(14.dp)) {
            Icon(Icons.Outlined.Sync, null); Spacer(Modifier.width(8.dp))
            Text("Sync my data from this page", style = MaterialTheme.typography.labelLarge)
        }
        if (showPaste) {
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(pasteText, { pasteText = it }, label = { Text("CUIMS page ka text paste karo") },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(120.dp))
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = {
                scope.launch {
                    val parsed = withContext(Dispatchers.Default) { CuimsParser.parse(pasteText) }
                    if (parsed.attendance.isEmpty() && parsed.slots.isEmpty() && parsed.marks.isEmpty())
                        vm.toast("Paste me data nahi mila — attendance table copy karke dekho")
                    else result = parsed
                }
            }, Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { Text("Parse & review") }
        }
    }

    DisposableEffect(Unit) {
        onDispose { CookieManager.getInstance().flush() }
    }
    diag?.let { d ->
        AlertDialog(onDismissRequest = { diag = null }, title = { Text("Is page par data nahi mila") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Sync tabhi hoga jab portal me data wala page khula ho. Pehle login karo, phir Attendance / Timetable / Marks page kholo, phir Sync dabao.",
                        style = MaterialTheme.typography.bodyMedium)
                    Text("Abhi khula page: ${d.pageTitle.ifBlank { "(title nahi mila)" }}",
                        style = MaterialTheme.typography.bodySmall)
                    Text("URL: ${d.pageUrl.ifBlank { currentUrl }}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Tables mile: ${d.tablesFound} · Rows/blocks parse hue: ${d.rowsFound} · Subjects mile: 0",
                        style = MaterialTheme.typography.bodySmall)
                    if (d.headings.isNotEmpty())
                        Text("Page headings: ${d.headings.joinToString(" · ")}", style = MaterialTheme.typography.bodySmall)
                    if (!portalLoggedIn)
                        Text("Lagta hai login abhi pura nahi hua — pehle UID, password aur captcha bhar kar login karo.",
                            style = MaterialTheme.typography.bodySmall, color = Palette.Orange)
                }
            },
            confirmButton = { Button(onClick = { diag = null }) { Text("Samajh gaya") } })
    }
    result?.let { r ->
        AlertDialog(onDismissRequest = { result = null }, title = { Text("Review sync data") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${r.attendance.size} subjects · ${r.slots.size} classes · ${r.marks.size} marks mile. (Tables: ${r.tablesFound}, rows: ${r.rowsFound})",
                        style = MaterialTheme.typography.bodyMedium)
                    r.warnings.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = Palette.Orange) }
                    r.attendance.take(20).forEach { a ->
                        Row {
                            Text(a.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            Text("${a.attended}/${a.total}", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    if (r.slots.isNotEmpty()) Text("Timetable: ${r.slots.size} slots import honge", style = MaterialTheme.typography.bodySmall)
                    if (r.marks.isNotEmpty()) Text("Marks: ${r.marks.size} entries import hongi", style = MaterialTheme.typography.bodySmall)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(replace, { replace = it })
                        Text("Replace totals (off = merge, totals kabhi kam nahi honge)", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    vm.importParsed(r, replace, "cuims-webview") { result = null; go("home") }
                }) { Text("Confirm import") }
            },
            dismissButton = { TextButton(onClick = { result = null }) { Text("Cancel") } })
    }
}
