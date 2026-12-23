package io.github.sinayanaik.expenses.core

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import kotlin.math.roundToLong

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
fun plainAmount(paise: Long): String = if (paise < 0) "-${plainAmount(-paise)}" else "${paise / 100}.${(paise % 100).toString().padStart(2, '0')}"

/** A balance can be below zero: "-500". Null when it is not an amount. */
fun parseBalance(text: String): Long? = text.trim().let { t -> if (t.startsWith('-') || t.startsWith('−')) parsePaise(t.drop(1))?.let { -it } else parsePaise(t) }

/** 12345650 -> "₹1,23,456.50" */
fun rupees(paise: Long): String {
    if (paise < 0) return "−" + rupees(-paise)
    val whole = (paise / 100).toString()
    val last3 = whole.takeLast(3)
    val rest = whole.dropLast(3).reversed().chunked(2).joinToString(",").reversed()
    return "₹" + (if (rest.isEmpty()) last3 else "$rest,$last3") + "." + (paise % 100).toString().padStart(2, '0')
}

/** For a chart, where the full amount does not fit: "₹840", "₹12.4K", "₹1.2L", "₹3Cr". */
fun compactRupees(paise: Long): String {
    val rupees = paise / 100.0
    for ((unit, name) in listOf(1e7 to "Cr", 1e5 to "L", 1e3 to "K")) {
        val n = (rupees / unit * 10).roundToLong() / 10.0
        if (n >= 1) return "₹" + (if (n >= 100 || n % 1 == 0.0) n.roundToLong().toString() else String.format(Locale.ROOT, "%.1f", n)) + name
    }
    return "₹${rupees.roundToLong()}"
}
