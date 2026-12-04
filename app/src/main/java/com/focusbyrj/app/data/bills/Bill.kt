package com.focusbyrj.app.data.bills

import java.time.LocalDate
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

    val hasPrice get() = this == SUBSCRIPTION || this == EMI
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
) {
    val amountPaid: Long get() = previouslyPaid * (amount ?: 0) + completions.sumOf { it.amount ?: 0 }
    val paidCount: Int get() = previouslyPaid + completions.size
    val plannedTotal: Long? get() = repaymentTotal ?: amount?.let { rate -> installments?.let { rate * it } }
    val remaining: Long? get() = plannedTotal?.let { (it - amountPaid).coerceAtLeast(0) }
    private val finalNumber: Int get() = installments?.minus(1) ?: if (repeat == BillRepeat.ONCE) startNumber else MAX_OCCURRENCES - 1

    fun validate() {
        require(runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false))
        require(title.isNotBlank() && title.length <= 100) { "Enter a name of up to 100 characters." }
        require(start == null && kind == BillKind.CARD || start?.year?.let { it in 1900..2199 } == true) { "Choose a valid date." }
        require(bank.length <= 60 && (lastFour.isEmpty() || lastFour.matches(Regex("[0-9]{4}"))))
        require(design in 0..2 && service.length <= 40 && service.all { it.isLowerCase() || it.isDigit() || it == '_' })
        require(kind == BillKind.CARD || bank.isEmpty() && lastFour.isEmpty() && !pinned && cardType == SavedCardType.CREDIT)
        require(kind != BillKind.CARD || cardType == SavedCardType.CREDIT || start == null)
        require(kind == BillKind.SUBSCRIPTION || service.isEmpty() && linkedCard == null)
        require(linkedCard == null || runCatching { UUID.fromString(linkedCard).toString() == linkedCard }.getOrDefault(false))
        require(amount == null && !kind.hasPrice || amount != null && kind.hasPrice && amount in 1..MAX_AMOUNT) { "Enter a valid amount." }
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
        require(startNumber in previouslyPaid..(finalNumber + 1))
        require(leads.size <= 10 && leads.all { it in 0..60 })
        require(completions.size <= MAX_OCCURRENCES && completions.map { it.number }.distinct().size == completions.size)
        require(completions.all {
            it.number in previouslyPaid..finalNumber && it.due.year in 1900..2199 && it.recorded.year in 1900..2199 &&
                (it.amount == null || kind.hasPrice && it.amount in 1..MAX_AMOUNT)
        })
        require(!archived || !pinned)
    }

    fun occurrence(number: Int): BillOccurrence? {
        val anchor = start ?: return null
        if (number !in startNumber..finalNumber) return null
        val due = if (number == finalNumber && finalDue != null) finalDue
            else repeat.date(anchor, (number - startNumber).toLong())
        if (due.year !in 1900..2199) return null
        val rate = if (kind == BillKind.EMI && number == finalNumber && repaymentTotal != null) {
            repaymentTotal - checkNotNull(amount) * number
        } else amount
        return BillOccurrence(this, number, due, rate)
    }

    fun openThrough(end: LocalDate, from: LocalDate? = null): Sequence<BillOccurrence> {
        val settled = completions.mapTo(hashSetOf()) { it.number }
        val first = firstIndex(from) ?: return emptySequence()
        return generateSequence(first) { it + 1 }.mapNotNullUntilMissing(::occurrence)
            .takeWhile { !it.due.isAfter(end) }.filter { it.number !in settled && (from == null || !it.due.isBefore(from)) }
    }

    fun next(onOrAfter: LocalDate? = null): BillOccurrence? {
        val first = firstIndex(onOrAfter) ?: return null
        val settled = completions.mapTo(hashSetOf()) { it.number }
        return generateSequence(first) { it + 1 }.mapNotNullUntilMissing(::occurrence)
            .firstOrNull { it.number !in settled && (onOrAfter == null || !it.due.isBefore(onOrAfter)) }
    }

    private fun firstIndex(from: LocalDate?): Int? {
        val anchor = start ?: return null
        return if (from == null) startNumber else startNumber +
            (repeat.index(anchor, from) - 1).coerceIn(0, MAX_OCCURRENCES.toLong()).toInt()
    }

    companion object {
        const val MAX_AMOUNT = 100_000_000_000L
        const val MAX_OCCURRENCES = 15_700
    }
}

private fun <T : Any> Sequence<Int>.mapNotNullUntilMissing(block: (Int) -> T?): Sequence<T> =
    map(block).takeWhile { it != null }.filterNotNull()

internal data class BillOccurrence(val bill: Bill, val number: Int, val due: LocalDate, val amount: Long?) {
    val key get() = "${bill.id}/$number/$due"
}

internal object BillsAgenda {
    fun open(items: List<Bill>, today: LocalDate, thisMonth: Boolean): List<BillOccurrence> {
        val end = if (thisMonth) YearMonth.from(today).atEndOfMonth() else today.minusDays(1)
        return items.asSequence().filter { !it.paused && !it.archived }.flatMap { bill ->
            val nearest = if (thisMonth) null else bill.next(today)
            bill.openThrough(end, if (bill.kind == BillKind.SUBSCRIPTION) today else null) + listOfNotNull(nearest).asSequence()
        }.sortedWith(compareBy<BillOccurrence> { it.due }.thenBy { it.bill.title }.thenBy { it.key }).toList()
    }
}
