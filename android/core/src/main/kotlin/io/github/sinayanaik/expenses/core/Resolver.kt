package io.github.sinayanaik.expenses.core

import java.time.Instant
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
    /** What it had, or for a credit card what you owed, at [balanceAt]. Null until you enter it. */
    val balancePaise: Long? = null,
    val balanceAt: Instant? = null,
    val limitPaise: Long? = null,           // of a credit card
    val billDay: Int? = null,
    val paysFrom: String? = null,           // the account whose money a debit card or UPI spends
)

data class Category(
    val id: String,
    val name: String,
    val kind: String = "expense",
    val sortOrder: Int = 0,
    val deleted: Boolean = false,
    val role: String? = null,               // what a starter category is for, whatever you call it: see hasRole()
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

private val NEW_NAME = mapOf("credit_card" to "Credit Card", "debit_card" to "Debit Card", "bank_account" to "Account", "upi" to "UPI")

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
    // "credited to your SBI Credit Card", without its number: clear enough when you have only one
    if (p.last4 == null && p.bank != null && p.instrumentType != null)
        methods.filter { !it.deleted && !it.archived && it.type == p.instrumentType && it.bank?.lower() == p.bank.lower() }.singleOrNull()?.let { return MethodMatch(it, isNew = false) }
    if (p.last4 == null && p.bank == null) return MethodMatch(null, isNew = true)
    // Unknown card or account: suggest a new method to save in one tap
    val name = "${p.bank ?: "Bank"} ${NEW_NAME[p.instrumentType] ?: "Payment"}${p.last4?.let { " ••$it" } ?: ""}"
    return MethodMatch(Method(id = null, name = name, type = p.instrumentType ?: "bank_account", bank = p.bank, last4 = p.last4), isNew = true)
}

// ---- Money that is neither shopping nor income ----

const val CASHBACK = "Cashback"
const val REFUNDS = "Refunds"
const val CARD_BILL = "Card bill payment"

/** Whether a category is one of those three. The starter rows carry it in their icon, so that you can rename them. */
fun Category?.hasRole(role: String) = this != null && (this.role == role || name.lower() == role.lower())

private fun i(pattern: String) = js(pattern, ignoreCase = true)

// Sentences, so that "Rs.500 received from A. Get cashback on your next order" is not taken for cashback
private val RS = i("""\bRs\.\s*""")
private val SENTENCE_BREAK = js("""[.!?]\s+""")
private fun says(raw: String, vararg all: Regex) = raw.replace(js("""\s+"""), " ").replace(RS, "Rs ").split(SENTENCE_BREAK).any { s -> all.all { it.containsMatchIn(s) } }

private val CASHBACK_WORD = i("""\bcash ?back\b""")
private val ARRIVED = i("""\b(?:credited|received|added|posted|earned|won)\b""")
private val NO_OFFER = i("""^(?!.*\b(?:will be|get|up ?to)\b)""")
private val PAYMENT = i("""\b(?:payment|towards)\b""")
private val RECEIVED = i("""\b(?:received|credited)\b""")
private val CARD_WORD = i("""\bcard\b""")
private val NO_REFUND = i("""^(?!.*(?:refund|revers))""")

private fun moneyBackCategory(p: ParsedSms): String? = when {
    p.direction != "credit" -> null
    says(p.raw, CASHBACK_WORD, ARRIVED, NO_OFFER) -> CASHBACK
    says(p.raw, PAYMENT, RECEIVED, CARD_WORD, NO_REFUND) -> CARD_BILL
    else -> null
}

// Paid from your account: to CRED, to SBI Card, "towards credit card bill"
private val CARD_COMPANY = i("""^(?:cred(?:[. ]club.*)?(?:@.*)?$|sbi ?cards?\b)|\bcredit ?card\b""")
private val TOWARDS_CARD = i("""\b(?:credit ?card|card) (?:bill|dues)\b|\bcredit ?card payment\b|\btowards (?:your )?(?:[a-z]+ ){0,3}card\b""")
private fun paysCard(p: ParsedSms) = p.direction == "debit" && p.instrumentType != "credit_card" &&
    (CARD_COMPANY.containsMatchIn(p.merchant.orEmpty()) || (p.instrumentType != "debit_card" && TOWARDS_CARD.containsMatchIn(p.raw.replace(js("""\s+"""), " "))))

private val REFUND = js("refund|revers", ignoreCase = true)

fun suggestCategory(p: ParsedSms, rules: List<Rule>, categories: List<Category>): CategorySuggestion {
    fun byName(n: String) = categories.firstOrNull { !it.deleted && it.name == n }
    fun byRole(r: String) = categories.firstOrNull { !it.deleted && it.role == r } ?: categories.firstOrNull { !it.deleted && it.hasRole(r) }
    fun builtIn(role: String) = byRole(role).let { CategorySuggestion(it, if (it == null) null else "built-in") }
    // Before the learned rule: cashback from Amazon Pay is not shopping
    moneyBackCategory(p)?.let { return builtIn(it) }
    val rule = p.merchantKey?.let { key -> rules.firstOrNull { !it.deleted && it.merchantKey == key } }
    if (rule != null) return CategorySuggestion(categories.firstOrNull { it.id == rule.categoryId }, "learned")
    if (paysCard(p)) return builtIn(CARD_BILL)
    val m = p.merchant.orEmpty().lower()
    KEYWORDS.firstOrNull { (word, _) -> word in m }?.let { (_, cat) -> return CategorySuggestion(byName(cat), "built-in") }
    if (p.direction == "credit") return CategorySuggestion(if (REFUND.containsMatchIn(p.raw)) byRole(REFUNDS) else byName("Salary"), "guess")
    return CategorySuggestion(null, null)
}

/** Same SMS -> same text on every device and on the web, also after the parser got better. It decides the row id, so it must never change. */
fun fingerprint(p: ParsedSms): String =
    listOf(p.date, p.amountPaise?.let(::plainAmount).orEmpty(), p.seen.last4.orEmpty(), p.ref ?: p.seen.merchantKey.orEmpty()).joinToString("|")
