package com.aryan.custudentportal

import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import androidx.test.core.app.ApplicationProvider
import com.aryan.custudentportal.ui.formatAppVersion
import com.aryan.custudentportal.ui.installedAppVersionLabel
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class InstalledAppVersionTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    private fun installForTest(packageId: String, version: String?, code: Long) {
        shadowOf(app.packageManager).installPackage(PackageInfo().apply {
            packageName = packageId
            applicationInfo = ApplicationInfo().apply { packageName = packageId }
            versionName = version
            longVersionCode = code
        })
    }

    @Test fun displaysOnlyItsOwnInstalledVersionAndFullWidthBuildCode() {
        installForTest(app.packageName, "1.6", 4_294_967_303L)
        installForTest("com.example.unrelated.fixture", "99.0", 99L)
        assertEquals("Version 1.6 (build 4294967303)", installedAppVersionLabel(app))
    }

    @Test fun absentInstalledVersionAndBuildAreExplicitlyUnavailable() {
        installForTest(app.packageName, null, 0L)
        assertEquals("Version unavailable", installedAppVersionLabel(app))
    }

    @Test fun partialMetadataKeepsOnlyKnownValues() {
        assertEquals("Version 1.6", formatAppVersion(" 1.6 ", 0L))
        assertEquals("Version unavailable (build 7)", formatAppVersion("  ", 7L))
        assertEquals("Version unavailable", formatAppVersion(null, null))
    }
}
