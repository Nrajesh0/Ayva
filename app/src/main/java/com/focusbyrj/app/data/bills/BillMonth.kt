package com.focusbyrj.app.data.bills

import java.time.LocalDate
import java.time.YearMonth

internal data class CalendarPayment(val bill: Bill, val receipt: BillCompletion)

internal data class BillMonth(
    val month: YearMonth,
    val open: List<BillOccurrence>,
    val paid: List<CalendarPayment>,
    val carried: List<BillOccurrence>,
) {
    val totals = open.knownTotals()
    val missing = open.count { it.amount == null }
    val dueByDate = open.groupBy { it.due }
    val paidByDate = paid.groupBy { it.receipt.due }
    val cells: List<LocalDate> = run {
        val first = month.atDay(1)
        val offset = first.dayOfWeek.value - 1
        val weeks = (offset + month.lengthOfMonth() + 6) / 7
        List(weeks * 7) { first.plusDays((it - offset).toLong()) }
    }

    companion object {
        fun build(records: List<Bill>, month: YearMonth, today: LocalDate): BillMonth {
            val first = month.atDay(1)
            val current = YearMonth.from(today) == month
            // Keep overdue cycles accessible without inflating this month's total.
            val entries = if (current) BillsAgenda.open(records, today, true) else records
                .filterNot { it.paused || it.archived || it.ended }
                .flatMap { it.openThrough(month.atEndOfMonth(), first).toList() }
                .sortedWith(compareBy<BillOccurrence> { it.due }.thenBy { it.bill.title })
            val (carried, open) = entries.partition { it.due < first }
            val paid = records.flatMap { bill ->
                bill.completions.filter { YearMonth.from(it.due) == month }.map { CalendarPayment(bill, it) }
            }
            return BillMonth(month, open, paid, carried)
        }
    }
}
