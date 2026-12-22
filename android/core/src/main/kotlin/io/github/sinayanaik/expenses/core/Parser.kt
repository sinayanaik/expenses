package io.github.sinayanaik.expenses.core

import java.time.LocalDate
import java.util.Locale

// SMS text -> fields. A port of js/parser/parse.js: change both together, then run
// `node tests/export-golden.mjs` so the parity tests know the new answers.

data class ParsedSms(
    val amountPaise: Long?,
    val direction: String,                  // "debit" or "credit"
    val date: String,                       // YYYY-MM-DD as read; an SMS can carry nonsense, so check validDate() before use
    val bank: String?,
    val instrumentType: String?,
    val last4: String?,
    val viaUpi: Boolean,
    val merchant: String?,
    val merchantKey: String?,
    val ref: String?,
    val warnings: List<String>,
    val raw: String,
)

private fun i(pattern: String) = js(pattern, ignoreCase = true)

private val BANKS = listOf(
    "SBI" to i("""\bSBI\b|sbicard|State Bank"""),
    "HDFC" to i("""\bHDFC\b"""),
    "ICICI" to i("""\bICICI\b"""),
    "Axis" to i("""\bAxis\b"""),
    "Kotak" to i("""\bKotak\b"""),
    "IDFC" to i("""\bIDFC\b"""),
    "Yes Bank" to i("""\bYes ?Bank\b"""),
    "PNB" to i("""\bPNB\b|Punjab National"""),
    "BoB" to i("""\bBank of Baroda\b|\bBoB\b"""),
    "AU" to i("""\bAU Bank\b|AU Small Finance"""),
    "OneCard" to i("""\bOneCard\b"""),
)

private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

internal val NOT_A_TXN = i("""\b(OTP|one time password|is due|due date|statement|min(?:imum)? amt|available (?:credit )?limit is|will be debited|request(?:ed)? money|collect request)\b""")
internal val CREDIT_WORDS = i("""\b(credited|received|refund(?:ed)?|reversed|reversal|cashback|deposited)\b""")
internal val DEBIT_WORDS = i("""\b(spent|debited|paid|withdrawn|purchase|sent|used|txn of|transaction of|charged)\b""")

private val DATE_DMY = js("""\b(\d{1,2})[\/\-.](\d{1,2})[\/\-.](\d{2,4})\b""")                   // 26/10/26, 26-10-2026
private val DATE_ISO = js("""\b(\d{4})-(\d{2})-(\d{2})\b""")                                     // 2026-10-26
private val DATE_MON = js("""\b(\d{1,2})[\s\-]?([A-Za-z]{3})[a-z]*[\s\-,]*(\d{2,4})?\b""")       // 26-Oct-26, 24Oct26

private fun pad(n: String) = n.padStart(2, '0')
private fun fullYear(y: String) = (if (y.length == 2) 2000 + y.toInt() else y.toInt()).toString()

private fun parseDate(s: String, today: LocalDate): String? {
    DATE_DMY.find(s)?.let { return "${fullYear(it.groupValues[3])}-${pad(it.groupValues[2])}-${pad(it.groupValues[1])}" }
    DATE_ISO.find(s)?.let { return it.value }
    for (d in DATE_MON.findAll(s)) {
        val mon = MONTHS.indexOf(d.groupValues[2].lowercase(Locale.ROOT)) + 1
        if (mon > 0) return "${d.group(3)?.let(::fullYear) ?: today.year}-${pad(mon.toString())}-${pad(d.groupValues[1])}"
    }
    return null
}

private val AMOUNT = i("""(?:Rs\.?|INR|₹)\s*([\d,]+(?:\.\d{1,2})?)""")
private val AMOUNT_AFTER_VERB = i("""\b(?:debited|credited|spent|paid|sent)\s+(?:by|with|for|of)?\s*([\d,]+\.\d{1,2})\b""")   // "debited by 120.00"

private fun parseAmount(s: String): Long? {
    val m = AMOUNT.find(s) ?: AMOUNT_AFTER_VERB.find(s) ?: return null
    val digits = m.groupValues[1].replace(",", "")
    return if (digits.isEmpty()) 0 else parsePaise(digits)
}

private val CARD = i("""(credit|debit)?\s*card[^\d]{0,25}?(?:ending(?: with)?|no\.?|x+|\*+)\s*[x*]*\s*(\d{4})\b""")   // Card XX1046, card ending 1046
private val ACCOUNT = i("""(?:a\/c|acct|account)[^\d]{0,15}?[x*]*\s*(\d{3,6})\b""")                                    // A/c XX1234
private val UPI = i("""\bupi\b|VPA""")

private fun parseInstrument(s: String): Pair<String?, String?> {
    CARD.find(s)?.let {
        return (if (it.group(1)?.lowercase(Locale.ROOT) == "debit") "debit_card" else "credit_card") to it.groupValues[2]
    }
    ACCOUNT.find(s)?.let { return "bank_account" to it.groupValues[1].takeLast(4) }
    return (if (UPI.containsMatchIn(s)) "upi" else null) to null
}

private const val END = """(?=\s+(?:on|via|ref\w*|UPI|Avl|Txn|has|is|was|credited|debited)\b|\.\s|\.?$)"""
private val TO_NAME = i("""\b(?:trf to|to)\s+(?!VPA\b)(.+?)$END""")               // paid to SWIGGY on ...
private val FROM_NAME = i("""\bfrom\s+(?!(?:your|a\/c)\b)(.+?)$END""")            // from RAHUL KUMAR.
private val MERCHANT = listOf(
    i("""\bat\s+(.+?)\s+on\s+\d"""),                                              // ... at ZEPTO on 26/10/26
    i("""\bat\s+(.+?)(?:\.|\s+Avl|\s+Txn|\s+Ref|$)"""),                           // ... at AMAZON. Avl Lmt
    i("""\b(?:to|trf to)\s+VPA\s+(\S+?)(?:\s|$)"""),                              // to VPA zomato@icici
    js(""";\s*([A-Z][A-Za-z0-9 .&'-]{1,40}?)\s+credited"""),                      // ...; ZOMATO LTD credited
    i("""\bInfo[\s:]+(.+?)(?:\.|$)"""),                                           // Info: UPI/BLINKIT/...
)
private val TRAILING_PUNCTUATION = js("""[.,;:]+$""")

private fun parseMerchant(s: String, direction: String): String? {
    val last = if (direction == "credit") listOf(FROM_NAME, TO_NAME) else listOf(TO_NAME, FROM_NAME)
    val m = (MERCHANT + last).firstNotNullOfOrNull { it.find(s) } ?: return null
    return m.groupValues[1].collapseSpaces().replace(TRAILING_PUNCTUATION, "")
}

private val UPI_PARTS = js("""upi\/|\/.*$""")
private val COMPANY_WORDS = js("""\b(pvt|private|ltd|limited|india|technologies|tech|retail|marketplace|payments?|services|online|com|www)\b""")
private val NOT_ALNUM = js("""[^a-z0-9]+""")

/** Stable key for learned rules: "AMAZON PAY IN" -> "amazon pay" */
fun merchantKey(name: String?): String? {
    if (name.isNullOrEmpty()) return null
    var k = name.lowercase(Locale.ROOT)
    if ('@' in k) k = k.substringBefore('@')                                      // VPA
    k = k.replace(UPI_PARTS, "").replace(COMPANY_WORDS, "").replace(NOT_ALNUM, " ").jsTrim()   // UPI/BLINKIT/... -> blinkit
    return k.split(' ').take(2).joinToString(" ").ifEmpty { null }
}

private val REF = i("""\b(?:UPI\s*)?(?:Ref(?:erence)?|Txn(?:\s*ID)?)\s*(?:no|num(?:ber)?|id)?\.?[\s:#]*(\d{6,}|[A-Z0-9]{8,})""")

/** [receivedOn] fills in for an SMS without a date (or without a year): the day it arrived, not the day it is read. */
fun parseSms(raw: String, receivedOn: LocalDate = LocalDate.now()): ParsedSms {
    val s = raw.collapseSpaces()
    val amount = parseAmount(s)
    val direction = if (CREDIT_WORDS.containsMatchIn(s) && !DEBIT_WORDS.containsMatchIn(s)) "credit" else "debit"
    val (type, last4) = parseInstrument(s)
    val merchant = parseMerchant(s, direction)
    return ParsedSms(
        amountPaise = amount,
        direction = direction,
        date = parseDate(s, receivedOn) ?: receivedOn.toString(),
        bank = BANKS.firstOrNull { (_, re) -> re.containsMatchIn(s) }?.first,
        instrumentType = type,
        last4 = last4,
        viaUpi = UPI.containsMatchIn(s),
        merchant = merchant,
        merchantKey = merchantKey(merchant),
        ref = REF.find(s)?.groupValues?.get(1),
        warnings = buildList {
            if (amount == null) add("No amount found")
            if (NOT_A_TXN.containsMatchIn(s)) add("Looks like an alert, not a transaction")
        },
        raw = raw.jsTrim(),
    )
}

/** The date an SMS carries, or [fallback] when it is not a real day ("99/99/26"). */
fun ParsedSms.validDate(fallback: LocalDate): LocalDate = runCatching { LocalDate.parse(date) }.getOrDefault(fallback)

private val MESSAGE_BREAK = i("""\n\s*\n|(?=(?:Rs\.?|INR|₹)\s*[\d,]+(?:\.\d{1,2})?\s+(?:spent|debited|credited))""")

/** A paste of several SMS -> one string each */
fun splitMessages(text: String): List<String> =
    text.split(MESSAGE_BREAK).map { it.jsTrim() }.filter { it.length > 20 }
