package io.github.sinayanaik.expenses.core

import java.math.BigDecimal
import java.math.RoundingMode

// Amounts are whole paise, so sums never pick up rounding errors.

private const val MAX_PAISE = 999_999_999_999L           // numeric(12,2) in supabase/schema.sql

/** "1,002.5" -> 100250. Null when it is not a number or too big to store. */
fun parsePaise(text: String): Long? {
    val clean = text.filterNot { it == ',' || it == '₹' || it.isWhitespace() }
    val n = clean.toBigDecimalOrNull() ?: return null
    if (n.signum() < 0 || n > BigDecimal(MAX_PAISE).movePointLeft(2)) return null
    return n.movePointRight(2).setScale(0, RoundingMode.HALF_UP).toLong()
}

/** 100250 -> "1002.50" */
fun plainAmount(paise: Long): String = "${paise / 100}.${(paise % 100).toString().padStart(2, '0')}"

/** 12345650 -> "₹1,23,456.50" */
fun rupees(paise: Long): String {
    val whole = (paise / 100).toString()
    val last3 = whole.takeLast(3)
    val rest = whole.dropLast(3).reversed().chunked(2).joinToString(",").reversed()
    return "₹" + (if (rest.isEmpty()) last3 else "$rest,$last3") + "." + (paise % 100).toString().padStart(2, '0')
}
