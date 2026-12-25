package io.github.sinayanaik.expenses.core

// Which entries the list shows. A total that you tap opens the list with the filter it was added up with.
// The same as js/filter.js, and a few more: golden.json compares the two.

/** What a total is made of, and what to say about it. */
enum class Kind(val label: String, val flows: Set<Flow>, val note: String) {
    SPENT("Spent", setOf(Flow.SPENT), "Card bills and transfers between your own accounts are not counted."),
    RECEIVED("Received", setOf(Flow.INCOME, Flow.PEOPLE, Flow.REFUND, Flow.CASHBACK), "Income, money from people, refunds and cashback."),
    INCOME("Income", setOf(Flow.INCOME), "Without refunds, cashback and what people sent you."),
    PEOPLE("From people", setOf(Flow.PEOPLE), "What others sent you. It is no income."),
    REFUND("Refunds", setOf(Flow.REFUND), "Money back from a shop: money that came in under Refunds, or under something you spend on."),
    CASHBACK("Cashback", setOf(Flow.CASHBACK), "Money that came in under Cashback."),
    NET("Spent after refunds and cashback", setOf(Flow.SPENT, Flow.REFUND, Flow.CASHBACK), "What you spent, less the refunds and cashback in the same time."),
    BILL("Card bills", setOf(Flow.BILL), "Not counted as spent, because the purchases on the card are."),
    MOVED("Transfers", setOf(Flow.MOVED), "Between your own accounts, and what you borrowed or lent. Neither spent nor received."),
    OWN("Card bills and transfers", setOf(Flow.BILL, Flow.MOVED), "Between your own accounts, and what you borrowed or lent. Neither spent nor received."),
}

/** The sum of a kind, in paise. Null for one that goes both ways: out of one account and into another. */
fun totalOf(kind: Kind, s: Flows): Long? = when (kind) {
    Kind.SPENT -> s.spent; Kind.RECEIVED -> s.received; Kind.INCOME -> s.income; Kind.PEOPLE -> s.people
    Kind.REFUND -> s.refund; Kind.CASHBACK -> s.cashback; Kind.NET -> s.net
    Kind.BILL, Kind.MOVED, Kind.OWN -> null
}

fun merchantOf(t: Money): String? = t.merchantKey?.ifEmpty { null } ?: t.merchant?.ifEmpty { null }

/** For [Filter.categoryId], [Filter.methodId] and [Filter.merchantKey]: entries that have none. */
const val NONE = ""

/** Null means "all". */
data class Filter(
    val direction: String? = null,
    val categoryId: String? = null,
    val methodId: String? = null,
    val merchantKey: String? = null,
    val tag: String? = null,
    /** Money moved between your own accounts is not spent. */
    val withoutTransfers: Boolean = false,
    val query: String = "",
    /** An account with everything that takes money from it. [methodId] is one payment method alone. */
    val accountId: String? = null,
    val kind: Kind? = null,
) {
    val isOn get() = direction != null || categoryId != null || methodId != null || accountId != null || merchantKey != null || tag != null || withoutTransfers || kind != null
}

fun Filter.accepts(t: Money, notes: String?, known: Known): Boolean {
    if (direction != null && t.direction != direction) return false
    // A category or method that was deleted since counts as none, as it does in the sums
    if (categoryId != null && known.category(t.categoryId)?.id.orEmpty() != categoryId) return false
    if (methodId != null && t.methodId.takeIf { known.methodName(it) != null }.orEmpty() != methodId) return false
    if (accountId != null && known.anyMethod(t.methodId)?.let { accountOf(it, known.allMethods).id } != accountId) return false
    if (merchantKey != null && merchantOf(t).orEmpty() != merchantKey) return false
    if (tag != null && t.tags.none { it.equals(tag, ignoreCase = true) }) return false
    if (withoutTransfers && isTransfer(t, known)) return false
    if (kind != null && flowOf(t, known) !in kind.flows) return false
    val q = query.trim()
    if (q.isEmpty()) return true
    val texts = listOf(t.merchant, notes, known.category(t.categoryId)?.name, known.methodName(t.methodId)) + t.tags
    return texts.any { it?.contains(q.removePrefix("#").ifEmpty { q }, ignoreCase = true) == true } || matchesAmount(q, t.amountPaise)
}

/** "450" finds ₹450.00 and ₹450.50, "1,002" finds ₹1,002.00. Not ₹1,450.00: that would find too much. */
private fun matchesAmount(q: String, paise: Long): Boolean {
    val digits = q.filterNot { it == ',' || it == '₹' || it == ' ' }
    if (digits.isEmpty() || digits.any { it !in '0'..'9' && it != '.' }) return false
    val amount = plainAmount(paise)
    return amount == digits || if ('.' in digits) amount.startsWith(digits) else amount.substringBefore('.') == digits
}
