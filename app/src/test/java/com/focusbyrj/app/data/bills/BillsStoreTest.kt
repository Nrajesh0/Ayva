package com.focusbyrj.app.data.bills

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.time.LocalDate
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BillsStoreTest {
    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private val due = LocalDate.of(2026, 12, 8)

    @Test fun staleActionsCannotSettleAnEditedCycleAndCompletionIsIdempotent() {
        val bill = Bill(kind = BillKind.BILL, title = "Electricity", start = due, repeat = BillRepeat.MONTHLY)
        BillsStore.save(context, bill, null)
        val revised = bill.copy(start = due.plusDays(1))
        BillsStore.save(context, revised, bill)
        assertNull(BillsStore.complete(context, bill.id, 0, due, due))
        assertNull(BillsStore.findOpen(context, bill.id, 0, due))
        val receipt = BillsStore.complete(context, bill.id, 0, due.plusDays(1), due)!!
        assertNull(BillsStore.complete(context, bill.id, 0, due.plusDays(1), due))
        assertEquals(1, BillsStore.snapshot(context).single().completions.size)
        BillsStore.undo(context, bill.id, receipt)
        assertEquals(due.plusDays(1), BillsStore.snapshot(context).single().next()?.due)
    }

    @Test fun authenticatedStoragePortableSnapshotAndLegacyRestorePreserveBills() {
        val card = Bill(kind = BillKind.CARD, title = "Unique private nickname", lastFour = "0123")
        val service = Bill(kind = BillKind.SUBSCRIPTION, title = "Spotify", start = due,
            repeat = BillRepeat.MONTHLY, amount = 11_900, linkedCard = card.id, service = "spotify")
        BillsStore.save(context, card, null)
        BillsStore.save(context, service, null)
        val exported = BillsStore.export(context)
        val journalValue = BillsStore.recovery(context)
        assertFalse(File(context.filesDir, "ayva_bills.enc").readBytes().decodeToString().contains(card.title))
        assertEquals(listOf(card, service), BillsStore.decode(exported))
        assertEquals(0, BillsStore.restore(context, exported, replace = false))
        assertEquals(0, BillsStore.restore(context, null, replace = true))
        assertEquals(2, BillsStore.snapshot(context).size)
        assertThrows(IllegalArgumentException::class.java) {
            BillsStore.restore(context, JSONObject(exported.toString()).put("version", 2), replace = true)
        }
        BillsStore.recover(context, null)
        assertTrue(BillsStore.snapshot(context).isEmpty())
        BillsStore.recover(context, journalValue)
        assertEquals(listOf(card, service), BillsStore.snapshot(context))
    }
}
