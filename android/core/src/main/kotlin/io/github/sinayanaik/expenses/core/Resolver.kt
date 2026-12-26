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
    val dueDay: Int? = null,                // a card's bill is due on this day of the month, ...
    val dueAfter: Int? = null,              // ... or so many days after it was made
    val limitFrom: String? = null,          // the card whose limit this one shares
    val payLater: Boolean = false,          // LazyPay, Simpl and the like: works as a credit card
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
        val word = m.keywords.firstOrNull { it.lower() in raw }?.ifEmpty { null }
        if (word != null) score += 3
        // A pay later account has no number, so its name is enough. Unless the money goes there: that pays its bill
        if (word != null && m.payLater && p.merchant?.lower()?.contains(word.lower()) != true) score += 1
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

// ---- What a category is for ----

const val CASHBACK = "Cashback"
const val REFUNDS = "Refunds"
const val CARD_BILL = "Card bill payment"
const val PEOPLE = "From people"
const val SALARY = "Salary"
/** What you borrow, lend, and pay or get back: neither spent nor received. Made when you first need it. */
const val LENDING = "Borrowed & lent"
/** What a card costs you, saved from a bill. Made when you first need it too. */
const val CHARGES = "Fees & interest"

/** The shorter list: where the detailed starter categories went. */
val HOME_OF = mapOf(
    "Fuel" to "Transport", "Rent" to "Bills", "Bills & utilities" to "Bills", "Subscriptions" to "Bills",
    "Personal care" to "Health", "Entertainment" to "Other", "Education" to "Other", "Gifts" to "Other",
)
val SHORT_LIST = listOf("Groceries", "Food & dining", "Shopping", "Transport", "Travel", "Bills", "Health", "Other", "Transfers",
    SALARY, PEOPLE, REFUNDS, CASHBACK, CARD_BILL)

/** Whether a category is one of those with a purpose. The starter rows carry it in their icon, so that you can rename them. */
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

/** The card or your bank tells that a card bill was paid. */
fun tellsOfCardBill(p: ParsedSms) = paysCard(p) || moneyBackCategory(p) == CARD_BILL

// ---- Who the money came from ----

private val COMPANY = i("""limited|finance|finserv|\b(?:ltd|pvt|private|llp|inc|corp(?:oration)?|company|bank|services|technologies|solutions|industries|enterprises|traders|insurance|securities|payments|india|motors|systems|software|consultancy|consulting|labs|global|group|university|college|school|hospital|foundation|trust|society|government|govt|ministry)\b""")
private val LENDER = i("""finance|finserv|\bloans?\b|\bcapital\b|\blending\b|\bcredit\b""")
private val SALARY_WORDS = i("""\b(?:salary|payroll|stipend)\b""")
private val TRANSFER = i("""\b(?:NEFT|RTGS|ACH|NACH|ECS)\b""")                       // how employers pay
private fun isPerson(p: ParsedSms) = !p.merchant.isNullOrEmpty() && !COMPANY.containsMatchIn(p.merchant) &&
    (!TRANSFER.containsMatchIn(p.raw) || ' ' in p.merchant.jsTrim() || '@' in p.merchant)

private val REFUND = i("refund|revers")

/**
 * Money in has rules of its own: that someone paid you back says nothing about what you pay them for.
 * In merchantKey they have a + in front, which no name has.
 */
fun ruleKey(key: String, direction: String) = if (direction == "credit") "+$key" else key

/** What you taught the app about this name, or null. */
fun ruleFor(p: ParsedSms, rules: List<Rule>, categories: List<Category>): Rule? {
    val keys = (listOf(p.merchantKey) + p.seen.merchants.map(::firstKey)).filterNotNull().distinct()      // earlier versions had other names
    fun find(way: String) = keys.firstNotNullOfOrNull { k -> rules.firstOrNull { !it.deleted && it.merchantKey == ruleKey(k, way) } }
    if (p.direction == "credit") find("credit")?.let { return it }
    val plain = find("debit") ?: return null
    val c = categories.firstOrNull { it.id == plain.categoryId }
    return when {
        p.direction == "debit" -> plain.takeIf { c?.kind != "income" }                     // from money in, before the two were told apart
        REFUND.containsMatchIn(p.raw) -> plain
        c?.kind == "expense" || (c?.name == SALARY && (isPerson(p) || LENDER.containsMatchIn(p.merchant.orEmpty()))) -> null    // Salary was a guess for everyone
        else -> plain
    }
}

/** [bought]: the category of the payment that this money comes back from, see History.purchaseOf(). */
fun suggestCategory(p: ParsedSms, rules: List<Rule>, categories: List<Category>, bought: String? = null): CategorySuggestion {
    fun exact(n: String) = categories.firstOrNull { !it.deleted && it.name == n }
    fun byName(n: String) = exact(n) ?: HOME_OF[n]?.let(::exact)
    fun byRole(r: String) = categories.firstOrNull { !it.deleted && it.role == r } ?: categories.firstOrNull { !it.deleted && it.hasRole(r) }
    fun found(c: Category?, source: String) = CategorySuggestion(c, source.takeIf { c != null })
    // Before the learned rule: cashback from Amazon Pay is not shopping
    moneyBackCategory(p)?.let { return found(byRole(it), "built-in") }
    if (bought != null) categories.firstOrNull { !it.deleted && it.id == bought }?.let { return found(it, "built-in") }
    ruleFor(p, rules, categories)?.let { rule -> return CategorySuggestion(categories.firstOrNull { it.id == rule.categoryId }, "learned") }
    if (paysCard(p)) return found(byRole(CARD_BILL), "built-in")
    brandOf(p.merchant)?.let { return found(byName(it.category), "built-in") }
    val byTransfer = TRANSFER.containsMatchIn(p.raw)
    return when {
        p.direction != "credit" -> found(null, "guess")
        REFUND.containsMatchIn(p.raw) -> found(byRole(REFUNDS), "guess")
        SALARY_WORDS.containsMatchIn(p.raw) -> found(byName(SALARY), "built-in")
        p.merchant.isNullOrEmpty() || LENDER.containsMatchIn(p.merchant) -> found(null, "guess")     // a loan is not income, so you decide
        isPerson(p) -> found(byRole(PEOPLE), "guess")
        else -> found(if (byTransfer || !p.viaUpi) byName(SALARY) else null, "guess")
    }
}

/** Same SMS -> same text on every device and on the web, also after the parser got better. It decides the row id, so it must never change. */
fun fingerprint(p: ParsedSms): String =
    listOf(p.date, p.amountPaise?.let(::plainAmount).orEmpty(), p.seen.last4.orEmpty(), p.seen.ref ?: p.seen.merchantKey.orEmpty()).joinToString("|")
