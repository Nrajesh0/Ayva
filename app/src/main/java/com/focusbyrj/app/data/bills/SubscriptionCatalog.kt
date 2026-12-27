package com.focusbyrj.app.data.bills

import androidx.annotation.DrawableRes
import com.focusbyrj.app.R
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
    fun matches(query: String) = "$name $aliases".contains(query.trim(), ignoreCase = true)
}

internal object SubscriptionCatalog {
    val popular = listOf(
        SubscriptionService("jiohotstar", "JioHotstar", "Hotstar Disney JioCinema", R.drawable.bills_brand_jiohotstar),
        SubscriptionService("youtube", "YouTube Premium", "YT Music Google", R.drawable.bills_brand_youtube),
        SubscriptionService("prime", "Amazon Prime", "Prime Video Amazon", R.drawable.bills_brand_prime),
        SubscriptionService("netflix", "Netflix", icon = R.drawable.bills_brand_netflix),
        SubscriptionService("spotify", "Spotify", icon = R.drawable.bills_brand_spotify),
        SubscriptionService("google_one", "Google One", "Google Drive Storage", R.drawable.bills_brand_google_one),
        SubscriptionService("swiggy", "Swiggy One", icon = R.drawable.bills_brand_swiggy),
        SubscriptionService("zomato", "Zomato Gold", icon = R.drawable.bills_brand_zomato),
    )

    val services = popular + listOf(
        SubscriptionService("apple_music", "Apple Music", icon = R.drawable.bills_brand_apple_music),
        SubscriptionService("apple_tv", "Apple TV+", "Apple TV Plus", R.drawable.bills_brand_apple_tv),
        SubscriptionService("icloud", "iCloud+", "Apple Storage iCloud Plus", R.drawable.bills_brand_icloud),
        SubscriptionService("audible", "Audible", icon = R.drawable.bills_brand_audible),
        SubscriptionService("crunchyroll", "Crunchyroll", icon = R.drawable.bills_brand_crunchyroll),
        SubscriptionService("dropbox", "Dropbox", icon = R.drawable.bills_brand_dropbox),
        SubscriptionService("game_pass", "Xbox Game Pass", "Microsoft Xbox", R.drawable.bills_brand_game_pass),
        SubscriptionService("sony_liv", "Sony LIV", "SonyLIV"),
        SubscriptionService("zee5", "ZEE5", "Zee Five"),
        SubscriptionService("airtel", "Airtel Xstream Play", "Airtel"),
        SubscriptionService("aha", "aha", "Aha Video Telugu Tamil"),
        SubscriptionService("blinkit", "Blinkit", "Grocery"),
        SubscriptionService("zepto", "Zepto Pass", "Grocery"),
        SubscriptionService("microsoft365", "Microsoft 365", "Office 365 OneDrive"),
        SubscriptionService("chatgpt", "ChatGPT", "OpenAI"),
        SubscriptionService("canva", "Canva Pro", "Design"),
        SubscriptionService("adobe", "Adobe Creative Cloud", "Photoshop Lightroom"),
    )

    fun find(id: String) = services.firstOrNull { it.id == id }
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
