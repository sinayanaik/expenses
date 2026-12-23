package io.github.sinayanaik.expenses.core

import java.time.LocalDate

// Decides whether an SMS that just arrived is worth a notification. The parser alone is not enough: it reads what you
// chose to paste, while this sees every message, most of which are not payments.

sealed interface SmsVerdict {
    data class Transaction(val sms: ParsedSms) : SmsVerdict
    /** Asks for money later: it goes under "Coming up", without a notification. */
    data class Later(val reminder: Reminder) : SmsVerdict
    /** [couldBePayment]: a business sent it and it names an amount, so it is worth a look when a payment is missing. */
    data class Ignored(val reason: String, val couldBePayment: Boolean = true) : SmsVerdict
}

private fun i(pattern: String) = js(pattern, ignoreCase = true)

// "Never share your OTP" at the end of a real payment alert must not make it look like an OTP message
private val SAFETY_ADVICE = i("""\b(?:do not|don't|dont|never)\s+(?:ever\s+)?(?:share|disclose|reveal)\b[^.]*""")

private val NOT_COMPLETED = i("""\b(?:declined|unsuccessful|insufficient|could not be|not (?:been )?(?:processed|completed|debited)|will be (?:auto[- ]?)?(?:debited|credited|deducted|charged)|to be debited|scheduled|has failed|is failed|failed due)\b""")
private val MONEY_BACK = i("""\b(?:reversed|reversal|refund(?:ed)?)\b""")

internal val PROMOTION = i("""\b(?:get|win|earn|avail|enjoy|up ?to|flat|pre-?approved|eligible|apply now|hurry|last chance|limited period|coupon|voucher|discount|\d+% off)\b""")

// "Rs.500 debited", "Rs 500 has been credited", "debited by Rs.500", "Sent Rs.250"
internal const val DONE = "spent|debited|credited|paid|sent|received|withdrawn|deducted|transferred|charged|refunded|reversed|deposited"
private const val SUM = """(?:Rs\.?|INR|₹)\s*[\d,]+(?:\.\d{1,2})?"""
private val COMPLETED = i("""$SUM\s+(?:(?:has|have|is|was|been)\s+){0,2}(?:$DONE)\b|\b(?:$DONE)\s+(?:(?:by|with|for|of|via)\s+)?(?:$SUM|[\d,]+\.\d{1,2})""")

private val AMOUNT_START = i("""(?:Rs\.?|INR|₹)\s*[\d,]*\d""")
private val SENTENCE_END = js("""[.!?]\s""")

fun checkSms(sender: String?, body: String, receivedOn: LocalDate = LocalDate.now()): SmsVerdict {
    fun ignored(reason: String) = SmsVerdict.Ignored(reason)

    if (!looksLikeBusiness(sender)) return SmsVerdict.Ignored("Sent from a phone number, not a business", couldBePayment = false)
    val sms = parseSms(body, receivedOn)
    if (sms.amountPaise == null || sms.amountPaise == 0L) return SmsVerdict.Ignored("No amount", couldBePayment = false)

    readReminder(body, receivedOn)?.let { return SmsVerdict.Later(it) }

    val s = body.collapseSpaces()
    if (looksLikeAlert(s.replace(SAFETY_ADVICE, ""))) return ignored("An OTP, request or statement")
    if (NOT_COMPLETED.containsMatchIn(s) && !MONEY_BACK.containsMatchIn(s)) return ignored("The payment did not happen, or not yet")
    if (!DEBIT_WORDS.containsMatchIn(s) && !CREDIT_WORDS.containsMatchIn(s)) return ignored("Says nothing about money moving")
    if (PROMOTION.containsMatchIn(sentenceWithAmount(s))) return ignored("Looks like an offer")

    // A card or account number, or a reference, is what real alerts carry. Without one, the wording has to be clear.
    val traceable = sms.last4 != null || sms.ref != null
    val namesAnAccount = sms.bank != null || sms.viaUpi || i("""\bwallet\b""").containsMatchIn(s)
    if (!traceable && !(namesAnAccount && COMPLETED.containsMatchIn(s))) return ignored("No card, account or reference")
    return SmsVerdict.Transaction(sms)
}

// Indian banks send as "VM-HDFCBK" or "JD-SBIINB-S" (or a short code). Promotions end in "-P". People have phone numbers.
internal fun looksLikeBusiness(sender: String?): Boolean {
    val from = sender?.trim().orEmpty()
    if (from.isEmpty()) return false
    if (from.any { it.isLetter() }) return !from.endsWith("-P", ignoreCase = true)
    return from.count { it.isDigit() } <= 8 && !from.startsWith("+")
}

private fun sentenceWithAmount(s: String): String {
    val at = AMOUNT_START.find(s)?.range ?: return s
    val start = SENTENCE_END.findAll(s.substring(0, at.first)).lastOrNull()?.range?.last?.plus(1) ?: 0
    val end = SENTENCE_END.find(s, at.last)?.range?.first ?: s.length
    return s.substring(start, end)
}
