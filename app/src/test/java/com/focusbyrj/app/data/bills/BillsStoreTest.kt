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

    @Test fun statementWindowSurvivesSavingAndReloading() {
        val card = Bill(kind = BillKind.CARD, title = "Card", start = due, repeat = BillRepeat.MONTHLY, statementDays = 18)
        BillsStore.save(context, card, null)
        assertEquals(card, BillsStore.snapshot(context).single())
    }

    @Test fun billAmountSurvivesPaymentAndUndo() {
        val rent = Bill(kind = BillKind.BILL, title = "Rent", start = due, amount = 150_000)
        BillsStore.save(context, rent, null)
        val receipt = BillsStore.complete(context, rent.next()!!, due)!!
        assertEquals(150_000L, BillsStore.snapshot(context).single().completions.single().amount)
        BillsStore.undo(context, rent.id, receipt)
        assertEquals(150_000L, BillsStore.snapshot(context).single().next()?.amount)
    }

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
            BillsStore.restore(context, JSONObject(exported.toString()).put("version", 3), replace = true)
        }
        BillsStore.recover(context, null)
        assertTrue(BillsStore.snapshot(context).isEmpty())
        BillsStore.recover(context, journalValue)
        assertEquals(listOf(card, service), BillsStore.snapshot(context))
    }

    @Test fun cycleChangesTrialTermsAndClosureSurviveBackupAndRejectStaleActions() {
        val card = Bill(kind = BillKind.CARD, title = "Card", start = due, repeat = BillRepeat.MONTHLY, cardProduct = "millennia")
        BillsStore.save(context, card, null)
        val revised = card.adjust(card.next()!!, due.plusDays(1), null)
        BillsStore.save(context, revised, card)
        assertNull(BillsStore.findOpen(context, card.id, 0, due))
        assertEquals(due.plusDays(1), BillsStore.findOpen(context, card.id, 0, due.plusDays(1))?.due)

        val trial = Bill(kind = BillKind.SUBSCRIPTION, title = "Trial", start = due, repeat = BillRepeat.MONTHLY,
            amount = 12_900, trialNumber = 0, autoPay = true).changeRenewalPrice(1, 16_900)
        BillsStore.save(context, trial, null)
        val receipt = BillsStore.complete(context, trial.id, 0, due, due)!!
        val beforeEnd = BillsStore.snapshot(context).first { it.id == trial.id }
        BillsStore.save(context, beforeEnd.copy(endedOn = due), beforeEnd)

        val exported = BillsStore.export(context)
        BillsStore.recover(context, null)
        BillsStore.restore(context, exported, replace = true)
        val restored = BillsStore.snapshot(context).first { it.id == trial.id }
        assertEquals(trial.renewalPrices, restored.renewalPrices)
        assertEquals(listOf(receipt), restored.completions)
        assertNull(restored.next())
        assertNull(BillsStore.findOpen(context, trial.id, 1, due.plusMonths(1)))
        assertEquals(revised, BillsStore.snapshot(context).first { it.id == card.id })

        val old = JSONObject(exported.toString()).put("version", 1)
        val firstItem = old.getJSONArray("items").getJSONObject(0)
        for (key in listOf("cardProduct", "trialNumber", "autoPay", "endedOn", "closingAmount", "adjustments", "renewalPrices")) {
            firstItem.remove(key)
        }
        assertTrue(BillsStore.decode(old).first().adjustments.isEmpty())
    }

    @Test fun newDateAfterOneTimePaymentPreservesReceiptAndStartsANewCycle() {
        val paid = BillCompletion(0, due, due, null)
        val original = Bill(kind = BillKind.BILL, title = "Utilities", start = due, completions = listOf(paid))
        BillsStore.save(context, original, null)
        val newDate = due.plusMonths(1)
        val updated = original.copy(start = newDate, startNumber = original.nextScheduleNumber(null, 0))
        BillsStore.save(context, updated, original)
        assertEquals(listOf(paid), BillsStore.snapshot(context).single().completions)
        assertNull(BillsStore.findOpen(context, updated.id, 0, due))
        assertEquals(BillCycle(1, newDate), BillsStore.findOpen(context, updated.id, 1, newDate)?.cycle)
    }

    @Test fun stalePricesAndEarlyAutopayConfirmationsDoNotChangeHistory() {
        val original = Bill(kind = BillKind.SUBSCRIPTION, title = "Plan", start = due,
            repeat = BillRepeat.MONTHLY, amount = 11_900, autoPay = true)
        BillsStore.save(context, original, null)
        assertNull(BillsStore.complete(context, original.next()!!, due.minusDays(1)))
        val updated = original.changeRenewalPrice(0, 20_000)
        BillsStore.save(context, updated, original)
        assertNull(BillsStore.complete(context, original.next()!!, due))
        assertTrue(BillsStore.snapshot(context).single().completions.isEmpty())
        assertEquals(20_000L, BillsStore.complete(context, updated.next()!!, due)?.amount)
    }
}
