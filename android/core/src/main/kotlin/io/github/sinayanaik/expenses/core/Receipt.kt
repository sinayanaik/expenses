package io.github.sinayanaik.expenses.core

import java.time.LocalDate
import kotlin.math.abs

// The receipt that a UPI app shares as an image: lines of text and where they stand -> what was paid.
// Banks need not send an SMS for payments up to ₹500, so for many small ones this is all there is.
// asMessage() then writes it as an SMS, so that everything after it, here and in the web app, needs to know nothing of images.

/** One line of text in an image, in pixels. */
data class TextLine(val text: String, val left: Int, val top: Int, val right: Int, val bottom: Int) {
    internal val height get() = bottom - top
    internal val middle get() = (top + bottom) / 2
}

data class Receipt(
    val amountPaise: Long?,
    val direction: String,
    val payee: String?,
    val date: LocalDate?,
    val ref: String?,                       // the UTR, which the bank's SMS has too
    val account: String?,                   // the last digits that are shown of your card or account, often only two
    val note: String?,
    /** What to look at before saving, or null when everything was clear. */
    val doubt: String?,
)

sealed interface ReceiptVerdict {
    data class Paid(val receipt: Receipt) : ReceiptVerdict
    /** Nothing to add. [reason] is shown. */
    data class No(val reason: String) : ReceiptVerdict
}

// ---- Reading -----------------------------------------------------------------------------

private fun i(pattern: String) = js(pattern, ignoreCase = true)

private val TO = i("""^(?:paid|sent|transferred|payment|transfer|money sent) to:?$""")
private val FROM = i("""^(?:(?:money |payment )?received|payment) from:?$""")
private val NOT_DONE = i("""^(?:(?:transaction|payment|transfer|request)\s+(?:has\s+|is\s+)?)?(failed|declined|unsuccessful|cancelled|canceled|expired|pending|processing|in progress)\b""")
private val ACCOUNT = i("""^(?:debited from|credited to|deposited to):?$""")
private val MESSAGE = i("""^(?:message|note|remarks?):?$""")
private val HEADING = i("""^(?:(?:payment|transfer|transaction|bill) details|(?:\w+ )?transaction id|(?:upi )?ref(?:erence)?\b.*|utr\b.*|powered by|banking name\b.*)$""")
private val ADDRESS = i("""\S+@\S+|^\+?[\dx*]{2}[\s-]?[\dx*\s]{10,12}$""")            // name@bank, or a phone number

/** Lines of text in any order, as the reader found them. */
fun readReceipt(lines: List<TextLine>): ReceiptVerdict {
    val all = lines.map { it.copy(text = it.text.collapseSpaces()) }.filter { it.text.isNotEmpty() }.sortedWith(compareBy({ it.top }, { it.left }))
    val who = all.firstOrNull { TO.containsMatchIn(it.text) || FROM.containsMatchIn(it.text) } ?: return ReceiptVerdict.No("There is no payment receipt in this image")
    all.filter { it.top < who.top }.firstNotNullOfOrNull { NOT_DONE.find(it.text) }?.let { return ReceiptVerdict.No("Not added: this payment is ${it.groupValues[1].lowercase()}") }

    fun isHeading(l: TextLine) = listOf(TO, FROM, ACCOUNT, MESSAGE, HEADING).any { it.containsMatchIn(l.text) }
    fun under(heading: TextLine?) = if (heading == null) emptyList() else all.filter { it.top > heading.middle }.takeWhile { !isHeading(it) }
    fun find(what: Regex) = all.firstOrNull { it.top > who.top && what.containsMatchIn(it.text) }

    val payee = under(who)
    val paidWith = under(find(ACCOUNT))
    val amount = amountOf((payee + paidWith).filter { it.left > all.maxOf { l -> l.right } / 2 })
    val text = all.joinToString("\n") { it.text }
    val printed = printedDate(all.filter { it.top < who.top })
    val inNumber = dateInNumber(text)
    val doubts = listOfNotNull(amount.doubt, "The date could also be ${inNumber?.let(::dayMonth)}.".takeIf { printed != null && inNumber != null && printed != inNumber })
    val ref = numberOf(text)
    if (amount.paise == null && ref == null) return ReceiptVerdict.No("There is no payment receipt in this image")
    return ReceiptVerdict.Paid(Receipt(
        amountPaise = amount.paise,
        direction = if (FROM.containsMatchIn(who.text)) "credit" else "debit",
        payee = nameIn(payee),
        date = printed ?: inNumber,
        ref = ref,
        account = paidWith.firstNotNullOfOrNull { MASKED.find(it.text) }?.groupValues?.get(1),
        note = under(find(MESSAGE)).joinToString(" ") { it.text }.ifEmpty { null },
        doubt = doubts.joinToString(" ").ifEmpty { null },
    ))
}

/** The lines of the name start below each other, and at the UPI address when there is one. Beside them is a picture, at times with initials. */
private fun nameIn(block: List<TextLine>): String? {
    val names = block.filter { !LOOKS_LIKE_AMOUNT.containsMatchIn(it.text) && !ADDRESS.containsMatchIn(it.text) }
    val start = (block.firstOrNull { ADDRESS.containsMatchIn(it.text) } ?: names.maxByOrNull { it.right - it.left } ?: return null).left
    return names.filter { abs(it.left - start) < it.height }.joinToString(" ") { it.text }.ifEmpty { null }
}

private val LOOKS_LIKE_AMOUNT = i("""^(?:₹|Rs\.?|INR)?\s*[\d,]*\d(?:\.\d{1,2})?$""")
private val MASKED = i("""[x*•]{2,}\s*(\d{2,6})$""")

// "UTR: 612345678901". The bank's SMS has the same number.
private val UTR = i("""\b(?:UTR|UPI (?:transaction id|ref(?:erence)?(?: (?:no|number|id))?))\W{0,3}(\d{12})\b""")
private fun numberOf(text: String) = UTR.find(text)?.groupValues?.get(1)

private val PRINTED = i("""\b(\d{1,2})\s*([a-z]{3})[a-z]*,?\s*(20\d{2})\b""")
private val MONTH_NAMES = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
private fun day(year: Int, month: Int, day: Int) = runCatching { LocalDate.of(year, month, day) }.getOrNull()
private fun printedDate(lines: List<TextLine>) = lines.firstNotNullOfOrNull { l ->
    PRINTED.find(l.text)?.destructured?.let { (d, m, y) -> day(y.toInt(), MONTH_NAMES.indexOf(m.lowercase()) + 1, d.toInt()) }
}
/** PhonePe's own number starts with the day and time: T2611141912… is 14 November 2026, 19:12. */
private val PHONEPE = js("""\bT(\d{2})(\d{2})(\d{2})\d{12,}\b""")
private fun dateInNumber(text: String) = PHONEPE.find(text)?.destructured?.let { (y, m, d) -> day(2000 + y.toInt(), m.toInt(), d.toInt()) }
private fun dayMonth(d: LocalDate) = "${d.dayOfMonth} ${MONTH_NAMES[d.monthValue - 1].replaceFirstChar { it.uppercase() }} ${d.year}"

private class Amount(val paise: Long?, val doubt: String?)

private fun amountOf(lines: List<TextLine>): Amount {
    val read = lines.filter { LOOKS_LIKE_AMOUNT.containsMatchIn(it.text) }.mapNotNull { parsePaise(it.text) }
    return Amount(read.firstOrNull(), null)
}

// ---- As an SMS ---------------------------------------------------------------------------

private val CARDS = mapOf("credit_card" to "Credit Card", "debit_card" to "Debit Card")

/** Your card or account that the receipt means: the only one whose number ends in the digits it shows. */
fun Receipt.methodAmong(methods: List<Method>): Method? = account?.let { end ->
    methods.filter { !it.deleted && !it.archived && it.last4?.let { own -> own.endsWith(end) || end.endsWith(own) } == true }.singleOrNull()
}

/**
 * "Rs.130.00 paid to TEST STORE on 14-11-2026 from SBI Credit Card ending 1046. UPI Ref 612345678901."
 * Never the note: its words could be taken for a bill or a refund. That goes [Beside] it.
 */
fun Receipt.asMessage(methods: List<Method>, receivedOn: LocalDate): String {
    val credit = direction == "credit"
    val mine = methodAmong(methods)?.let { m ->
        val number = CARDS[m.type]?.let { "$it ending ${m.last4}" } ?: "A/c XX${m.last4}"
        " ${if (credit) "in" else "from"} ${listOfNotNull(m.bank, number).joinToString(" ")}"
    }.orEmpty()
    val on = (date ?: receivedOn).let { "%02d-%02d-%d".format(it.dayOfMonth, it.monthValue, it.year) }
    val sum = amountPaise?.let { "Rs.${plainAmount(it)} " }.orEmpty()
    return "$sum${if (credit) "received from" else "paid to"} ${payee ?: "someone"} on $on$mine. UPI${ref?.let { " Ref $it" }.orEmpty()}."
}

private val AS_WRITTEN = js("""^(?:Rs\.\S+ )?(?:paid to|received from) .+ on \d\d-\d\d-\d{4}\b.*\. UPI(?: Ref \S+)?\.$""")
/** Whether [asMessage] wrote this, rather than a bank. */
fun isReceipt(raw: String) = AS_WRITTEN.containsMatchIn(raw)

private val RECEIVED = js("""^(?:Rs\.\S+ )?received from """)

/** What a receipt says beside its line: the whole name, which the parser would cut at "Mr." or "via", the note and any doubt. */
data class Beside(val payee: String, val note: String?, val doubt: String?) {
    /** The parser guesses from words. Here it is known what they are, also when a shop is called "Statement Salon". */
    internal fun correct(p: ParsedSms): ParsedSms {
        val name = brandOf(payee)?.name ?: payee.ifBlank { null }
        return p.copy(
            merchant = name, merchantKey = merchantKey(name),
            direction = if (RECEIVED.containsMatchIn(p.raw)) "credit" else "debit",
            bank = p.bank.takeIf { p.last4 != null },
            warnings = emptyList(),
        )
    }
}

fun Receipt.beside() = Beside(payee.orEmpty(), note, doubt)
