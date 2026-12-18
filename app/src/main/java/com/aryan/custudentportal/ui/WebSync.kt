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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * CUIMS sync: official portal inside WebView. The user enters UID/password/captcha
 * ON THE OFFICIAL PAGE. This app never reads input fields; extraction is read-only
 * visible-table parsing, only when the user taps Sync.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun CuimsSyncScreen(vm: AppViewModel, back: () -> Unit, go: (String) -> Unit) {
    var url by remember { mutableStateOf("https://uims.cuchd.in") }
    var currentUrl by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<ParseResult?>(null) }
    var pasteText by remember { mutableStateOf("") }
    var showPaste by remember { mutableStateOf(false) }
    var replace by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    var webView by remember { mutableStateOf<WebView?>(null) }

    Column(Modifier.fillMaxSize().padding(20.dp)) {
        TopBar("CUIMS Sync", back) {
            IconButton(onClick = { webView?.reload() }) { Icon(Icons.Outlined.Refresh, "Reload portal") }
        }
        PortalCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Lock, null, tint = Palette.Green)
                Spacer(Modifier.width(10.dp))
                Text("Login official CUIMS page par hoga. Password ye app kabhi nahi leta. Login ke baad Attendance / Timetable / Marks page kholo, phir neeche Sync dabao.",
                    style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilterChip(url.contains("uims"), { url = "https://uims.cuchd.in"; webView?.loadUrl(url) },
                    label = { Text("uims.cuchd.in") })
                FilterChip(url.contains("students"), { url = "https://students.cuchd.in"; webView?.loadUrl(url) },
                    label = { Text("students.cuchd.in") })
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { showPaste = !showPaste }) { Text("Paste data") }
            }
            if (currentUrl.isNotBlank()) Text(currentUrl, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        Spacer(Modifier.height(12.dp))
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let {
            PortalCard(Modifier.fillMaxWidth()) {
                Text("Portal load nahi hua", style = MaterialTheme.typography.titleMedium, color = Palette.Red)
                Text(it, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                Button(onClick = { error = null; webView?.reload() }) { Text("Retry") }
            }
            Spacer(Modifier.height(12.dp))
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.loadWithOverviewMode = true
                    settings.useWideViewPort = true
                    settings.setSupportZoom(true)
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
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
                        }
                        override fun onReceivedError(v: WebView?, req: WebResourceRequest?, e: WebResourceError?) {
                            if (req?.isForMainFrame == true) {
                                loading = false
                                error = e?.description?.toString() ?: "Network error — internet check karo"
                            }
                        }
                    }
                    loadUrl(url)
                    webView = this
                }
            }, modifier = Modifier.fillMaxSize())
        }
        Spacer(Modifier.height(12.dp))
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
                    if (parsed.attendance.isEmpty() && parsed.slots.isEmpty() && parsed.marks.isEmpty()) {
                        vm.toast("Is page par data nahi mila — pehle login karke Attendance/Timetable/Marks page kholo")
                    } else {
                        result = parsed
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    }
                }
            }
        }, Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(14.dp)) {
            Icon(Icons.Outlined.Sync, null); Spacer(Modifier.width(8.dp))
            Text("Sync my data from this page", style = MaterialTheme.typography.labelLarge)
        }
        if (showPaste) {
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(pasteText, { pasteText = it }, label = { Text("CUIMS page ka text paste karo") },
                modifier = Modifier.fillMaxWidth().height(120.dp))
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = {
                scope.launch {
                    val parsed = withContext(Dispatchers.Default) { CuimsParser.parse(pasteText) }
                    if (parsed.attendance.isEmpty() && parsed.slots.isEmpty() && parsed.marks.isEmpty())
                        vm.toast("Paste me data nahi mila — attendance table copy karke dekho")
                    else result = parsed
                }
            }, Modifier.fillMaxWidth()) { Text("Parse & review") }
        }
    }

    result?.let { r ->
        AlertDialog(onDismissRequest = { result = null }, title = { Text("Review sync data") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${r.attendance.size} subjects · ${r.slots.size} classes · ${r.marks.size} marks mile.",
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
