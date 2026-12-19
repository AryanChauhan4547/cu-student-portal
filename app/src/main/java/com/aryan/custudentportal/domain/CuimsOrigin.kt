package com.aryan.custudentportal.domain

import java.net.URI
import java.util.Locale

internal object CuimsOrigin {
    const val STUDENTS = "students.cuchd.in"
    const val LEGACY = "uims.cuchd.in"

    fun host(url: String?): String? {
        if (url == null) return null
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (host != STUDENTS && host != LEGACY) return null
        val authority = uri.rawAuthority?.lowercase(Locale.ROOT)
        return host.takeIf { authority == host || authority == "$host:443" }
    }
}
