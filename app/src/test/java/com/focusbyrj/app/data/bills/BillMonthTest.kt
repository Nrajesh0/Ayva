package com.focusbyrj.app.data.bills

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class BillMonthTest {
    private val today = LocalDate.of(2026, 12, 17)
    private val month = YearMonth.from(today)

    @Test fun indianGroupingAndPaiseAreConsistent() {
        assertEquals("₹0.00", billMoney(0, "INR"))
        assertEquals("₹0.05", billMoney(5, "INR"))
        assertEquals("₹1,25,000.50", billMoney(12500050, "INR"))
        assertEquals("₹12,34,56,789.00", billMoney(12345678900, "INR"))
    }

    @Test fun paymentsStayOnTheDueDateAndOlderDebtStaysOutsideTheMonthTotal() {
        val due = today.plusDays(1)
        val rent = Bill(kind = BillKind.BILL, title = "Rent", start = due, amount = 100_00)
        val water = Bill(kind = BillKind.BILL, title = "Water", start = due)
        val loan = Bill(kind = BillKind.BILL, title = "Loan", start = due.minusMonths(1), amount = 200_00)
        val paid = Bill(kind = BillKind.BILL, title = "Power", start = due, amount = 50_00,
            completions = listOf(BillCompletion(0, due, today, 50_00)))
        val other = Bill(kind = BillKind.BILL, title = "Hosting", start = due, amount = 5_00, currency = "USD")
        val page = BillMonth.build(listOf(rent, water, loan, paid, other, loan.copy(paused = true)), month, today)
        assertEquals(3, page.dueByDate.getValue(due).size)
        assertEquals(paid, page.paidByDate.getValue(due).single().bill)
        assertEquals(loan, page.carried.single().bill)
        assertEquals(1, page.missing)
        assertEquals(mapOf("INR" to 100_00L, "USD" to 5_00L), page.totals)
    }

    @Test fun pagingAcrossYearsKeepsLeapDatesAndEntireWeeks() {
        val rent = Bill(kind = BillKind.BILL, title = "Rent", start = LocalDate.of(2026, 12, 31), repeat = BillRepeat.MONTHLY)
        val february = BillMonth.build(listOf(rent), YearMonth.of(2028, 2), today)
        assertEquals(LocalDate.of(2028, 2, 29), february.open.single().due)
        assertEquals(1, february.cells.first().dayOfWeek.value)
        assertEquals(7, february.cells.last().dayOfWeek.value)
        assertEquals(42, BillMonth.build(emptyList(), YearMonth.of(2026, 8), today).cells.size)
    }
}
