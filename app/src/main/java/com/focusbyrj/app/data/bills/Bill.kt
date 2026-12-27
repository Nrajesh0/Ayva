package com.focusbyrj.app.data.bills

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.util.Currency
import java.util.UUID

internal enum class BillKind(val label: String, val channel: String) {
    CARD("Card", "card_due_dates"),
    SUBSCRIPTION("Subscription", "subscription_renewals"),
    BILL("Other bill", "bill_due_dates"),
    EMI("EMI / Loan", "installment_due_dates");

    val requiresPrice get() = this == SUBSCRIPTION || this == EMI
}

internal enum class SavedCardType(val label: String) { CREDIT("Credit"), DEBIT("Debit"), PREPAID("Prepaid") }

internal enum class BillRepeat(val label: String) {
    ONCE("Once"),
    WEEKLY("Weekly"),
    MONTHLY("Monthly"),
    YEARLY("Yearly");

    fun date(anchor: LocalDate, step: Long): LocalDate = when (this) {
        ONCE -> anchor
        WEEKLY -> anchor.plusWeeks(step)
        MONTHLY -> anchor.plusMonths(step)
        YEARLY -> anchor.plusYears(step)
    }

    fun index(anchor: LocalDate, date: LocalDate): Long = when (this) {
        ONCE -> 0
        WEEKLY -> ChronoUnit.WEEKS.between(anchor, date)
        MONTHLY -> ChronoUnit.MONTHS.between(YearMonth.from(anchor), YearMonth.from(date))
        YEARLY -> (date.year - anchor.year).toLong()
    }
}

internal data class BillCompletion(
    val number: Int,
    val due: LocalDate,
    val recorded: LocalDate,
    val amount: Long?,
)

internal data class BillAdjustment(val due: LocalDate, val amount: Long? = null)

internal data class Bill(
    val id: String = UUID.randomUUID().toString(),
    val kind: BillKind,
    val title: String,
    val start: LocalDate? = null,
    val repeat: BillRepeat = BillRepeat.ONCE,
    val startNumber: Int = 0,
    val bank: String = "",
    val cardType: SavedCardType = SavedCardType.CREDIT,
    val lastFour: String = "",
    val design: Int = 0,
    val service: String = "",
    val linkedCard: String? = null,
    val amount: Long? = null,
    val currency: String = "INR",
    val installments: Int? = null,
    val previouslyPaid: Int = 0,
    val repaymentTotal: Long? = null,
    val finalDue: LocalDate? = null,
    val leads: Set<Int> = setOf(3),
    val remindAt: LocalTime = LocalTime.of(9, 0),
    val pinned: Boolean = false,
    val paused: Boolean = false,
    val archived: Boolean = false,
    val completions: List<BillCompletion> = emptyList(),
    val cardProduct: String = "",
    val trialNumber: Int? = null,
    val autoPay: Boolean = false,
    val endedOn: LocalDate? = null,
    val closingAmount: Long? = null,
    val adjustments: Map<Int, BillAdjustment> = emptyMap(),
    val renewalPrices: Map<Int, Long> = emptyMap(),
    // start remains the first due date for compatibility with manual schedules.
    val statementDays: Int? = null,
) {
    val paidCount: Int get() = previouslyPaid + completions.size
    val remaining: Long? get() = if (kind == BillKind.EMI) openThrough(LocalDate.MAX).sumOf { it.amount ?: 0 } else null
    val ended get() = endedOn != null

    private val finalNumber: Int get() = installments?.minus(1) ?: if (repeat == BillRepeat.ONCE) startNumber else MAX_OCCURRENCES - 1

    fun validate() {
        require(runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false))
        require(title.isNotBlank() && title.length <= 100) { "Enter a name of up to 100 characters." }
        if (statementDays != null) {
            require(kind == BillKind.CARD && cardType == SavedCardType.CREDIT &&
                repeat == BillRepeat.MONTHLY && statementDays in 1..60 && start != null &&
                start.minusDays(statementDays.toLong()).year in 1900..2199) { "Check the statement date and payment window." }
        }
        require(start == null && kind == BillKind.CARD || start?.year?.let { it in 1900..2199 } == true) { "Choose a valid date." }
        require(bank.length <= 60 && (lastFour.isEmpty() || lastFour.matches(Regex("[0-9]{4}"))))
        require(design in 0..2 && service.length <= 40 && service.all { it.isLowerCase() || it.isDigit() || it == '_' })
        require(kind == BillKind.CARD || bank.isEmpty() && lastFour.isEmpty() && !pinned && cardType == SavedCardType.CREDIT)
        require(kind != BillKind.CARD || cardType == SavedCardType.CREDIT || start == null)
        require(kind == BillKind.SUBSCRIPTION || service.isEmpty() && linkedCard == null)
        require(linkedCard == null || runCatching { UUID.fromString(linkedCard).toString() == linkedCard }.getOrDefault(false))
        require(if (amount == null) !kind.requiresPrice else kind != BillKind.CARD && amount in 1..MAX_AMOUNT) { "Enter a valid amount." }
        require(runCatching { Currency.getInstance(currency).defaultFractionDigits in 0..3 }.getOrDefault(false)) { "Choose a valid currency." }
        if (kind == BillKind.SUBSCRIPTION) require(repeat != BillRepeat.ONCE) { "Choose how often it renews." }
        if (kind == BillKind.EMI) {
            require(repeat == BillRepeat.MONTHLY && installments != null && installments in 1..600) { "Enter 1 to 600 installments." }
            require(previouslyPaid in 0 until installments) { "Past payments must be fewer than the installments." }
            val base = checkNotNull(amount)
            require(repaymentTotal == null || repaymentTotal in (base * (installments - 1) + 1)..(base * (installments - 1) + MAX_AMOUNT)) {
                "The total must cover the scheduled installments. Any difference goes into the final installment."
            }
            finalDue?.let { end ->
                val anchor = requireNotNull(start)
                val regular = anchor.plusMonths((installments - 1 - startNumber).coerceAtLeast(0).toLong())
                require(end.year in 1900..2199 && !end.isBefore(anchor) && YearMonth.from(regular) == YearMonth.from(end)) {
                    "Choose a final date in the month of the last installment."
                }
            }
        } else require(installments == null && previouslyPaid == 0 && repaymentTotal == null && finalDue == null)
        require(startNumber in previouslyPaid..minOf(finalNumber + 1, MAX_OCCURRENCES))
        require(leads.size <= 10 && leads.all { it in 0..60 })
        require(completions.size <= MAX_OCCURRENCES && completions.map { it.number }.distinct().size == completions.size)
        require(completions.all {
            it.number in previouslyPaid until MAX_OCCURRENCES &&
                (kind != BillKind.EMI || it.number <= finalNumber) && it.due.year in 1900..2199 && it.recorded.year in 1900..2199 &&
                (it.amount == null || kind != BillKind.CARD && it.amount in 1..MAX_AMOUNT)
        })
        require(!archived || !pinned)
        require(cardProduct.isEmpty() || kind == BillKind.CARD && cardProduct.matches(Regex("[a-z0-9_]{1,40}")))
        require(trialNumber == null || kind == BillKind.SUBSCRIPTION && trialNumber in 0..finalNumber)
        require(!autoPay || kind == BillKind.SUBSCRIPTION || kind == BillKind.EMI)
        require(endedOn == null || (kind == BillKind.EMI || kind == BillKind.SUBSCRIPTION) && endedOn.year in 1900..2199)
        require(closingAmount == null || ended && kind == BillKind.EMI && closingAmount in 1..MAX_AMOUNT)
        require(renewalPrices.size <= MAX_OCCURRENCES && (renewalPrices.isEmpty() || kind == BillKind.SUBSCRIPTION))
        require(renewalPrices.all { (number, price) -> number in 0..finalNumber && price in 1..MAX_AMOUNT })
        require(adjustments.size <= MAX_OCCURRENCES && (adjustments.isEmpty() || kind == BillKind.CARD || kind == BillKind.EMI))
        for ((number, adjustment) in adjustments) {
            require(number in startNumber..finalNumber && start != null && adjustment.due.year in 1900..2199)
            require(adjustment.amount == null || kind == BillKind.EMI && adjustment.amount in 1..MAX_AMOUNT)
            val anchor = requireNotNull(start)
            if (repeat != BillRepeat.ONCE) {
                require(adjustment.due > regularDate(number - 1, anchor) &&
                    adjustment.due < regularDate(number + 1, anchor)) {
                    "Choose a date within this billing cycle."
                }
            }
            val previous = if (number > startNumber) cycleDate(number - 1) else null
            val following = if (number < finalNumber) cycleDate(number + 1) else null
            require(previous == null || adjustment.due > previous) { "Choose a date after the previous cycle." }
            require(following == null || adjustment.due < following) { "Choose a date before the next cycle." }
        }
    }

    private fun cycleDate(number: Int): LocalDate? {
        val anchor = start ?: return null
        return adjustments[number]?.due ?: scheduledDate(number, anchor)
    }

    private fun scheduledDate(number: Int, anchor: LocalDate): LocalDate =
        if (number == finalNumber && finalDue != null) finalDue
        else regularDate(number, anchor)

    private fun regularDate(number: Int, anchor: LocalDate): LocalDate {
        val step = (number - startNumber).toLong()
        val days = statementDays ?: return repeat.date(anchor, step)
        return statementDue(anchor.minusDays(days.toLong()), days, step)
    }

    fun occurrence(number: Int): BillOccurrence? {
        if (number !in startNumber..finalNumber || number >= MAX_OCCURRENCES) return null
        val due = cycleDate(number) ?: return null
        if (due.year !in 1900..2199) return null
        val rate = if (kind == BillKind.EMI && number == finalNumber && repaymentTotal != null) {
            repaymentTotal - checkNotNull(amount) * number
        } else if (kind == BillKind.SUBSCRIPTION) renewalPrice(number) else amount
        return BillOccurrence(this, number, due, adjustments[number]?.amount ?: rate)
    }

    /** The most recent renewal stays reviewable until the next cycle arrives. */
    fun recentRenewal(today: LocalDate): BillOccurrence? {
        val anchor = start ?: return null
        if (ended || kind != BillKind.SUBSCRIPTION || today <= anchor) return null
        val guess = (startNumber + repeat.index(anchor, today) + 1).coerceAtMost(finalNumber.toLong()).toInt()
        return (guess downTo startNumber).asSequence().mapNotNull(::occurrence)
            .firstOrNull { it.due <= today }
            ?.takeUnless { it.due == today || completions.any { receipt -> receipt.number == it.number } }
    }

    fun openOccurrence(cycle: BillCycle): BillOccurrence? {
        if (ended || paused || archived || completions.any { it.number == cycle.number }) return null
        return occurrence(cycle.number)?.takeIf { it.due == cycle.due }
    }

    fun nextScheduleNumber(nextNumber: Int?, paid: Int): Int {
        val next = nextNumber ?: (completions.maxOfOrNull { it.number + 1 } ?: startNumber)
        return maxOf(paid, next)
    }

    private fun renewalPrice(number: Int): Long? =
        renewalPrices.keys.filter { it <= number }.maxOrNull()?.let(renewalPrices::get) ?: amount

    fun changeRenewalPrice(number: Int, price: Long): Bill =
        copy(renewalPrices = renewalPrices + (number to price)).also(Bill::validate)

    fun adjust(item: BillOccurrence, due: LocalDate, amount: Long?): Bill =
        copy(adjustments = adjustments + (item.number to BillAdjustment(due, amount))).also(Bill::validate)

    fun reviseInstallments(first: BillOccurrence, due: LocalDate, count: Int, rate: Long, finalAmount: Long): Bill {
        require(kind == BillKind.EMI && !ended && next()?.number == first.number)
        require(completions.none { it.number >= first.number }) { "Undo payments after this installment before revising the schedule." }
        require(count in 1..600 - first.number) { "Enter a valid number of remaining installments." }
        require(rate in 1..MAX_AMOUNT && finalAmount in 1..MAX_AMOUNT)
        require(completions.maxOfOrNull { it.due }?.let { due > it } != false) { "Choose a date after the last recorded installment." }
        val totalCount = first.number + count
        val finalMonth = YearMonth.from(due).plusMonths((count - 1).toLong())
        val finalDate = finalDue?.takeIf { it >= due && YearMonth.from(it) == finalMonth }
        val revised = copy(start = due, startNumber = first.number, installments = totalCount,
            amount = rate, repaymentTotal = rate * (totalCount - 1) + finalAmount, finalDue = finalDate,
            adjustments = emptyMap())
        check(revised.occurrence(totalCount - 1) != null) { "The final date is too far in the future." }
        return revised.also(Bill::validate)
    }

    fun openThrough(end: LocalDate, from: LocalDate? = null): Sequence<BillOccurrence> {
        if (ended) return emptySequence()
        val settled = completions.mapTo(hashSetOf()) { it.number }
        val first = firstIndex(from) ?: return emptySequence()
        return generateSequence(first) { it + 1 }.mapNotNullUntilMissing(::occurrence)
            .takeWhile { !it.due.isAfter(end) }.filter { it.number !in settled && (from == null || !it.due.isBefore(from)) }
    }

    fun next(onOrAfter: LocalDate? = null): BillOccurrence? {
        if (ended) return null
        val first = firstIndex(onOrAfter) ?: return null
        val settled = completions.mapTo(hashSetOf()) { it.number }
        return generateSequence(first) { it + 1 }.mapNotNullUntilMissing(::occurrence)
            .firstOrNull { it.number !in settled && (onOrAfter == null || !it.due.isBefore(onOrAfter)) }
    }

    private fun firstIndex(from: LocalDate?): Int? {
        val anchor = start ?: return null
        return if (from == null) startNumber else startNumber +
            (repeat.index(anchor, from) - 2).coerceIn(0, MAX_OCCURRENCES.toLong()).toInt()
    }

    companion object {
        const val MAX_AMOUNT = 100_000_000_000L
        const val MAX_OCCURRENCES = 15_700
    }
}

private fun <T : Any> Sequence<Int>.mapNotNullUntilMissing(block: (Int) -> T?): Sequence<T> =
    map(block).takeWhile { it != null }.filterNotNull()

internal data class BillCycle(val number: Int, val due: LocalDate) {
    val token get() = "${number}_$due"

    companion object {
        private val tokenPattern = Regex("([0-9]{1,5})_([0-9]{4}-[0-9]{2}-[0-9]{2})")

        fun parse(token: String): BillCycle? {
            val match = tokenPattern.matchEntire(token) ?: return null
            val number = match.groupValues[1].toInt().takeIf { it < Bill.MAX_OCCURRENCES } ?: return null
            val due = runCatching { LocalDate.parse(match.groupValues[2]) }.getOrNull() ?: return null
            return if (due.year in 1900..2199) BillCycle(number, due) else null
        }
    }
}

internal data class BillOccurrence(val bill: Bill, val number: Int, val due: LocalDate, val amount: Long?) {
    val key get() = "${bill.id}/$number/$due"
    val cycle get() = BillCycle(number, due)
    val isTrial get() = number == bill.trialNumber
    val isEstimated get() = bill.statementDays != null && number !in bill.adjustments

    fun alerts(): List<Pair<Int, LocalDateTime>> =
        if (bill.autoPay && !isTrial && bill.leads.isNotEmpty()) listOf(-1 to due.plusDays(1).atTime(bill.remindAt))
        else bill.leads.map { it to due.minusDays(it.toLong()).atTime(bill.remindAt) }
}

internal fun Bill.matchesSearch(query: String): Boolean {
    val term = query.trim()
    return term.isEmpty() || listOf(title, bank, lastFour, kind.label, service).any { it.contains(term, ignoreCase = true) }
}

internal fun List<BillOccurrence>.knownTotals(): Map<String, Long> =
    filter { it.amount != null }.groupBy { it.bill.currency }.toSortedMap()
        .mapValues { (_, items) -> items.sumOf { requireNotNull(it.amount) } }

internal fun BillOccurrence.agendaSection(today: LocalDate): String = when {
    due < today -> "Past due · review"
    due == today -> "Due today"
    due == today.plusDays(1) -> "Tomorrow"
    due <= today.plusDays(7) -> "Within 7 days"
    else -> due.format(java.time.format.DateTimeFormatter.ofPattern("MMMM yyyy"))
}

internal object BillsAgenda {
    fun open(items: List<Bill>, today: LocalDate, thisMonth: Boolean): List<BillOccurrence> {
        val end = if (thisMonth) YearMonth.from(today).atEndOfMonth() else today.minusDays(1)
        return items.asSequence().filter { !it.paused && !it.archived }.flatMap { bill ->
            val nearest = if (thisMonth) null else bill.next(today)
            val due = if (bill.kind == BillKind.SUBSCRIPTION) {
                val recent = bill.recentRenewal(today).takeIf { bill.autoPay }
                sequenceOf(recent).filterNotNull() + bill.openThrough(end, today)
            } else bill.openThrough(end)
            due + listOfNotNull(nearest).asSequence()
        }.sortedWith(compareBy<BillOccurrence> { it.due }.thenBy { it.bill.title }.thenBy { it.key }).toList()
    }
}
