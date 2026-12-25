package io.github.sinayanaik.expenses.core

import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs

// Messages about money that is still to be paid: card bills, other bills, loan instalments, and autopay that is coming.
// They are kept apart from entries and never counted as spent. Whether one is paid follows from the entries, see Cards.kt.
// A port of js/reminders.js: change both together, then run `node tests/export-golden.mjs`.

/**
 * [kind]: card, bill, loan or autopay. [minPaise]: the least you must pay on a card. [doneAt]: you marked it as paid.
 * [sure]: false when the message says "overdue", without since when. [methodId]: the card, when you typed the bill in; otherwise its SMS says which.
 * [billedOn]: the day a card bill was made.
 */
data class Reminder(
    val kind: String,
    val payee: String?,
    val payeeKey: String?,
    val amountPaise: Long?,
    val minPaise: Long?,
    val dueOn: LocalDate,
    val bank: String? = null,
    val last4: String? = null,
    val sms: String? = null,
    val sure: Boolean = true,
    val id: String = "",
    val doneAt: Instant? = null,
    val createdAt: Instant? = null,
    val deleted: Boolean = false,
    val methodId: String? = null,
    val billedOn: LocalDate? = null,
    /** The commitment that this is one month of: you changed or skipped it, or said that it is paid. */
    val commitmentId: String? = null,
    /** The card bill has so much that your entries do not, and you said that it can stay so. */
    val gapOkPaise: Long? = null,
)

// ---- Reading ---------------------------------------------------------------------

private fun i(pattern: String) = js(pattern, ignoreCase = true)
private fun String.lower() = lowercase(Locale.ROOT)

private const val SUM = """(?:Rs\.?|INR|₹)\s*([\d,]*\d(?:\.\d{1,2})?)"""
private val FIRST_SUM = i(SUM)
private val TOTAL = i("""\btotal[^\d]{0,30}?$SUM""")
private val MINIMUM = i("""\bmin(?:imum)?\.?\s*(?:(?:amt|amount|payment|bal|balance)\.?\s*)?(?:due|payable|payment)?\.?\s*(?:is|of|:|-|=)?\s*$SUM""")

private val ADVICE = i("""\b(?:do not|don't|dont|never)\s+(?:ever\s+)?(?:share|disclose|reveal)\b[^.]*""")
private val IF_PAID = i("""\b(?:if|in case)\b[^.]{0,30}\bpaid\b|\b(?:not|yet to be)\s+(?:yet\s+)?(?:been\s+)?(?:paid|received)\b|\balready\s+paid\b""")
private val SOMETHING_ELSE = i("""\bOTP\b|one time password|\brequest(?:ed)? money\b|\bcollect request\b|\b(?:declined|unsuccessful|failed|bounced|returned|insufficient)\b|\bcould not be\b|\bnot (?:been )?(?:processed|debited)\b""")
private val HAPPENED = i("""(?:Rs\.?|INR|₹)\s*[\d,]+(?:\.\d{1,2})?\s+(?:(?:has|have|is|was|been)\s+){0,2}(?:$DONE)\b""" +
    """|\b(?:$DONE)\s+(?:(?:by|with|for|of|via)\s+)?(?:(?:Rs\.?|INR|₹)\s*[\d,]+|[\d,]+\.\d{1,2})|\b(?:txn|transaction|purchase) of\b""")

private val TO_PAY = i("""\b(?:due|dues)\b(?!\s+to\b)|\boverdue\b|\bpayable\b|\blast date\b|\bunpaid\b|\bpay (?:by|before)\b""")
private val WILL_BE_TAKEN = i("""\b(?:will|to)\s+be\s+(?:auto[- ]?)?(?:debited|deducted|charged|collected|processed|presented|executed)\b|\bwill\s+(?:auto[- ]?)?renew|\b(?:auto[- ]?(?:pay|debit)|mandate|standing instruction)\b[^.]{0,60}\b(?:scheduled|upcoming|due)\b|\b(?:scheduled|upcoming)\b[^.]{0,60}\b(?:auto[- ]?(?:pay|debit)|mandate|payment|debit)\b""")
private val CARD_WORD = i("""\bcard\b""")
private val CARD_STATEMENT = i("""\b(?:total|min(?:imum)?)\.?\s+(?:amt|amount|due|payment|outstanding)|\bstatement\b|\bcard\s+(?:bill|dues?|outstanding)\b""")
private val CARD_DUE = i("""\bcard\b[^.]{0,60}?\b(?:bill|dues?|payment|outstanding)\b|\b(?:bill|dues?|payment|outstanding)\s+(?:of|for|on|towards|against)\s+(?:your\s+)?(?:[A-Za-z]+\s+){0,3}card\b""")
private val LOAN = i("""\b(?:EMIs?|loans?|instal?lments?)\b""")

// "05-01-27", "2027-01-05", "5 Jan", "05Jan27", "Jan 5, 2027"
private const val MONTHS = "Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec"
private const val DAY = """(\d{4}-\d{2}-\d{2}|\d{1,2}[\/.-]\d{1,2}[\/.-]\d{2,4}|\d{1,2}(?:st|nd|rd|th)?[\s-]?(?:$MONTHS)[a-z]*(?:[\s,'-]{0,2}\d{4}|[\s,'-]{0,2}\d{2}(?![\d:]))?|(?:$MONTHS)[a-z]*[\s-]\d{1,2}(?:st|nd|rd|th)?\b(?:,?\s*\d{4})?)"""
private val ANY_DAY = i("""\b$DAY""")
private val DUE_DAY = i("""\b(?:due\s*(?:date|dt|on|by)|last\s+date|payable\s+(?:by|on|before)|pay\s+by|overdue\s+since|before|by)\b[\s:.-]*(?:(?:is|on|by)\s+)?$DAY""")
// "Statement dated 15/12/2026", "generated on 15-Dec-26": when a card bill was made
private val MADE_DAY = i("""\b(?:dated|(?:statement|bill|billing)\s+(?:date|dt)|(?:generated|issued|made)\s+on|as\s+(?:on|of))\b[\s:.-]*(?:is\s+|on\s+)?$DAY""")
private val SOON = i("""\b(?:due|debited|deducted|charged|collected|renew|pay)\b[^.]{0,25}?\b(?:(today|tomorrow)|(?:in|within)\s+(\d{1,2})\s+days?)\b""")
private val OVERDUE = i("""\boverdue\b""")
private val YMD = js("""^(\d{4})-(\d{2})-(\d{2})$""")
private val DMY = js("""^(\d{1,2})[\/.-](\d{1,2})[\/.-](\d{2,4})$""")
private val DIGITS = js("""\d+""")
private val LETTERS = js("""[A-Za-z]{3,}""")

fun daysBetween(a: LocalDate, b: LocalDate) = ChronoUnit.DAYS.between(a, b)

/** A day without its year is the one nearest to when the message came. Null when there is no such day. */
private fun dayIn(text: String, receivedOn: LocalDate): LocalDate? {
    fun day(y: Int, m: Int, d: Int) = try { LocalDate.of(if (y < 100) 2000 + y else y, m, d) } catch (_: DateTimeException) { null }
    YMD.find(text)?.let { x -> return x.groupValues.drop(1).map(String::toInt).let { (y, m, d) -> day(y, m, d) } }
    DMY.find(text)?.let { x -> return x.groupValues.drop(1).map(String::toInt).let { (d, m, y) -> day(y, m, d) } }
    val month = MONTHS.lower().split('|').indexOf(LETTERS.find(text)!!.value.take(3).lower()) + 1
    val numbers = DIGITS.findAll(text).map { it.value.toInt() }.toList()
    if (numbers.size > 1) return day(numbers[1], month, numbers[0])
    return (-1..1).mapNotNull { day(receivedOn.year + it, month, numbers[0]) }.minByOrNull { abs(daysBetween(receivedOn, it)) }
}

private fun dueDay(s: String, receivedOn: LocalDate): Pair<LocalDate, Boolean>? {
    val named = DUE_DAY.find(s)
    val days = if (named != null) listOfNotNull(dayIn(named.groupValues[1], receivedOn)) else ANY_DAY.findAll(s).mapNotNull { dayIn(it.groupValues[1], receivedOn) }.toList()
    (days.firstOrNull { it >= receivedOn } ?: days.lastOrNull())?.let { return it to true }
    SOON.find(s)?.let { return receivedOn.plusDays(it.group(2)?.toLong() ?: if (it.groupValues[1].lower() == "today") 0 else 1) to true }
    return if (OVERDUE.containsMatchIn(s)) receivedOn to false else null
}

/** When the bill was made, if the message says so. "Total due as on" a day shortly before the due date is not that day. */
private fun madeDay(s: String, receivedOn: LocalDate, due: LocalDate): LocalDate? =
    MADE_DAY.find(s)?.let { dayIn(it.groupValues[1], receivedOn) }?.takeIf { it <= receivedOn && daysBetween(it, due) in 10..60 }

private fun number(m: MatchResult?): Long? = m?.let { parsePaise(it.groupValues[1].replace(",", "")) }
private val SENTENCE_ENDS = js("""[.!?]\s""")
private fun sentenceWithSum(s: String): String {
    val at = FIRST_SUM.find(s)?.range?.first ?: -1
    var start = 0
    for (m in SENTENCE_ENDS.findAll(s)) {
        if (m.range.first >= at + 4) return s.substring(start, m.range.first)
        if (m.range.first + 2 <= at) start = m.range.first + 2
    }
    return s.substring(start)
}

// ---- Whose bill it is ----

private const val END = """(?=\s+(?:on|via|from|using|by|with|is|has|was|will|due|dated|mandate|e-?mandate|auto[- ]?pay|subscription|membership|bill|UMN|ref\w*|UPI|A\/c|Rs|INR|at|of|and|please|amount)\b|\s*[.,;:(₹]|\s+-|$)"""
private const val NOT_A_PAYEE = """(?!(?:your|the|this|rs|inr|a\/c|acct|account|mandate|e-?mandate|auto[- ]?pay|upi|payment|avoid|ensure|cancel|manage|stop|know|be|pay|policy|consumer|bill|monthly|\d)\b)"""
private val TAKEN_BY = i("""\b(?:for|towards|to|merchant|biller)\s*:?\s+$NOT_A_PAYEE([A-Za-z].*?)$END""")
private const val WHAT = "bill|premium|invoice|recharge|plan|subscription|membership|policy|rent|fees?|dues?|connection|payment"
private val YOUR_BILL = i("""\b(?:your|ur)\s+([A-Za-z][A-Za-z0-9 .&'-]{1,40}?)\s+(?:$WHAT)\b""")
private val BILL_FROM = i("""\b(?:$WHAT)\s+(?:of|for|from|towards)\s+$NOT_A_PAYEE([A-Za-z].*?)$END""")
private val SAYS_FIRST = js("""^(?:dear [a-z]+[,!]?\s+)?([A-Z][A-Za-z0-9 .&'-]{1,30}?)(?:\s*:|\s+(?:bill|premium|invoice)\b)""")
private val SIGNED = js("""[-–]\s*([A-Za-z][A-Za-z .&]{1,25})\.?$""")
private val KIND_OF_BILL = i("""\b(?:postpaid|prepaid|mobile|broadband|electricity|power|gas|water|internet|landline|dth|insurance|fibre|fiber|monthly|latest|current|pending|unpaid|last|month'?s?|number)\b""")
private val NO_PAYEE = i("""^(?:your|dear|upcoming|alert|reminder|total|amount)\b""")
private val LENDER = js("""\b(?:your|for|of|from|with)\s+((?:[A-Z][A-Za-z&]*\s+){1,3}?)(?:(?:[Hh]ome|[Pp]ersonal|[Cc]ar|[Aa]uto|[Gg]old|[Bb]usiness|[Ee]ducation|[Cc]onsumer)\s+)*(?:[Ll]oan|LOAN|EMI)\b""")
private val LOAN_NUMBER = i("""\bloan\s*(?:a\/c|account|acct|no\.?|number)?[^\d]{0,12}?[x*]*(\d{3,})\b""")
private val NOT_A_BILLER = i("""@|amazon pay""")
private val TAIL = js("""[\s.,;:(-]+$""")
private val TOO_MUCH = i("""^\s*Cr\b""")

private fun tidy(name: String?): String? {
    val n = name?.collapseSpaces()?.replace(TAIL, "")?.jsTrim()
    return if (n.isNullOrEmpty()) null else brandOf(n)?.name ?: n.replaceFirstChar { it.uppercaseChar() }
}

private fun payeeOf(s: String, kind: String, p: ParsedSms): String? {
    if (kind == "card") return listOfNotNull(p.bank, "Credit Card").joinToString(" ")
    if (kind == "loan") return (p.bank ?: tidy(LENDER.find(s)?.groupValues?.get(1)) ?: tidy(SIGNED.find(s)?.groupValues?.get(1)))?.let { "$it loan" } ?: "Loan"
    val names = (if (kind == "autopay") TAKEN_BY.findAll(s).map { it.groupValues[1] }.toList() else emptyList()) +
        listOf(YOUR_BILL, BILL_FROM, SAYS_FIRST).mapNotNull { it.find(s)?.groupValues?.get(1)?.ifEmpty { null } }
    for (name in names) {
        brandOf(name)?.name?.let { return it }
        val own = name.replace(KIND_OF_BILL, " ").jsTrim()
        if (own.length > 1 && !NO_PAYEE.containsMatchIn(own)) return tidy(own)
    }
    // "Your electricity bill": what it is, when it does not say from whom
    return tidy(SIGNED.find(s)?.groupValues?.get(1)) ?: brandOf(s.replace(NOT_A_BILLER, " "))?.name ?: tidy(names.firstOrNull { KIND_OF_BILL.containsMatchIn(it) })
}

/** Null when the message does not ask for money later. */
fun readReminder(raw: String, receivedOn: LocalDate): Reminder? {
    val s = raw.collapseSpaces().replace(ADVICE, "").replace(IF_PAID, "")
    val later = WILL_BE_TAKEN.containsMatchIn(s)
    if (!(later || TO_PAY.containsMatchIn(s)) || SOMETHING_ELSE.containsMatchIn(s) || HAPPENED.containsMatchIn(s)) return null

    val least = MINIMUM.find(s)
    val rest = if (least != null) s.replaceFirst(least.value, " ") else s
    val total = TOTAL.find(rest)
    val whole = total ?: FIRST_SUM.find(rest)
    val amount = number(whole)
    val min = number(least)?.takeIf { it != 0L }
    if (amount == 0L || (amount == null && min == null)) return null
    if (whole != null && TOO_MUCH.containsMatchIn(rest.substring(whole.range.last + 1))) return null         // you paid too much
    if (least == null && total == null && PROMOTION.containsMatchIn(sentenceWithSum(s))) return null

    val (day, sure) = dueDay(s, receivedOn) ?: return null
    if (daysBetween(receivedOn, day) !in -60..120) return null

    val kind = when {
        CARD_WORD.containsMatchIn(s) && (CARD_STATEMENT.containsMatchIn(s) || (!later && CARD_DUE.containsMatchIn(s))) -> "card"
        LOAN.containsMatchIn(s) -> "loan"
        later -> "autopay"
        else -> "bill"
    }
    val p = parseSms(raw, receivedOn)
    val payee = payeeOf(s, kind, p)
    val last4 = when (kind) { "bill" -> null; "loan" -> LOAN_NUMBER.find(s)?.groupValues?.get(1)?.takeLast(4); else -> p.last4?.takeIf { it.length == 4 } }
    return Reminder(kind, payee, if (kind == "card") null else merchantKey(payee), amount, min, day, p.bank.takeIf { kind != "bill" }, last4, raw.jsTrim(), sure,
        billedOn = if (kind == "card") madeDay(s, receivedOn, day) else null)
}

/** For a message that you say is one: as much of it as can be read. */
fun draftReminder(raw: String, receivedOn: LocalDate): Reminder = readReminder(raw, receivedOn) ?: parseSms(raw, receivedOn).let { p ->
    Reminder("bill", p.merchant, p.merchantKey, p.amountPaise, null, dueDay(raw.collapseSpaces(), receivedOn)?.first?.takeIf { it >= receivedOn } ?: receivedOn, p.bank, p.last4?.takeIf { it.length == 4 }, raw.jsTrim())
}

// ---- One bill, one reminder ----

internal fun Reminder.who(): String = (if (kind == "card" || kind == "loan") last4 ?: methodId ?: bank?.lower() else null) ?: payeeKey ?: payee?.lower() ?: ""

/** What its id is made from. Banks remind you again and again of one bill, and the shop may take two amounts on one day. */
fun reminderKey(r: Reminder): String = ":due:${r.kind}|${r.who()}|${r.dueOn}" + if (r.kind == "autopay" && r.amountPaise != null) "|${plainAmount(r.amountPaise)}" else ""

/** The one among [all] that is about the same bill, or null. Deleted ones too, so that they do not come back. */
fun sameReminder(r: Reminder, all: List<Reminder>): Reminder? {
    val key = reminderKey(r)
    return all.firstOrNull { reminderKey(it) == key }
        // One message has the number of the loan or card, the other one does not
        ?: if (r.kind == "card" || r.kind == "loan") all.firstOrNull { it.kind == r.kind && it.dueOn == r.dueOn && it.amountPaise == r.amountPaise && (it.last4 == null || r.last4 == null) } else null
}
/** A card has one bill a month. So one that is due a few days earlier or later is the same one: you typed it in, and then its SMS came. */
internal const val SAME_BILL = 10L
fun alreadyAsked(r: Reminder, all: List<Reminder>, methods: List<Method> = emptyList()): Reminder? {
    fun apart(o: Reminder) = abs(daysBetween(o.dueOn, r.dueOn))
    sameReminder(r, all)?.let { return it }
    if (!r.sure) all.firstOrNull { it.kind == r.kind && it.who() == r.who() && apart(it) <= 35 }?.let { return it }
    if (r.kind != "card") return null
    val card = accountOf(r, methods)?.id
    return all.firstOrNull { it.kind == "card" && !it.deleted && apart(it) <= SAME_BILL && (it.who() == r.who() || card != null && accountOf(it, methods)?.id == card) }
}

/** The one that is here, with what a repeated message changes in it. Null when that is nothing: also when you corrected it, marked it as paid or removed it. */
fun newerWords(here: Reminder, r: Reminder): Reminder? {
    if (here.doneAt != null || here.deleted || r.amountPaise == null || !r.sure) return null
    // The bank knows better than what you typed: also when it is due
    val due = if (here.sms == null && r.kind == "card" && abs(daysBetween(here.dueOn, r.dueOn)) <= SAME_BILL) r.dueOn else here.dueOn
    val next = here.copy(amountPaise = r.amountPaise, minPaise = r.minPaise ?: here.minPaise, billedOn = here.billedOn ?: r.billedOn, dueOn = due)
    if (next == here) return null
    val read = here.sms?.let { readReminder(it, here.dueOn) }
    return if (read != null && read.amountPaise != here.amountPaise) null else next.copy(sms = r.sms)
}

// ---- Whose it is, on your side ----

/** The card that has this bill, or the account that the money will be taken from. */
fun accountOf(r: Reminder, methods: List<Method>): Method? {
    if (r.kind != "card" && r.kind != "autopay") return null
    r.methodId?.let { id -> methods.firstOrNull { it.id == id && !it.deleted } }?.let { return it }
    val p = ParsedSms(null, "debit", "", r.bank, if (r.kind == "card") "credit_card" else null, r.last4, false, null, null, null, emptyList(), r.sms.orEmpty())
    return matchPaymentMethod(p, methods).takeIf { !it.isNew }?.method
}
