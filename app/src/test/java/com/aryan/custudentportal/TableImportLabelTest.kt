package com.aryan.custudentportal

import com.aryan.custudentportal.data.SyncLog
import com.aryan.custudentportal.ui.relativeTime
import com.aryan.custudentportal.ui.tableImportLabel
import org.junit.Assert.*
import org.junit.Test

class TableImportLabelTest {
    private val now = 6_000_000L
    private fun log(source: String, at: Long = now) = SyncLog(at = at, source = source, detail = "fixture", count = 1)
    @Test fun distinguishesAppWideBackupPasteAndOfficialImportsWithoutClaimingScreenFreshness() {
        assertEquals("no app-wide table import yet",tableImportLabel(null,now))
        assertEquals("app-wide local backup import · just now",tableImportLabel(log("import"),now))
        assertEquals("app-wide pasted data import · 2m ago",tableImportLabel(log("paste",now - 120_000),now))
        for (official in listOf("cuims-autosync","cuims-webview"))
            assertEquals("app-wide CUIMS table import · just now",tableImportLabel(log(official),now))
        assertEquals("app-wide table import · just now",tableImportLabel(log("unclassified"),now))
    }
    @Test fun futureOrInvalidClockNeverLooksFreshEvenAfterAClockCorrection() {
        assertEquals("time unavailable",relativeTime(now+1,now))
        assertEquals("time unavailable",relativeTime(0,now))
        assertEquals("app-wide CUIMS table import · time unavailable",
            tableImportLabel(log("cuims-autosync",Long.MAX_VALUE),now))
    }
}
