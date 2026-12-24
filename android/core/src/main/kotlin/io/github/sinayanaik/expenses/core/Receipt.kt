package io.github.sinayanaik.expenses.core

import java.time.LocalDate
import kotlin.math.abs

// The receipt that a UPI app shares as an image: lines of text and where they stand -> what was paid.
// Banks need not send an SMS for payments up to ₹500, so for many small ones this is all there is.
// asMessage() then writes it as an SMS, so that everything after it, here and in the web app, needs to know nothing of images.

/** One line of text in an image, in pixels. The [shapes] are only looked for where it could be an amount. */
data class TextLine(
    val text: String, val left: Int, val top: Int, val right: Int, val bottom: Int, val signs: List<Sign> = emptyList(), val shapes: List<Shape> = emptyList(),
) {
    internal val height get() = bottom - top
    internal val middle get() = (top + bottom) / 2
}

/** The text in an image that is [width] pixels wide. The lines can come in any order. */
data class ImageText(val width: Int, val lines: List<TextLine>)

/** One letter or digit of a line, and how sure the reader is of it, from 0 to 1. */
data class Sign(val text: String, val left: Int, val right: Int, val sure: Float)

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
private val STILL_OPEN = i("""pending|processing|in progress""")
private val ACCOUNT = i("""^(?:debited from|credited to|deposited to):?$""")
private val MESSAGE = i("""^(?:message|note|remarks?):?$""")
private val HEADING = i("""^(?:\S{1,2} )?(?:(?:payment|transfer|transaction|bill) details|(?:\w+ )?transaction id|(?:upi )?ref(?:erence)?\b.*|utr\b.*|powered by|banking name\b.*)$""")
private val ADDRESS = i("""\S+@\S+|^\+?[\dx*]{2}[\s-]?[\dx*\s]{10,12}$""")            // name@bank, or a phone number

private const val NO_RECEIPT = "There is no payment receipt in this image"
/** Why a payment with this [status] is not added, or null when nothing speaks against it. */
private fun notDone(status: String) = NOT_DONE.find(status)?.let { if (STILL_OPEN.containsMatchIn(it.value)) "Not added: this payment is not done yet" else "Not added: this payment did not go through" }

private fun cleaned(image: ImageText) = image.lines.map { it.copy(text = it.text.collapseSpaces()) }.filter { it.text.isNotEmpty() }.sortedWith(compareBy({ it.top }, { it.left }))
private fun isWho(l: TextLine) = TO.containsMatchIn(l.text) || FROM.containsMatchIn(l.text)

fun readReceipt(image: ImageText): ReceiptVerdict {
    val all = cleaned(image)
    return phonePe(all, image.width) ?: googlePay(rowsOf(all))
}

/** What belongs to a receipt is found by its words and by what stands above and below it: the images differ in size and in what is around them. */
private fun phonePe(all: List<TextLine>, width: Int): ReceiptVerdict? {
    val who = all.firstOrNull(::isWho) ?: return null
    all.filter { it.top < who.top }.firstNotNullOfOrNull { notDone(it.text) }?.let { return ReceiptVerdict.No(it) }

    fun isHeading(l: TextLine) = listOf(TO, FROM, ACCOUNT, MESSAGE, HEADING).any { it.containsMatchIn(l.text) }
    fun under(heading: TextLine?) = if (heading == null) emptyList() else all.filter { it.top > heading.middle }.takeWhile { !isHeading(it) }
    fun find(what: Regex) = all.firstOrNull { it.top > who.top && what.containsMatchIn(it.text) }

    val payee = under(who)
    val paidWith = under(find(ACCOUNT))
    fun isRight(l: TextLine) = l.left > width * 0.6
    val amount = amountOf((payee + paidWith).filter { isRight(it) && LOOKS_LIKE_AMOUNT.containsMatchIn(it.text) }.map(::reading))
    val text = all.joinToString("\n") { it.text }
    val printed = all.filter { it.top < who.top }.firstNotNullOfOrNull { dateIn(it.text) }
    val inNumber = dateInNumber(text)
    val doubts = listOfNotNull(amount.doubt, "The date could also be ${inNumber?.let(::dayMonth)}.".takeIf { printed != null && inNumber != null && printed != inNumber }, NO_DATE.takeIf { printed == null && inNumber == null })
    val ref = numberOf(text)
    if (amount.paise == null && ref == null) return ReceiptVerdict.No(NO_RECEIPT)
    return ReceiptVerdict.Paid(Receipt(
        amountPaise = amount.paise,
        direction = if (FROM.containsMatchIn(who.text)) "credit" else "debit",
        payee = nameIn(payee),
        date = printed ?: inNumber,
        ref = ref,
        account = accountIn(paidWith.filterNot(::isRight)),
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

/** With whatever the ₹ was taken for, but never "XX46": that is the end of your account number, and the reader can break it in two. */
private val LOOKS_LIKE_AMOUNT = i("""^[^\dx*•]{0,3}\d[\d,]*(?:\.\d{1,3})?$""")
private val MASKED = i("""[x*•]{2,}(\d{2,6})$""")
/** The end of "412345XXXXXXXX46", which can come as "412345XXXXXXX" and "X46". */
private fun accountIn(block: List<TextLine>) = block.firstNotNullOfOrNull { l ->
    MASKED.find(block.filter { abs(it.middle - l.middle) < l.height / 2 }.sortedBy { it.left }.joinToString("") { it.text }.replace(" ", ""))
}?.groupValues?.get(1)

// "UTR: 612345678901". The bank's SMS has the same number.
private val UTR = i("""\b(?:UTR|UP[il1|] (?:transaction [il1|]d|ref(?:erence)?(?: (?:no|number|[il1|]d))?))\W{0,3}(\d{12})\b""")
private fun numberOf(text: String) = UTR.find(text)?.groupValues?.get(1)

private val PRINTED = i("""\b(\d{1,2})\s*([a-z]{3})[a-z]*,?\s*(20\d{2})\b""")
private val MONTH_NAMES = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
private fun day(year: Int, month: Int, day: Int) = runCatching { LocalDate.of(year, month, day) }.getOrNull()
private val MONTH_FIRST = i("""\b([a-z]{3})[a-z]*\.?\s*(\d{1,2}),?\s*(20\d{2})\b""")
private fun dateIn(text: String): LocalDate? {
    fun date(d: String, m: String, y: String) = day(y.toInt(), MONTH_NAMES.indexOf(m.lowercase()) + 1, d.toInt())
    return PRINTED.find(text)?.destructured?.let { (d, m, y) -> date(d, m, y) } ?: MONTH_FIRST.find(text)?.destructured?.let { (m, d, y) -> date(d, m, y) }
}
private const val NO_DATE = "The date could not be read, so it says today."
/** PhonePe's own number starts with the day and time: T2611141912… is 14 November 2026, 19:12. */
private val PHONEPE = js("""\bT(\d{2})(\d{2})(\d{2})\d{12,}\b""")
private fun dateInNumber(text: String) = PHONEPE.find(text)?.destructured?.let { (y, m, d) -> day(2000 + y.toInt(), m.toInt(), d.toInt()) }
private fun dayMonth(d: LocalDate) = "${d.dayOfMonth} ${MONTH_NAMES[d.monthValue - 1].replaceFirstChar { it.uppercase() }} ${d.year}"

// ---- Google Pay --------------------------------------------------------------------------

private val HEADER = i("""^(fr[o0](?:m|rn)|t[o0])(?:\s+([^\s:].*))?$""")              // "From Asha Rao", at the top
private val PARTY = i("""^(fr[o0](?:m|rn)|t[o0])\s?[:;.]\s?(.+)$""")                  // "From: ASHA RAO (Union Bank of India)", in the box
private val BANK = i("""\s*\([^()]*\)?$""")
private val WENT_THROUGH = i("""^\S{0,3}\s?(?:c\w{2,3}pleted|success(?:ful)?)\W*$""")
private val ICON = i("""^(?:[^a-z\d]{1,3}|\S{1,2}\s)""")                              // the tick or cross beside the status, as a letter or two
private val GOOGLE_ID = i("""\bgoogle transaction [il1|]d\b""")
private val UPI_ID = i("""\bUP[il1|] (?:transaction|ref)""")
private val PHONE = i("""^\W{0,2}\+|^\S{0,2}\s?91\D.*\d{4}$""")                      // "+91 ••••• •3456": the dots can be read as anything
private val TWO_LETTERS = i("""[a-z]{2}""")
private val NUMBER = i("""^\D{0,3}\d[\d.,\s]*$""")
private val ENDS_IN = i("""\D(\d{4})(?:\s\D{1,2})?$""")                              // "HDFC Bank 4321", at times with an arrow after it
private val ONLY_UPI = i("""^(\d{12})(?:\s\D{1,2})?$""")
private const val LARGE = 1.5

/** Pieces that stand beside each other, as one line. */
private fun rowsOf(lines: List<TextLine>): List<TextLine> {
    val rows = mutableListOf<MutableList<TextLine>>()
    for (l in lines) (rows.firstOrNull { row -> row.all { abs(it.middle - l.middle) < minOf(it.height, l.height) / 2 } } ?: mutableListOf<TextLine>().also(rows::add)).add(l)
    return rows.map { row ->
        val pieces = row.sortedBy { it.left }
        pieces.singleOrNull() ?: TextLine(pieces.joinToString(" ") { it.text }, pieces.first().left, pieces.minOf { it.top }, pieces.maxOf { it.right }, pieces.maxOf { it.bottom },
            pieces.flatMap { it.signs }, pieces.last().shapes)
    }
}

private fun isId(l: TextLine) = UPI_ID.containsMatchIn(l.text) || GOOGLE_ID.containsMatchIn(l.text)
/** Why it is not added, when this line says that the payment is not done. */
private fun reason(l: TextLine) = notDone(l.text.replace(ICON, "")) ?: notDone(l.text)
private fun isContact(text: String) = PHONE.containsMatchIn(text) || ADDRESS.containsMatchIn(text) || !TWO_LETTERS.containsMatchIn(text)

/**
 * From the top: "To Asha Rao", a phone number or UPI address, the amount in large digits, your note, "Completed", the date.
 * Then a box with your bank, the UPI number, both names and Google's own number. What is not there is at -1.
 */
private class GooglePay(val rows: List<TextLine>) {
    private val ids = rows.indexOfFirst(::isId).let { if (it < 0) rows.size else it }
    val start = rows.take(ids).indexOfFirst { HEADER.containsMatchIn(it.text) }
    /** Between the name and the box. Your note can say "Pending rent" or name a date, but the last of each is the real one. */
    val upper = if (start < 0) emptyList() else rows.subList(start + 1, ids)
    val dateAt = upper.indexOfLast { dateIn(it.text) != null }
    val statusAt = (if (dateAt < 0) upper else upper.take(dateAt)).indexOfLast { WENT_THROUGH.containsMatchIn(it.text) || reason(it) != null }
    /** Between the name and the status. */
    val top = if (statusAt >= 0) upper.take(statusAt) else if (dateAt >= 0) upper.take(dateAt) else upper
    val sumAt = top.indices.filter { NUMBER.containsMatchIn(top[it].text) && !PHONE.containsMatchIn(top[it].text) && top[it].height > rows[start].height * LARGE }.maxByOrNull { top[it].height } ?: -1
}

/**
 * The rows of pixels where the amount of a Google Pay receipt must be, when it was not read, or not for sure. The reader does
 * not see a single large digit that stands alone, but it does when it is shown again in another way.
 */
fun missedAmount(image: ImageText): IntRange? {
    val all = cleaned(image)
    if (all.any(::isWho)) return null
    val p = GooglePay(rowsOf(all))
    if (p.start < 0 || p.statusAt < 0 && p.dateAt < 0) return null
    val sum = p.top.getOrNull(p.sumAt)
    if (sum != null && numberFrom(sum.signs, sum.shapes) != null) return null
    val around = (listOf(p.rows[p.start]) + p.top + p.upper[p.top.size]).filter { it !== sum }
    val (above, below) = around.zipWithNext().maxBy { (a, b) -> b.top - a.bottom }
    return (above.bottom until below.top).takeIf { it.count() > p.rows[p.start].height * LARGE }
}

private fun googlePay(rows: List<TextLine>): ReceiptVerdict {
    val p = GooglePay(rows)
    val isGoogles = rows.any { GOOGLE_ID.containsMatchIn(it.text) }
    if (p.start < 0) return ReceiptVerdict.No(if (isGoogles) "The top of this receipt is missing. Share the whole image" else NO_RECEIPT)
    val (way, header) = HEADER.find(rows[p.start].text)!!.destructured
    p.upper.getOrNull(p.statusAt)?.let(::reason)?.let { return ReceiptVerdict.No(it) }
    val amount = amountOf(listOfNotNull(p.top.getOrNull(p.sumAt)).map { l -> reading(l).let { if (l.shapes.isEmpty() || it.counted) it else Reading(it.number, clear = false) } })

    val below = rows.drop(p.start + 2 + maxOf(p.dateAt, p.statusAt, p.sumAt))
    val box = below.dropWhile { l -> PARTY.find(l.text)?.groupValues?.get(1)?.startsWith(way.take(1), ignoreCase = true) != true }
    fun inBox() = box.withIndex().takeWhile { (n, l) -> n == 0 || !(isId(l) || PARTY.containsMatchIn(l.text) || isContact(l.text) || "Google Pay" in l.text) }
        .joinToString(" ") { (n, l) -> if (n == 0) PARTY.find(l.text)!!.groupValues[2] else l.text }.replace(BANK, "")
    val wrapped = (if (p.sumAt < 0) p.top else p.top.take(p.sumAt)).takeWhile { !isContact(it.text) && !HEADING.containsMatchIn(it.text) }.map { it.text }
    val payee = if (header.isEmpty() || isContact(header)) inBox().ifEmpty { header } else (listOf(header) + wrapped).joinToString(" ")

    val date = p.upper.getOrNull(p.dateAt)?.let { dateIn(it.text) }
    val ref = numberOf(rows.joinToString("\n") { it.text }) ?: below.firstNotNullOfOrNull { ONLY_UPI.find(it.text) }?.groupValues?.get(1)
    if (ref == null && !isGoogles && (p.statusAt < 0 || date == null) || ref == null && amount.paise == null) return ReceiptVerdict.No(NO_RECEIPT)
    return ReceiptVerdict.Paid(Receipt(
        amountPaise = amount.paise,
        direction = if (way.startsWith("f", ignoreCase = true)) "credit" else "debit",
        payee = payee.ifEmpty { null },
        date = date,
        ref = ref,
        account = below.takeWhile { !isId(it) && !PARTY.containsMatchIn(it.text) }.filter { TWO_LETTERS.containsMatchIn(it.text) && !PHONE.containsMatchIn(it.text) }.firstNotNullOfOrNull { ENDS_IN.find(it.text) }?.groupValues?.get(1),
        note = if (p.sumAt < 0 || p.statusAt < 0 && p.dateAt < 0) null else p.top.drop(p.sumAt + 1).filter { l -> l.text.count { it.isLetterOrDigit() } > 1 }.joinToString(" ") { it.text }.ifEmpty { null },
        doubt = listOfNotNull(amount.doubt, "Check that this payment was completed.".takeIf { p.statusAt < 0 }, NO_DATE.takeIf { date == null }).joinToString(" ").ifEmpty { null },
    ))
}

// ---- The amount --------------------------------------------------------------------------

private class Amount(val paise: Long?, val doubt: String?)

/** [clear]: it is known where the ₹ ends and the number starts. [counted]: the shapes in the image say so. */
private class Reading(val number: String, val clear: Boolean, val counted: Boolean = false) { val paise = paiseIn(number) }

internal const val NOT_THAT_DIGIT = 0.3f
private const val TWO_SIGNS = 0.8

/**
 * The reader does not know the ₹. It leaves it out, or takes it for a letter or a digit: ₹27 becomes "727", and that can
 * happen to both amounts on a receipt. What gives it away, measured on receipts:
 *  - left out, the box of the first digit covers both: at least 0.85 times as wide as the line is high, with a comma in it.
 *    The sign alone is 0.65 at most.
 *  - taken for something else, it is very unsure of that: 0.09 to 0.17. Of real digits it is at least 0.4 sure, but it can be less
 *    of one that covers both. So the box comes first.
 * Surer than both is to count the shapes in the image, see [numberFrom]. That needs shapes that do not touch each other.
 */
private fun reading(line: TextLine): Reading {
    numberFrom(line.signs, line.shapes)?.let { return Reading(it, clear = true, counted = true) }
    val signs = line.signs.dropWhile { s -> s.text.none { it.isDigit() } }
    val first = signs.firstOrNull() ?: return line.text.dropWhile { !it.isDigit() }.let { Reading(it, clear = it != line.text) }
    val coversBoth = first.right - first.left > line.height * TWO_SIGNS
    val isSign = !coversBoth && first.sure < NOT_THAT_DIGIT
    val number = if (isSign) signs.drop(1) else signs
    val found = coversBoth || isSign || signs.size < line.signs.size
    return Reading(number.joinToString("") { it.text }, found && number.drop(if (coversBoth) 1 else 0).all { it.sure >= NOT_THAT_DIGIT })
}

/** "1,250" or "1,00,000", also when a comma was taken for a point. */
private fun paiseIn(number: String) = parsePaise(number.replace(THOUSANDS, ""))?.takeIf { it > 0 }
private val THOUSANDS = js("""[.,](?=(?:\d{2}[.,])*\d{3}(?!\d))""")

/** PhonePe says it twice, beside the name and beside your account, and Google Pay once. */
private fun amountOf(readings: List<Reading>): Amount {
    val all = readings.filter { it.paise != null }
    val clear = all.filter { it.clear }
    val best = clear.firstOrNull() ?: all.firstOrNull() ?: return Amount(null, "The amount could not be read.")
    val other = (if (clear.isEmpty()) all.mapNotNull { paiseIn(it.number.drop(1)) } else emptyList()) + (if (clear.isEmpty()) all else clear).map { it.paise!! }
    val also = other.filter { it != best.paise }.distinct()
    return Amount(best.paise, if (also.isEmpty() && clear.isNotEmpty()) null else if (also.isEmpty()) "Check the amount." else "The amount could also be ${also.joinToString(" or ") { rupees(it) }}.")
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
