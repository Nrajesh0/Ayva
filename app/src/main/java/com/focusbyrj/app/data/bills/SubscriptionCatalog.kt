package com.focusbyrj.app.data.bills

import androidx.annotation.DrawableRes
import java.math.BigDecimal
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale

internal data class SubscriptionService(
    val id: String,
    val name: String,
    val aliases: String = "",
    @DrawableRes val icon: Int? = null,
) {
    private val keywords = "$name $aliases"

    fun matches(query: String) = keywords.contains(query.trim(), ignoreCase = true)
}

internal object SubscriptionCatalog {
    val categories = subscriptionDirectory()
    val services = categories.values.flatten()
    private val byId = services.associateBy { it.id }
    val popular = listOf("jiohotstar", "youtube", "prime", "netflix", "spotify", "google_one", "swiggy", "zomato")
        .map { byId.getValue(it) }

    fun find(id: String) = byId[id]

    // Existing custom subscriptions can use artwork without rewriting their stored IDs.
    private val byName by lazy { services.associateBy { it.name.lowercase(Locale.ROOT) } }

    fun forDisplay(id: String, title: String) = if (id.isBlank() && title.isNotBlank()) {
        byName[title.trim().lowercase(Locale.ROOT)]
    } else find(id)

    fun search(query: String, category: String?): List<SubscriptionService> {
        val term = query.trim()
        val pool = category?.let { categories[it] } ?: services
        if (term.isEmpty()) return if (category == null) otherServices else pool
        val groups = if (category == null && term.length >= 2) {
            categories.filterKeys { it.contains(term, ignoreCase = true) }.values.flatten().toSet()
        } else emptySet()
        return pool.filter { it.matches(term) || it in groups }
            .sortedWith(compareBy<SubscriptionService> {
                when {
                    it.name.equals(term, true) -> 0
                    it.name.startsWith(term, true) -> 1
                    it.matches(term) -> 2
                    else -> 3
                }
            }.thenBy { it.name.lowercase(Locale.ROOT) })
    }

    private val otherServices by lazy {
        (services - popular.toSet()).sortedBy { it.name.lowercase(Locale.ROOT) }
    }
}

internal fun billMoney(amount: Long, code: String): String {
    if (code == "INR") {
        val (whole, paise) = BigDecimal.valueOf(amount, 2).abs().toPlainString().split('.')
        val prefix = whole.dropLast(3).reversed().chunked(2).joinToString(",").reversed()
        val grouped = if (prefix.isEmpty()) whole else "$prefix,${whole.takeLast(3)}"
        return (if (amount < 0) "−" else "") + "₹$grouped.$paise"
    }
    val currency = Currency.getInstance(code)
    return NumberFormat.getCurrencyInstance(Locale.getDefault()).apply {
        this.currency = currency
        maximumFractionDigits = currency.defaultFractionDigits
        minimumFractionDigits = 0
    }.format(BigDecimal.valueOf(amount, currency.defaultFractionDigits))
}

internal fun billAmountInput(amount: Long, code: String) =
    BigDecimal.valueOf(amount, Currency.getInstance(code).defaultFractionDigits).stripTrailingZeros().toPlainString()

internal fun parseBillAmount(input: String, code: String): Long? {
    val decimal = java.text.DecimalFormatSymbols.getInstance().decimalSeparator
    val normalized = input.trim().replace(decimal, '.')
    if (!normalized.matches(Regex("[0-9]{1,12}(\\.[0-9]{1,3})?"))) return null
    return runCatching {
        BigDecimal(normalized).movePointRight(Currency.getInstance(code).defaultFractionDigits).longValueExact()
    }.getOrNull()?.takeIf { it in 1..Bill.MAX_AMOUNT * 600 }
}
