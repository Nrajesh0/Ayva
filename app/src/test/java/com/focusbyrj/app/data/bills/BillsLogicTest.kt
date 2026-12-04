package com.focusbyrj.app.data.bills

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class BillsLogicTest {
    @Test fun monthlyAndLeapYearOccurrencesKeepTheirOriginalAnchor() {
        val month = Bill(kind = BillKind.CARD, title = "Card", start = date("2027-01-31"), repeat = BillRepeat.MONTHLY)
        assertEquals(date("2027-02-28"), month.occurrence(1)?.due)
        assertEquals(date("2027-03-31"), month.occurrence(2)?.due)

        val yearly = Bill(kind = BillKind.SUBSCRIPTION, title = "Renewal", start = date("2028-02-29"),
            repeat = BillRepeat.YEARLY, amount = 5_000)
        assertEquals(date("2029-02-28"), yearly.occurrence(1)?.due)
        assertEquals(date("2032-02-29"), yearly.occurrence(4)?.due)
    }

    @Test fun olderUnpaidBillsStayVisibleWhileUpcomingUsesOnePerSchedule() {
        val card = Bill(kind = BillKind.CARD, title = "Card", start = date("2026-10-12"), repeat = BillRepeat.MONTHLY)
        val sub = Bill(kind = BillKind.SUBSCRIPTION, title = "Subscription", start = date("2026-11-18"),
            repeat = BillRepeat.MONTHLY, amount = 11_900)
        val later = Bill(kind = BillKind.BILL, title = "Rent", start = date("2027-01-01"))
        val today = date("2026-12-04")
        val month = BillsAgenda.open(listOf(card, sub, later), today, thisMonth = true)
        assertEquals(listOf("2026-10-12", "2026-11-12", "2026-12-12", "2026-12-18"), month.map { it.due.toString() })
        val all = BillsAgenda.open(listOf(card, sub, later), today, thisMonth = false)
        assertEquals(date("2027-01-01"), all.last().due)
        assertEquals(1, all.count { it.bill.id == sub.id })
        assertTrue(BillsAgenda.open(listOf(card.copy(paused = true), sub.copy(archived = true)), today, true).isEmpty())
    }

    @Test fun installmentTotalDecreasesAndThePlanEndsAfterTheFinalDifferingPayment() {
        val plan = Bill(kind = BillKind.EMI, title = "Laptop", start = date("2026-12-04"), amount = 8_000_00,
            installments = 4, previouslyPaid = 1, startNumber = 1, repeat = BillRepeat.MONTHLY,
            repaymentTotal = 30_000_00, finalDue = date("2027-02-06"))
        plan.validate()
        assertEquals(22_000_00L, plan.remaining)
        assertEquals(date("2027-02-06"), plan.occurrence(3)?.due)
        assertEquals(6_000_00L, plan.occurrence(3)?.amount)
        assertNull(plan.occurrence(4))
        val complete = plan.copy(completions = (1..3).map { number ->
            val due = requireNotNull(plan.occurrence(number))
            BillCompletion(number, due.due, due.due, due.amount)
        })
        assertEquals(0L, complete.remaining)
        assertEquals(4, complete.paidCount)
        assertNull(complete.next())
    }

    @Test fun metadataOnlyCardsCannotAccidentallySaveAnAmountOrAccountNumber() {
        val card = Bill(kind = BillKind.CARD, title = "Debit", cardType = SavedCardType.DEBIT, lastFour = "0906")
        card.validate()
        assertNull(card.next())
        assertThrows(IllegalArgumentException::class.java) { card.copy(amount = 100).validate() }
        assertThrows(IllegalArgumentException::class.java) { card.copy(lastFour = "09061234567890").validate() }
        assertThrows(IllegalArgumentException::class.java) { card.copy(start = date("2026-12-05")).validate() }
    }

    private fun date(value: String) = LocalDate.parse(value)
}
