package io.github.sinayanaik.expenses.core

import java.util.Locale

// Parsed fields -> payment method, category, fingerprint. A port of js/parser/resolve.js.

data class Method(
    val id: String?,                        // null: suggested from the SMS, not saved yet
    val name: String,
    val type: String,
    val bank: String? = null,
    val last4: String? = null,
    val keywords: List<String> = emptyList(),
    val isDefault: Boolean = false,         // preselected for manual entries
    val archived: Boolean = false,
    val deleted: Boolean = false,
)

data class Category(
    val id: String,
    val name: String,
    val kind: String = "expense",
    val sortOrder: Int = 0,
    val deleted: Boolean = false,
)

data class Rule(val merchantKey: String, val categoryId: String?, val paymentMethodId: String? = null, val deleted: Boolean = false)

data class MethodMatch(val method: Method?, val isNew: Boolean)
data class CategorySuggestion(val category: Category?, val source: String?)      // source: learned, built-in, guess

val DEFAULT_MERCHANTS = mapOf(              // keyword -> category name (longest match wins)
    "Groceries" to listOf("zepto", "blinkit", "bigbasket", "swiggy instamart", "instamart", "dmart", "jiomart"),
    "Food & dining" to listOf("swiggy", "zomato", "dominos", "mcdonald", "starbucks", "kfc", "eatsure"),
    "Shopping" to listOf("amazon", "flipkart", "myntra", "ajio", "meesho", "nykaa", "croma"),
    "Transport" to listOf("uber", "ola", "rapido", "irctc", "dmrc", "metro", "fastag"),
    "Fuel" to listOf("indian oil", "iocl", "hpcl", "bpcl", "shell"),
    "Bills & utilities" to listOf("airtel", "jio", "bses", "tata power", "act fibernet", "electricity"),
    "Subscriptions" to listOf("netflix", "spotify", "hotstar", "prime video", "youtube"),
    "Health" to listOf("apollo", "pharmeasy", "1mg", "netmeds"),
    "Travel" to listOf("makemytrip", "goibibo", "indigo", "air india", "oyo", "airbnb"),
)

private val KEYWORDS = DEFAULT_MERCHANTS.flatMap { (cat, words) -> words.map { it to cat } }.sortedByDescending { it.first.length }

private val TYPE_LABEL = mapOf("credit_card" to "Credit Card", "debit_card" to "Debit Card", "bank_account" to "Account", "upi" to "UPI")

private fun String.lower() = lowercase(Locale.ROOT)

fun matchPaymentMethod(p: ParsedSms, methods: List<Method>): MethodMatch {
    val raw = p.raw.lower()
    var best: Method? = null
    var bestScore = 0
    for (m in methods) {
        if (m.deleted || m.archived) continue
        var score = 0
        if (p.last4 != null && m.last4 == p.last4) score += 4
        if (p.bank != null && m.bank != null && m.bank.lower() == p.bank.lower()) score += 2
        if (m.keywords.any { it.lower() in raw }) score += 3
        if (p.instrumentType != null && m.type == p.instrumentType) score += 1
        if (score > bestScore) { best = m; bestScore = score }
    }
    if (best != null && bestScore >= 4) return MethodMatch(best, isNew = false)
    if (p.last4 == null && p.bank == null) return MethodMatch(null, isNew = true)
    // Unknown card or account: suggest a new method to save in one tap
    val name = "${p.bank ?: "Bank"} ${TYPE_LABEL[p.instrumentType] ?: "Payment"}${p.last4?.let { " ••$it" } ?: ""}"
    return MethodMatch(Method(id = null, name = name, type = p.instrumentType ?: "bank_account", bank = p.bank, last4 = p.last4), isNew = true)
}

private val REFUND = js("refund|revers", ignoreCase = true)

fun suggestCategory(p: ParsedSms, rules: List<Rule>, categories: List<Category>): CategorySuggestion {
    fun byName(n: String) = categories.firstOrNull { !it.deleted && it.name == n }
    val rule = p.merchantKey?.let { key -> rules.firstOrNull { !it.deleted && it.merchantKey == key } }
    if (rule != null) return CategorySuggestion(categories.firstOrNull { it.id == rule.categoryId }, "learned")
    val m = p.merchant.orEmpty().lower()
    KEYWORDS.firstOrNull { (word, _) -> word in m }?.let { (_, cat) -> return CategorySuggestion(byName(cat), "built-in") }
    if (p.direction == "credit") return CategorySuggestion(byName(if (REFUND.containsMatchIn(p.raw)) "Refunds" else "Salary"), "guess")
    return CategorySuggestion(null, null)
}

/** Same SMS -> same text on every device and on the web. It decides the row id, so it must never change shape. */
fun fingerprint(p: ParsedSms): String =
    listOf(p.date, p.amountPaise?.let(::plainAmount).orEmpty(), p.last4.orEmpty(), p.ref ?: p.merchantKey.orEmpty()).joinToString("|")
