package io.github.sinayanaik.expenses.core

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

// One payment is often told twice in different words: by the bank and by the UPI app, or by an SMS and by hand. The
// fingerprint (Resolver.kt) cannot see that. It decides the row id and must stay as the web app has it.

/**
 * What is compared to see whether two messages, or a message and an entry, are about one payment. [cardBill]: it pays the bill of a card.
 * [promised]: you said that rent, an instalment or a friend is paid, and its SMS may still come.
 */
data class Trace(val amountPaise: Long?, val direction: String, val date: LocalDate, val ref: String?, val merchantKey: String?, val cardBill: Boolean = false, val promised: Boolean = false)

fun ParsedSms.trace(receivedOn: LocalDate) = Trace(amountPaise, direction, validDate(receivedOn), paymentNumber(ref, raw), merchantKey, tellsOfCardBill(this))

private const val DAYS_APART = 3L
private const val TOLD_LATER = 5L                                // a card tells of a payment only when it has it, days after you said that you paid. So does the bank of rent

// Every UPI payment has a 12-digit number. Some banks write it without "Ref": "UPI:612345678999", "UPI/P2M/612345678999/BLINKIT".
// Not a phone number, which people also have in their UPI address: "UPI to 919876543210@ybl".
private val UPI_NUMBER = Regex("""[0-9]{12}""")
private val BARE_UPI_NUMBER = Regex("""\bUPI\b.{0,12}?\b(?!91[6-9])([0-9]{12})\b(?!@)""", RegexOption.IGNORE_CASE)
private val HELPLINE = Regex("""18[06]0.*""")

/** The number that belongs to one payment only, or null. After "Ref" there can also be a plain word or a short number. */
fun paymentNumber(ref: String?, raw: String?): String? =
    ref?.uppercase()?.takeIf { r -> r.count { it in '0'..'9' } >= 8 && !HELPLINE.matches(r) }
        ?: raw?.let { BARE_UPI_NUMBER.find(it)?.groupValues?.get(1) }

/** Certain enough to leave one out unasked: both name the same payment number. A refund has the number too, but the other direction. */
fun surelySame(a: Trace, b: Trace): Boolean =
    a.ref != null && a.ref == b.ref && sameAmount(a, b) && daysApart(a, b) <= DAYS_APART

/** Worth a question: the same amount on the same day, or a day apart when it is not the same shop on two days. For card bills, rent and the like a few days more. */
fun maybeSame(a: Trace, b: Trace): Boolean = when {
    !sameAmount(a, b) -> false
    surelySame(a, b) -> true
    a.ref != null && b.ref != null && UPI_NUMBER.matches(a.ref) && UPI_NUMBER.matches(b.ref) -> false      // two UPI payments
    else -> when (daysApart(a, b)) {
        0L -> true
        1L -> a.merchantKey == null || a.merchantKey != b.merchantKey || a.promised || b.promised
        else -> (a.cardBill && b.cardBill || a.promised || b.promised) && daysApart(a, b) <= TOLD_LATER
    }
}

private fun sameAmount(a: Trace, b: Trace) = a.amountPaise != null && a.amountPaise == b.amountPaise && a.direction == b.direction
private fun daysApart(a: Trace, b: Trace) = abs(ChronoUnit.DAYS.between(a.date, b.date))
