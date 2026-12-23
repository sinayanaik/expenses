package io.github.sinayanaik.expenses.core

import java.time.LocalDate

// The spreadsheet export. The same as js/csv.js: golden.json compares the two.

private val HEAD = listOf("Date", "Type", "Money out", "Money in", "Merchant", "Category", "Account", "Account type", "Tags", "Notes", "Reference", "Added from")
val TYPE_LABEL = mapOf("credit_card" to "Credit card", "debit_card" to "Debit card", "bank_account" to "Bank account", "upi" to "UPI", "wallet" to "Wallet", "cash" to "Cash")
private val SOURCE_LABEL = mapOf("sms" to "SMS", "manual" to "By hand", "import" to "Import")

data class CsvEntry(val money: Money, val notes: String?, val source: String, val ref: String?, val sms: String? = null)

/**
 * Characters nobody can see, which spreadsheets show as boxes or question marks: control codes, direction marks,
 * zero-width spaces, broken halves of emoji. Not the joiners 200C and 200D, which Hindi and emoji need.
 */
private fun invisible(c: Char) = when (c) {
    in '\u0000'..'\u0008', in '\u000E'..'\u001F', in '\u007F'..'\u0084', in '\u0086'..'\u009F', '\u00AD', '\u200B', '\u200E', '\u200F',
    in '\u202A'..'\u202E', in '\u2060'..'\u206F', in '\uE000'..'\uF8FF', '\uFEFF', in '\uFFF9'..'\uFFFD' -> true
    else -> false
}

/** One line, only characters you can read. */
internal fun plain(text: String?): String {
    val t = text ?: return ""
    val out = StringBuilder(t.length)
    var i = 0
    while (i < t.length) {
        val c = t[i]
        when {
            c.isHighSurrogate() && t.getOrNull(i + 1)?.isLowSurrogate() == true -> { out.append(c).append(t[i + 1]); i++ }
            c.isSurrogate() || invisible(c) -> Unit
            c == '\u0085' -> out.append(' ')
            else -> out.append(c)
        }
        i++
    }
    return out.toString().collapseSpaces()
}

private val DOTS = Regex("•+")
/** "HDFC Credit Card ••4321" -> "HDFC Credit Card 4321" */
private fun accountName(name: String?) = plain(plain(name).replace(DOTS, ""))

/** Anyone can send you an SMS, and a spreadsheet runs text that starts like this as a formula. The quote mark makes it text. */
private fun safe(text: String) = if (text.firstOrNull()?.let { it in "=+-@" } == true) "'$text" else text

private fun cell(text: String) = if (text.any { it == '"' || it == ',' }) "\"${text.replace("\"", "\"\"")}\"" else text

/** Oldest first. [from] and [to]: first and last day, or null for everything. Excel needs the mark at the start to read ₹ and हिन्दी. */
fun toCsv(entries: List<CsvEntry>, known: Known, from: LocalDate? = null, to: LocalDate? = null, messages: Boolean = true): String {
    val lines = entries.filter { (from == null || it.money.date >= from) && (to == null || it.money.date <= to) }.sortedBy { it.money.date }.map { e ->
        val t = e.money
        val amount = plainAmount(t.amountPaise)
        val account = known.anyMethod(t.methodId)
        val ref = plain(e.ref)
        listOf(t.date.toString(), flowOf(t, known).label, if (t.direction == "credit") "" else amount, if (t.direction == "credit") amount else "",
            safe(plain(t.merchant)), safe(plain(known.category(t.categoryId)?.name)), safe(accountName(account?.name)), TYPE_LABEL[account?.type].orEmpty(),
            safe(t.tags.joinToString("; ", transform = ::plain)), safe(plain(e.notes)),
            if (ref.isEmpty()) "" else "Ref $ref",                // as a bare number Excel makes 5.29812E+11 of it
            SOURCE_LABEL[e.source].orEmpty()) + if (messages) listOf(safe(plain(e.sms))) else emptyList()
    }
    val head = if (messages) HEAD + "Original message" else HEAD
    return "\uFEFF" + (listOf(head) + lines).joinToString("") { row -> row.joinToString(",", postfix = "\r\n", transform = ::cell) }
}
