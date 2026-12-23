package io.github.sinayanaik.expenses.core

// Which entries the list shows. The filters of js/ui/list.js, and a few more.

/** For [Filter.categoryId] and [Filter.methodId]: entries that have none. */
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
) {
    val isOn get() = direction != null || categoryId != null || methodId != null || accountId != null || merchantKey != null || tag != null || withoutTransfers
}

fun Filter.accepts(t: Money, notes: String?, known: Known): Boolean {
    if (direction != null && t.direction != direction) return false
    // A category or method that was deleted since counts as none, as it does in the sums
    if (categoryId != null && known.category(t.categoryId)?.id.orEmpty() != categoryId) return false
    if (methodId != null && t.methodId.takeIf { known.methodName(it) != null }.orEmpty() != methodId) return false
    if (accountId != null && known.anyMethod(t.methodId)?.let { accountOf(it, known.allMethods).id } != accountId) return false
    if (merchantKey != null && (t.merchantKey ?: t.merchant) != merchantKey) return false
    if (tag != null && t.tags.none { it.equals(tag, ignoreCase = true) }) return false
    if (withoutTransfers && isTransfer(t, known)) return false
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
