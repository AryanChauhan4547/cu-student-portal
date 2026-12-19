package com.aryan.custudentportal

import com.aryan.custudentportal.data.PortalSyncReceipt
import com.aryan.custudentportal.data.SavedImportRows
import com.aryan.custudentportal.ui.finishVisibleImport
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class PortalImportDeliveryTest {
    @Test fun screenThatLeftDuringAnAcknowledgedWriteDoesNotNavigateOrShowStaleReceipt() = runBlocking {
        val writing = CompletableDeferred<Unit>()
        val allowCompletion = CompletableDeferred<Unit>()
        var persisted = false
        var delivered = false
        val screen = launch {
            finishVisibleImport({
                withContext(NonCancellable) {
                    writing.complete(Unit)
                    allowCompletion.await()
                    persisted = true
                }
                PortalSyncReceipt(SavedImportRows(results = 1))
            }) { delivered = true }
        }
        writing.await()
        screen.cancel()
        allowCompletion.complete(Unit)
        screen.join()
        assertTrue(persisted)
        assertFalse(delivered)
    }

    @Test fun presentScreenGetsOneCommittedReceiptButNoNavigationOnUnconfirmedSave() = runBlocking {
        val observations = mutableListOf<PortalSyncReceipt>()
        val receipt = PortalSyncReceipt(SavedImportRows(timetable = 1))
        finishVisibleImport({ null }) { observations += it }
        finishVisibleImport({ receipt }) { observations += it }
        assertEquals(listOf(receipt), observations)
    }
}
