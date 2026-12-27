package com.focusbyrj.app.data.bills

import java.time.LocalDate

// Hints only. See docs/card-statement-dates.md for the issuer examples and limits.
internal data class PaymentWindow(val days: Int?, val note: String)

internal fun paymentWindow(bank: String) = when (CardArts.bankKey(bank)) {
    "sbi card" -> PaymentWindow(20, "SBI Card illustrates a 20-day gap.")
    "axis bank" -> PaymentWindow(20, "Axis lists 20 days after billing, subject to payment of dues.")
    "icici bank" -> PaymentWindow(18, "ICICI illustrates 15 May to 2 June, an 18-day gap.")
    "idfc first" -> PaymentWindow(15, "IDFC FIRST allows 15–20 days based on repayment history. This uses the earlier date.")
    "amex" -> PaymentWindow(null, "Amex payment dates vary by card and previous payment. Check your card’s statement.")
    else -> PaymentWindow(null, "Use the gap between the statement and due dates on a previous bill or ask the issuer.")
}

// Add months to the original statement date before adding days. A fixed due day drifts in February.
internal fun statementDue(statement: LocalDate, days: Int, months: Long = 0): LocalDate =
    statement.plusMonths(months).plusDays(days.toLong())
