package com.focusbyrj.app.data.bills

import java.time.LocalDate

// Hints only. See docs/card-statement-dates.md for the issuer examples and limits.
internal data class PaymentWindow(val days: Int?, val note: String)

internal fun paymentWindow(bank: String, product: String? = null) = when (CardArts.bankKey(bank)) {
    "yes bank" -> if (product == "yes_kiwi") {
        PaymentWindow(15, "Kiwi gives a typical range of 15–21 days. This early estimate uses 15 days. Confirm your exact date in Kiwi → Card management.")
    } else PaymentWindow(null, "Check the payment date on your YES Bank statement.")
    "indusind" -> PaymentWindow(20, "IndusInd illustrates 18 November to 8 December, a 20-day gap. Check your own statement.")
    "onecard" -> PaymentWindow(17, "OneCard’s IDFC FIRST example uses 1 February to 18 February. Check the gap for your issuing bank.")
    "au bank" -> PaymentWindow(20, "AU illustrates 15 May to 4 June, a 20-day gap. Check your own statement.")
    "hsbc" -> when (product) {
        "hsbc_live", "hsbc_travelone" -> PaymentWindow(16, "HSBC illustrates 5 June to 21 June for Live+ and TravelOne. Check your statement.")
        "hsbc_platinum", "hsbc_premier" -> PaymentWindow(19, "HSBC illustrates 5 June to 24 June for Platinum and Premier. Check your statement.")
        else -> PaymentWindow(null, "Select your HSBC product or check your statement. Gaps vary by product.")
    }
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
