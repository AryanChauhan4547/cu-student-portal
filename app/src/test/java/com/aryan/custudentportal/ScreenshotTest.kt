package com.aryan.custudentportal

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import com.aryan.custudentportal.ui.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Compose preview renders (Robolectric, no emulator/KVM in CI sandbox).
 * These render the real screen composables with generic demo data.
 * Output: docs/screenshots PNG files relative to the project root.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class ScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun vm(): AppViewModel =
        AppViewModel(ApplicationProvider.getApplicationContext<Application>())

    private fun shot(name: String, content: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CuTheme(dark = true) {
                androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onBackground) { content() }
            }
        }
        compose.mainClock.advanceTimeBy(2500)
        Thread.sleep(600)
        compose.mainClock.advanceTimeBy(1000)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        compose.mainClock.autoAdvance = true
        val view = compose.activity.window.decorView
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        val bmp = Bitmap.createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        view.draw(android.graphics.Canvas(bmp))
        val dir = File("../docs/screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("SHOT $name ${bmp.width}x${bmp.height}")
    }

    @Test fun login() { val v = vm(); shot("login") { LoginScreen(v, {}, {}) } }

    @Test fun home() {
        val v = vm(); v.startDemo(); Thread.sleep(1500)
        shot("home") { HomeScreen(v) {} }
    }

    @Test fun timetable() {
        val v = vm(); v.startDemo(); Thread.sleep(1500)
        shot("timetable") { TimetableScreen(v) {} }
    }

    @Test fun marks() {
        val v = vm(); v.startDemo(); Thread.sleep(1500)
        shot("marks") { MarksScreen(v) {} }
    }

    @Test fun result() {
        val v = vm(); v.startDemo(); Thread.sleep(1500)
        shot("result") { ResultScreen(v) {} }
    }
}
