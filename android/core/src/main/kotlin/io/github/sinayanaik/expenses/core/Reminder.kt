package io.github.sinayanaik.expenses.core

import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs

// Messages about money that is still to be paid: card bills, other bills, loan instalments, and autopay that is coming.
// They are kept apart from entries and never counted as spent. Whether one is paid follows from the entries, see comingUp().
// A port of js/reminders.js: change both together, then run `node tests/export-golden.mjs`.

/**
 * [kind]: card, bill, loan or autopay. [minPaise]: the least you must pay on a card. [doneAt]: you marked it as paid.
 * [sure]: false when the message says "overdue", without since when.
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
private val SOON = i("""\b(?:due|debited|deducted|charged|collected|renew|pay)\b[^.]{0,25}?\b(?:(today|tomorrow)|(?:in|within)\s+(\d{1,2})\s+days?)\b""")
private val OVERDUE = i("""\boverdue\b""")
private val YMD = js("""^(\d{4})-(\d{2})-(\d{2})$""")
private val DMY = js("""^(\d{1,2})[\/.-](\d{1,2})[\/.-](\d{2,4})$""")
private val DIGITS = js("""\d+""")
private val LETTERS = js("""[A-Za-z]{3,}""")

private fun daysBetween(a: LocalDate, b: LocalDate) = ChronoUnit.DAYS.between(a, b)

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
    return Reminder(kind, payee, if (kind == "card") null else merchantKey(payee), amount, min, day, p.bank.takeIf { kind != "bill" }, last4, raw.jsTrim(), sure)
}

/** For a message that you say is one: as much of it as can be read. */
fun draftReminder(raw: String, receivedOn: LocalDate): Reminder = readReminder(raw, receivedOn) ?: parseSms(raw, receivedOn).let { p ->
    Reminder("bill", p.merchant, p.merchantKey, p.amountPaise, null, dueDay(raw.collapseSpaces(), receivedOn)?.first?.takeIf { it >= receivedOn } ?: receivedOn, p.bank, p.last4?.takeIf { it.length == 4 }, raw.jsTrim())
}

// ---- One bill, one reminder ----

private fun Reminder.who(): String = (if (kind == "card" || kind == "loan") last4 ?: bank?.lower() else null) ?: payeeKey ?: payee?.lower() ?: ""

/** What its id is made from. Banks remind you again and again of one bill, and the shop may take two amounts on one day. */
fun reminderKey(r: Reminder): String = ":due:${r.kind}|${r.who()}|${r.dueOn}" + if (r.kind == "autopay" && r.amountPaise != null) "|${plainAmount(r.amountPaise)}" else ""

/** The one among [all] that is about the same bill, or null. Deleted ones too, so that they do not come back. */
fun sameReminder(r: Reminder, all: List<Reminder>): Reminder? {
    val key = reminderKey(r)
    return all.firstOrNull { reminderKey(it) == key }
        // One message has the number of the loan or card, the other one does not
        ?: if (r.kind == "card" || r.kind == "loan") all.firstOrNull { it.kind == r.kind && it.dueOn == r.dueOn && it.amountPaise == r.amountPaise && (it.last4 == null || r.last4 == null) } else null
}
fun alreadyAsked(r: Reminder, all: List<Reminder>): Reminder? = sameReminder(r, all)
    ?: if (r.sure) null else all.firstOrNull { it.kind == r.kind && it.who() == r.who() && abs(daysBetween(it.dueOn, r.dueOn)) <= 35 }

/** Whether a repeated message changes the amount of the one that is here. Not when you corrected it, marked it as paid or removed it. */
fun saysMore(here: Reminder, r: Reminder): Boolean {
    if (here.doneAt != null || here.deleted || r.amountPaise == null || !r.sure) return false
    if (r.amountPaise == here.amountPaise && r.minPaise == here.minPaise) return false
    val read = here.sms?.let { readReminder(it, here.dueOn) } ?: return true
    return read.amountPaise == here.amountPaise
}

// ---- What is still to be paid ------------------------------------------------------

private val EARLY = mapOf("card" to 20L, "bill" to 10L, "loan" to 7L, "autopay" to 1L)   // a payment counts from that many days before the due date, or from the message
private const val LATE = 45L                                     // and until so many days after it. Then nobody needs to be reminded
private const val TAKEN = 2L                                     // autopay that did not show up as an entry after so many days is not waited for

/** The card that has this bill, or the account that the money will be taken from. */
fun accountOf(r: Reminder, methods: List<Method>): Method? {
    if (r.kind != "card" && r.kind != "autopay") return null
    val p = ParsedSms(null, "debit", "", r.bank, if (r.kind == "card") "credit_card" else null, r.last4, false, null, null, null, emptyList(), r.sms.orEmpty())
    return matchPaymentMethod(p, methods).takeIf { !it.isNew }?.method
}

enum class DueState { OPEN, PART, PAID }

/** [leftPaise] is null when only a minimum is known. */
data class Due(val reminder: Reminder, val account: Method?, val state: DueState, val paidPaise: Long, val leftPaise: Long?, val overdue: Boolean) {
    val isOpen get() = state != DueState.PAID
    val title: String get() = if (account != null && reminder.kind == "card") account.name
        else (reminder.payee ?: if (reminder.kind == "autopay") "Autopay" else "Bill") + if (reminder.last4 != null && (reminder.kind == "card" || reminder.kind == "loan")) " ••${reminder.last4}" else ""
}

private class Near(val t: Money, val flow: Flow)

/** Reminders that matter today, the next one first. */
fun comingUp(reminders: List<Reminder>, rows: List<Money>, known: Known, today: LocalDate, zone: ZoneId): List<Due> {
    val list = reminders.filter { !it.deleted }.sortedWith(compareBy({ it.dueOn }, { it.id }))
    if (list.isEmpty()) return emptyList()
    val oldest = minOf(list.first().dueOn, today)
    val near = rows.filter { it.date >= oldest.minusDays(LATE) }.map { Near(it, flowOf(it, known)) }
    val used = mutableSetOf<String>()                            // one payment ticks off one bill
    fun from(r: Reminder) = minOf(r.createdAt?.atZone(zone)?.toLocalDate() ?: r.dueOn, r.dueOn.minusDays(EARLY[r.kind] ?: 10))
    // The next bill of a card, or of a shop, has in it what was left of this one
    fun next(r: Reminder) = if (r.kind == "card" || r.kind == "bill") list.firstOrNull { it.kind == r.kind && it.dueOn > r.dueOn && it.who() == r.who() } else null

    return list.mapNotNull { r ->
        val account = accountOf(r, known.methods)
        val total = r.amountPaise
        val days = from(r)..(next(r)?.let { from(it).minusDays(1) } ?: r.dueOn.plusDays(LATE))
        val could = near.filter { it.t.id !in used && it.t.date in days }
        val out = could.filter { it.t.direction == "debit" }
        val by: List<Near> = when {
            r.doneAt != null -> emptyList()
            r.kind == "card" -> {
                val came = if (account == null) emptyList() else could.filter { it.t.direction == "credit" && it.flow == Flow.BILL && it.t.methodId == account.id }
                val sent = out.firstOrNull { it.flow == Flow.BILL && (it.t.amountPaise == total || it.t.amountPaise == r.minPaise) }       // the bank account's side of it
                if (sent != null && sent.t.amountPaise > came.sumOf { it.t.amountPaise }) listOf(sent) else came
            }
            else -> {
                val named = out.filter { it.t.merchantKey != null && it.t.merchantKey == r.payeeKey }
                val exact = named.firstOrNull { it.t.amountPaise == total }
                    ?: out.firstOrNull { it.t.amountPaise == total && it.flow != Flow.BILL && abs(daysBetween(r.dueOn, it.t.date)) <= if (r.kind == "autopay") TAKEN else 7 }
                if (exact != null) listOf(exact) else if (r.kind == "bill") named else emptyList()
            }
        }
        by.forEach { used += it.t.id }
        val paid = by.sumOf { it.t.amountPaise }
        val state = if (r.doneAt != null || (paid > 0 && paid >= (total ?: r.minPaise ?: 0))) DueState.PAID else if (paid > 0) DueState.PART else DueState.OPEN
        Due(r, account, state, paid, if (state == DueState.PAID) 0 else total?.minus(paid), overdue = state != DueState.PAID && r.kind != "autopay" && r.dueOn < today)
            .takeIf { daysBetween(r.dueOn, today) <= (if (r.kind == "autopay") TAKEN else LATE) && (state == DueState.PAID || next(r) == null) }
    }
}
