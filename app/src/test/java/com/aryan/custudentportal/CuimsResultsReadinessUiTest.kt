package com.aryan.custudentportal

import android.app.Application
import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.ValueCallback
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.aryan.custudentportal.data.PortalDb
import com.aryan.custudentportal.data.Prefs
import com.aryan.custudentportal.data.SemesterResult
import com.aryan.custudentportal.ui.AppViewModel
import com.aryan.custudentportal.ui.CuTheme
import com.aryan.custudentportal.ui.CuimsSyncScreen
import com.aryan.custudentportal.ui.CuimsWebViewHolder
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** No network: all WebView navigation and JavaScript are intercepted by a synthetic fake. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h873dp", application = Application::class)
class CuimsResultsReadinessUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var fake: NoNetworkWebView
    private lateinit var initialResult: SemesterResult
    private val backCount = AtomicInteger(0)
    private val url = "https://students.cuchd.in/synthetic-result"

    private class NoNetworkWebView(context: Context, private val fixtureUrl: String) : WebView(context) {
        private val callbacks = mutableListOf<ValueCallback<String>>()
        val loads = mutableListOf<String>()
        var reloadCount = 0
        var evaluateCount = 0
        override fun getUrl(): String = fixtureUrl
        override fun loadUrl(url: String) { loads.add(url) }
        override fun loadUrl(url: String, additionalHttpHeaders: MutableMap<String, String>) { loads.add(url) }
        override fun reload() { reloadCount++ }
        override fun stopLoading() { }
        override fun evaluateJavascript(script: String, resultCallback: ValueCallback<String>?) {
            evaluateCount++
            if (resultCallback != null) callbacks.add(resultCallback)
        }
        fun answerPendingWithHumanChallenge() {
            val payload = JSONObject().put("url", fixtureUrl).put("pw", false)
                .put("captcha", true).put("uid", false).put("text", "Complete the official step")
            // JavaScriptInterface result: an encoded JSON string, not field contents.
            val raw = JSONObject.quote(payload.toString())
            val pending = callbacks.toList()
            callbacks.clear()
            pending.forEach { it.onReceiveValue(raw) }
        }
    }

    @Before fun setUp() {
        runBlocking {
            PortalDb.get(app).dao().clearResults()
            PortalDb.get(app).dao().upsertResult(SemesterResult(
                semester = 2, subjectName = "Cached result", code = "CACHE-01", grade = "A", gradePoint = 9.0
            ))
            initialResult = PortalDb.get(app).dao().resultsOnce().single()
            Prefs(app).saveOfficialCgpa(8.35)
        }
        compose.runOnUiThread {
            fake = NoNetworkWebView(compose.activity, url)
            fake.settings.blockNetworkLoads = true
            CuimsWebViewHolder.webView = fake
            CuimsWebViewHolder.loadedOnce = true
            CuimsWebViewHolder.navigation.start(url)
            check(CuimsWebViewHolder.navigation.commitVisible(url, url))
        }
    }

    @After fun tearDown() {
        compose.mainClock.autoAdvance = true
        compose.runOnUiThread {
            (fake.parent as? ViewGroup)?.removeView(fake)
            CuimsWebViewHolder.webView = null
            CuimsWebViewHolder.loadedOnce = false
        }
        runBlocking {
            PortalDb.get(app).dao().clearResults()
            Prefs(app).clearOfficialCgpa()
        }
    }

    private fun showScreen() {
        val vm = AppViewModel(app)
        compose.setContent { CuTheme(dark = true) {
            CuimsSyncScreen(vm, back = { backCount.incrementAndGet() }, autoStart = true,
                resultsOnly = true, go = {})
        } }
        compose.waitUntil(timeoutMillis = 10_000) {
            shadowOf(Looper.getMainLooper()).idle()
            fake.parent != null
        }
        compose.onNodeWithText("Checking CUIMS for your results…").assertIsDisplayed()
        compose.mainClock.autoAdvance = false
    }

    private fun assertCacheUntouched() = runBlocking {
        val rows = PortalDb.get(app).dao().resultsOnce()
        assertEquals(listOf(initialResult), rows)
        assertEquals(8.35, Prefs(app).officialCgpa.first()!!, 0.0)
    }

    @Test fun timeoutKeepsCachedResultsAndExplicitRetryGetsANewDeadline() {
        showScreen()
        // A real main-frame load has started but never commits or finishes.
        // The fake does not call WebView's load implementation or access a network.
        compose.runOnUiThread { fake.webViewClient.onPageStarted(fake, url, null) }
        compose.mainClock.advanceTimeBy(32)
        compose.mainClock.advanceTimeBy(14_000)
        compose.onNodeWithText("Checking CUIMS for your results…").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(1_100)
        compose.onNodeWithText("CUIMS didn’t confirm a session.").assertIsDisplayed()
        compose.onNodeWithText("Any previously saved results and CGPA were kept.").assertIsDisplayed()
        compose.runOnUiThread {
            assertEquals("No passive reload before explicit retry", 0, fake.reloadCount)
            assertTrue("No passive new navigation", fake.loads.isEmpty())
        }
        compose.onNodeWithText("Retry result sync").assertIsEnabled().performClick()
        compose.runOnUiThread { assertEquals(1, fake.reloadCount) }
        compose.mainClock.advanceTimeBy(14_000)
        compose.onNodeWithText("Checking CUIMS for your results…").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(1_100)
        compose.onNodeWithText("CUIMS didn’t confirm a session.").assertIsDisplayed()
        compose.onNodeWithText("Back to saved results").performClick()
        assertEquals(1, backCount.get())
        assertCacheUntouched()
        assertTrue(fake.settings.blockNetworkLoads)
    }

    @Test fun humanChallengeObservedNearDeadlineIsNotReplacedByTimeout() {
        showScreen()
        compose.mainClock.advanceTimeBy(14_000)
        compose.runOnUiThread {
            assertTrue("No synthetic signal probe was made", fake.evaluateCount > 0)
            fake.answerPendingWithHumanChallenge()
        }
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithText("Complete the step shown by CUIMS. Your saved data stays available.").assertIsDisplayed()
        compose.runOnUiThread {
            assertEquals(1f, fake.alpha)
            assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO, fake.importantForAccessibility)
        }
        compose.mainClock.advanceTimeBy(2_000)
        compose.onNodeWithText("Complete the step shown by CUIMS. Your saved data stays available.").assertIsDisplayed()
        compose.onNodeWithText("CUIMS didn’t confirm a session.").assertDoesNotExist()
        assertCacheUntouched()
        assertTrue(fake.settings.blockNetworkLoads)
    }
}
