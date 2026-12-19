package com.aryan.custudentportal.ui

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/** Display metadata from this installed package, not evidence of a particular APK's checksum. */
internal fun installedAppVersionLabel(context: Context): String {
    val manager = context.packageManager
    val name = context.packageName
    val installed = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            manager.getPackageInfo(name, PackageManager.PackageInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            manager.getPackageInfo(name, 0)
        }
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }
    return formatAppVersion(installed?.versionName, installed?.longVersionCode)
}

internal fun formatAppVersion(versionName: String?, versionCode: Long?): String {
    val name = versionName?.trim()?.takeIf { it.isNotEmpty() }
    val build = versionCode?.takeIf { it > 0L }
    val label = name?.let { "Version $it" } ?: "Version unavailable"
    return if (build == null) label else "$label (build $build)"
}
