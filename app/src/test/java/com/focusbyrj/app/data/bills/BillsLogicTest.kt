package com.focusbyrj.app.data.bills

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class BillsLogicTest {
    @Test fun estimatedDueDatesFollowStatementMonthAndRespectOneOffChanges() {
        val statement = date("2028-01-15")
        val card = Bill(kind = BillKind.CARD, title = "Card", start = statementDue(statement, 18),
            repeat = BillRepeat.MONTHLY, statementDays = 18)
        card.validate()
        assertEquals(date("2028-02-02"), card.start)
        assertEquals(date("2028-03-04"), card.occurrence(1)?.due)
        assertEquals(date("2028-04-02"), card.occurrence(2)?.due)
        val edited = card.adjust(card.occurrence(1)!!, date("2028-03-02"), null)
        assertFalse(edited.occurrence(1)!!.isEstimated)
        assertTrue(edited.occurrence(2)!!.isEstimated)
        assertEquals(date("2028-02-28"), edited.occurrence(1)!!.alerts().single().second.toLocalDate())
        assertEquals(date("2028-04-02"), edited.occurrence(2)?.due)
        assertEquals(date("2027-03-20"), statementDue(date("2027-01-31"), 20, 1))
        assertEquals(date("2027-04-20"), statementDue(date("2027-01-31"), 20, 2))
        assertThrows(IllegalArgumentException::class.java) { card.copy(statementDays = 0).validate() }
        assertThrows(IllegalArgumentException::class.java) { card.copy(repeat = BillRepeat.WEEKLY).validate() }
        assertEquals(15, paymentWindow("Yes Bank", "yes_kiwi").days)
        assertNull(paymentWindow("Yes Bank", "yes_marquee").days)
        assertEquals(20, paymentWindow("IndusInd Bank").days)
        assertEquals(17, paymentWindow("OneCard").days)
        assertEquals(20, paymentWindow("AU Small Finance Bank").days)
        assertNull(paymentWindow("HSBC").days)
        assertEquals(16, paymentWindow("HSBC", "hsbc_live").days)
        assertEquals(19, paymentWindow("HSBC", "hsbc_premier").days)
        assertEquals(20, paymentWindow("Axis").days)
        assertEquals(15, paymentWindow("IDFC First Bank").days)
        assertEquals(date("2027-12-08"), statementDue(date("2027-11-18"), 20))
        assertEquals(date("2028-03-15"), statementDue(date("2028-01-31"), 15, 1))
        assertTrue(CardArts.forBank("IndusInd Bank").all { it.front() != null })
        assertNull(paymentWindow("Unknown").days)
        assertNull(paymentWindow("American Express").days)
        assertEquals(18, paymentWindow("ICICI").days)
        assertEquals(20, paymentWindow("SBI Card").days)
    }

    @Test fun subscriptionDirectoryKeepsStableIdsAndFindsProvidersByBrandOrCategory() {
        val catalog = SubscriptionCatalog
        val ids = catalog.services.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(ids.all { it.matches(Regex("[a-z0-9_]{1,40}")) })
        assertEquals(ids.toSet(), (catalog.popular + catalog.search("", null)).map { it.id }.toSet())
        assertEquals("ChatGPT", catalog.find("chatgpt")?.name)
        assertTrue(catalog.search("openai", "AI assistants").any { it.id == "chatgpt" })
        assertTrue(catalog.search("AI coding", null).any { it.name == "Cursor" })
        assertTrue(catalog.search("spotify", "AI coding").isEmpty())
        assertEquals("YouTube Premium", catalog.find("youtube")?.name)
        assertNotNull(bankIcon("ICICI"))
        assertEquals(bankIcon("ICICI"), bankIcon("ICICI Bank"))
        assertNotEquals(bankIcon("ICICI"), bankIcon("SBI Card"))
        assertNull(bankIcon("Custom bank"))
    }

    @Test fun dashboardKeepsCurrenciesSeparateAndIncludesUndatedCardsInSearch() {
        val today = date("2027-01-30")
        val rent = Bill(kind = BillKind.BILL, title = "Rent", start = today, amount = 50_000)
        val utility = rent.copy(id = java.util.UUID.randomUUID().toString(), title = "Water", amount = null)
        val usd = Bill(kind = BillKind.BILL, title = "Travel", start = today.plusDays(2), currency = "USD", amount = 300)
        val card = Bill(kind = BillKind.CARD, title = "Travel card", lastFour = "0906")
        val records = listOf(rent, utility, usd, card)
        records.forEach(Bill::validate)
        assertEquals(listOf(card), records.filter { it.matchesSearch(" 0906 ") })
        assertEquals(listOf(usd, card), records.filter { it.matchesSearch("TRAVEL") })
        val month = BillsAgenda.open(records, today, true)
        assertEquals(2, month.size)
        assertEquals(mapOf("INR" to 50_000L), month.knownTotals())
        val upcoming = BillsAgenda.open(records, today, false)
        assertEquals(mapOf("INR" to 50_000L, "USD" to 300L), upcoming.knownTotals())
        assertEquals(listOf("Due today", "Within 7 days"), upcoming.map { it.agendaSection(today) }.distinct())
        assertThrows(IllegalArgumentException::class.java) { rent.copy(amount = 0).validate() }
    }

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

    @Test fun adjustedInstallmentAndRevisedRemainderPreserveActualPaymentHistory() {
        val due = date("2027-01-31")
        val plan = Bill(kind = BillKind.EMI, title = "Loan", start = due, repeat = BillRepeat.MONTHLY,
            installments = 5, amount = 8_000_00)
        val adjusted = plan.adjust(plan.next()!!, date("2027-02-02"), 7_500_00)
        assertEquals(date("2027-02-28"), adjusted.occurrence(1)?.due)
        assertEquals(39_500_00L, adjusted.remaining)
        assertThrows(IllegalArgumentException::class.java) {
            plan.adjust(plan.next()!!, date("2027-03-01"), null)
        }
        val receipt = BillCompletion(0, date("2027-02-02"), date("2027-02-03"), 7_500_00)
        val paid = adjusted.copy(completions = listOf(receipt))
        val revised = paid.reviseInstallments(paid.next()!!, date("2027-03-05"), 2, 6_000_00, 3_000_00)
        assertEquals(listOf(receipt), revised.completions)
        assertEquals(9_000_00L, revised.remaining)
        assertEquals(date("2027-04-05"), revised.occurrence(2)?.due)
        assertEquals(0L, revised.copy(endedOn = date("2027-03-06")).remaining)
    }

    @Test fun trialAlertsBeforeFirstChargeAndAutopayChecksAfterEachLaterDueDate() {
        val due = date("2027-01-31")
        val trial = Bill(kind = BillKind.SUBSCRIPTION, title = "Trial", start = due, repeat = BillRepeat.MONTHLY,
            amount = 12_900, trialNumber = 0, autoPay = true).changeRenewalPrice(1, 19_900)
        val first = trial.occurrence(0)!!
        val renewal = trial.occurrence(1)!!
        assertEquals(due.minusDays(3), first.alerts().single().second.toLocalDate())
        assertEquals(date("2027-03-01"), renewal.alerts().single().second.toLocalDate())
        assertEquals(12_900L, first.amount)
        assertEquals(19_900L, trial.occurrence(2)?.amount)
    }

    @Test fun cardArtworkKeepsSavedPresetsAndMatchesProductNamesWithinTheSelectedBank() {
        val old = Bill(kind = BillKind.CARD, title = "Travel", bank = "HDFC Bank", cardProduct = "millennia")
        assertEquals("hdfc_millennia", CardArts.resolve(old).id)
        assertEquals("hdfc_pixel_go", CardArts.resolve(old.copy(title = "HDFC Pixel Go", cardProduct = "")).id)
        assertEquals("idfc_millennia", CardArts.resolve(old.copy(title = "Millennia", bank = "IDFC FIRST Bank", cardProduct = "")).id)
        assertEquals("axis_ace", CardArts.resolve(old.copy(title = "AXIS ACE Everyday", bank = "Axis", cardProduct = "")).id)
        assertFalse(CardArts.resolve(old.copy(title = "HDFC Millennia", cardProduct = BANK_COLOURS)).id == "hdfc_millennia")
        assertTrue(CardArts.forBank("American Express").isNotEmpty())
    }

    @Test fun monthEndAutopayRemainsReviewableUntilTheNextScheduledCycle() {
        val plan = Bill(kind = BillKind.SUBSCRIPTION, title = "Subscription", start = date("2027-01-31"),
            repeat = BillRepeat.MONTHLY, amount = 12_900, autoPay = true)
        val day = date("2027-03-28")
        assertEquals(date("2027-02-28"), plan.recentRenewal(day)?.due)
        assertEquals(listOf(date("2027-02-28"), date("2027-03-31")), BillsAgenda.open(listOf(plan), day, true).map { it.due })
        val finished = BillCompletion(1, date("2027-02-28"), day, 12_900)
        assertNull(plan.copy(completions = listOf(finished)).recentRenewal(day))
        assertNull(plan.recentRenewal(date("2027-03-31")))
    }

    private fun date(value: String) = LocalDate.parse(value)
}
