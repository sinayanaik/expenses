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
    /** As earlier versions read it: for fingerprint(), which decides the row id, and to find entries that can be improved. */
    val seen: Seen = Seen(last4, merchantKey),
    /** What the account has after this payment, when the SMS says so. */
    val balancePaise: Long? = null,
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
    "IndusInd" to i("""\bIndus ?Ind\b"""),
    "Federal Bank" to i("""\bFederal Bank\b"""),
    "RBL" to i("""\bRBL\b"""),
    "Canara" to i("""\bCanara\b"""),
    "Union Bank" to i("""\bUnion Bank\b"""),
    "Indian Bank" to i("""\bIndian Bank\b"""),
    "IOB" to i("""\bIndian Overseas\b|\bIOB\b"""),
    "IDBI" to i("""\bIDBI\b"""),
    "Bank of India" to i("""\bBank of India\b"""),
    "Central Bank" to i("""\bCentral Bank\b"""),
    "UCO" to i("""\bUCO\b"""),
    "Bandhan" to i("""\bBandhan\b"""),
    "HSBC" to i("""\bHSBC\b"""),
    "Standard Chartered" to i("""\bStandard Chartered\b"""),
    "DBS" to i("""\bDBS\b"""),
    "American Express" to i("""\bAmerican Express\b|\bAMEX\b"""),
    "slice" to i("""\bslice\s+(?:a\/c|account|bank|sfb|small finance)|-\s*slice\b"""),      // a slice of something is not a bank
)

private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

private val NOT_A_TXN = i("""\b(OTP|one time password|is due|due date|statement|min(?:imum)? amt|available (?:credit )?limit is|will be debited|request(?:ed)? money|collect request)\b""")
internal val CREDIT_WORDS = i("""\b(credited|received|refund(?:ed)?|reversed|reversal|cashback|deposited)\b""")
internal val DEBIT_WORDS = i("""\b(spent|debited|paid|withdrawn|purchase|sent|used|txn of|transaction of|charged)\b""")

// "Payment of Rs.4,500 received on your card. Your available limit is Rs.55,000": a payment, although it ends like an alert
private val CARD_PAID = i("""\bpayment\b.*\b(?:received|credited)\b|\breceived\b.*\bpayment\b""")
private val LIMIT_LEFT = i("""\bavailable (?:credit )?limit is\b""")
internal fun looksLikeAlert(s: String) = NOT_A_TXN.containsMatchIn(if (CARD_PAID.containsMatchIn(s)) s.replace(LIMIT_LEFT, "") else s)

// "Refund of Rs.799 for your purchase", "Rs.50 cashback": money that comes back, whatever else the SMS mentions
private val MONEY_BACK = i("""\b(?:refund|cash ?back|reversal)\s+(?:amount\s+)?(?:of\s+)?(?:Rs\.?|INR|₹)\s*[\d,]|(?:Rs\.?|INR|₹)\s*[\d,]+(?:\.\d{1,2})?\s+(?:(?:has|have|is|was|been|as)\s+){0,2}(?:refund|cash ?back|reversed)""")
private val ANY_SUM = i("""(?:Rs\.?|INR|₹)\s*[\d,]*\d""")

/** Only when it is the first amount: "Rs.500 paid to X. Cashback of Rs.10 received" is a payment of 500. */
private fun isMoneyBack(s: String): Boolean {
    val at = MONEY_BACK.find(s)?.range?.first ?: return false
    return (ANY_SUM.find(s)?.range?.first ?: -1) >= at
}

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
private val CARD_WITHOUT_NUMBER = i("""\byour\s+(?:[a-z]+\s+){0,3}(credit|debit)\s+card\b""")                             // "credited to your SBI Credit Card"

private fun parseInstrument(s: String): Pair<String?, String?> {
    CARD.find(s)?.let {
        return (if (it.group(1)?.lowercase(Locale.ROOT) == "debit") "debit_card" else "credit_card") to it.groupValues[2]
    }
    ACCOUNT.find(s)?.let { return "bank_account" to it.groupValues[1].takeLast(4) }
    CARD_WITHOUT_NUMBER.find(s)?.let { return "${it.groupValues[1].lowercase(Locale.ROOT)}_card" to null }
    return (if (UPI.containsMatchIn(s)) "upi" else null) to null
}

// A payment that says which account it left: that one is yours, and a card named after it is what was paid
private val FROM_ACCOUNT = i("""\bfrom\s+(?:your\s+)?([^.;]{0,30}?)\s*(?:a\/c|acct|account)[^\d]{0,15}?[x*]*\s*(\d{3,6})\b""")

// Banks end with what to do when it was not you. The numbers and links there are never the shop.
private val HELP = i("""\b(?:not (?:done by )?(?:you|u)\b|if (?:this was )?not (?:you|u|done)\b|(?:trxn|txn|transaction)\.? not done|to (?:dispute|report|block)\b|sms block\b|report at\b|call (?:us )?(?:on |at )?\+?\d{6,}|(?:never|do not|don't) share)""")
private fun withoutHelp(s: String) = HELP.find(s)?.range?.first?.takeIf { it > 20 }?.let { s.substring(0, it) } ?: s

// "MYNTRA has been credited to your ICICI Bank Card" -> "MYNTRA". "your SBI Credit Card" is not a merchant.
private val AFTER_NAME = i("""\s+(?:has|have|is|was)\s+(?:been\s+)?(?:credited|debited|refunded|reversed|processed|received)\b.*$""")
private val NUMBER_AFTER = i("""\s*\((?:UPI|Ref|IMPS|NEFT|VPA)\b[^)]*\)?\s*$""")         // "ASHA RAO (UPI Ref: 5123…)"
private val DATE_AFTER = js("""\s+\d{1,2}[\/.-]\d{1,2}[\/.-]\d{2,4}$""")                   // "AIRTEL 20/12/26 Ref …"
private val VPA_BEFORE = i("""^VPA[\s:]+""")
private val STARS_BEFORE = js("""^\*+""")
private val GATEWAY = i("""^(?:IND|PTM|RAZ|PYU|CCA|BIL|PAY)\*(?=[A-Z])""")                 // "IND*AMAZON"
private val ENDING = js("""[\s.,;:(-]+$""")
private val OWN = i("""^(?:your|my|a\/c|acct|account)\b""")
private val OWN_NUMBER = i("""\b(?:a\/c|acct|account)\b[^A-Za-z0-9_]{0,3}[x*]*\d{3,6}\b""")          // "refunded to HDFC Bank A/c XX4321"
private val NOT_A_NAME = i("""^(?!.*\d{10})[\d\s:.,\/-]*(?:IST|hrs|am|pm)?$""")            // "17:36:19 IST"
private fun cleanName(name: String): String? {
    if (OWN.containsMatchIn(name)) return null
    val n = listOf(AFTER_NAME, NUMBER_AFTER, DATE_AFTER, VPA_BEFORE, STARS_BEFORE, GATEWAY, ENDING).fold(name) { text, part -> text.replace(part, "") }
    return n.takeUnless { NOT_A_NAME.containsMatchIn(it) }
}

// "UPI/P2M/612345678999/BLINKIT/HDFC" -> "BLINKIT", "ACH/LIC OF INDIA/77" -> "LIC OF INDIA"
private val NOT_THE_NAME = i("""^(?:UPI|P2[AMP]|ACH|NACH|ECS|NEFT|IMPS|RTGS|DR|CR|[\s.,:*-]*|[A-Z]{0,6}\d+)$""")
private fun fromParts(info: String) = info.split('/').firstOrNull { !NOT_THE_NAME.containsMatchIn(it.jsTrim()) } ?: info

private const val END = """(?=\s+(?:on|via|from|using|towards|to (?:your|a\/c)|ref\w*|UPI|Avl|Txn|has|is|was|credited|debited)\b|\.\s|\.?$)"""
private val TO_NAME = i("""\b(?:trf to|to)\s+(?!VPA\b)(.+?)$END""")               // paid to SWIGGY on ...
private val FROM_NAME = i("""\bfrom\s+(?!(?:your|a\/c)\b)(.+?)$END""")            // from RAHUL KUMAR.
private val BY_NAME = i("""\bby\s+VPA\s+(\S+?)(?:\s|$)""")                           // refunded by VPA zomato@icici
private val INFO = i("""\bInfo[\s:]+(.+?)(?:\.|$)""")                             // Info: UPI/BLINKIT/...
private val NAMES = listOf(
    i("""\bfor\s+UPI[-\/]\d{9,}[-\/](.+?)(?=\.(?:\s|$)|\s+(?:on|to)\b|$)"""),     // for UPI-612345678999-Youtube.
    i("""\b(?:NEFT|RTGS|IMPS)\/[A-Z0-9]+\/(.+?)(?=[.\/]|\s+(?:on|via|ref|credited|debited)\b|$)"""),  // NEFT/CITIN00612345678/ACME
    i("""\b(?:NEFT|RTGS|IMPS)\s*-\s*([A-Z].*?)\s*-\s*\d{6,}"""),                  // IMPS -ACMELIMITED- 612345678999
    i("""\bat\s+(?:www\.)?(.+?)\s+on\s+\d"""),                                    // ... at ZEPTO on 26/10/26
    i("""\bat\s+(?:www\.)?(.+?)(?:\.|\s+Avl|\s+Txn|\s+Ref|$)"""),                 // ... at AMAZON. Avl Lmt
    i("""\bon\s+\d{1,2}-[A-Z]{3}-\d{2,4}\s+on\s+(.+?)(?:\.(?:\s|$)|\s+Avl|$)"""),  // ... on 04-Nov-26 on IND*AMAZON. Avl Limit
    i("""\b(?:to|trf to)\s+VPA\s+(\S+?)(?:\s|$)"""),                              // to VPA zomato@icici
    js(""";\s*([A-Z][A-Za-z0-9 .&'-]{1,40}?)\s+credited"""),                      // ...; ZOMATO LTD credited
)

/** The first name that is somebody else's. */
private fun parseMerchant(s: String, direction: String): String? {
    val patterns = NAMES + INFO + if (direction == "credit") listOf(FROM_NAME, BY_NAME, TO_NAME) else listOf(TO_NAME, FROM_NAME)
    return patterns.firstNotNullOfOrNull { p -> p.find(s)?.groupValues?.get(1)?.let { cleanName((if (p === INFO) fromParts(it) else it).collapseSpaces()) }?.takeUnless { direction == "credit" && OWN_NUMBER.containsMatchIn(it) } }
        ?.let { brandOf(it)?.name ?: it }
}

/** Stable key for learned rules: "AMAZON PAY IN" -> "amazon pay", "MAKEMYTRIPINDIAPAYU" -> "makemytrip" */
fun merchantKey(name: String?): String? = firstKey(brandOf(name)?.name ?: name)

// Every transfer has a number, and not every bank writes "Ref" before it
private val UPI_NUMBER = i("""\bUPI\b[^A-Za-z0-9]{0,3}(?:P2[AMP][^A-Za-z0-9_])?(\d{12})\b(?!@)""")
private val BANK_NUMBER = i("""\b(?:NEFT|RTGS|IMPS)\b[^A-Za-z0-9_]{0,3}(?:[A-Z ]+-\s*)?([A-Z]{0,6}\d{9,20})\b""")
private fun refIn(s: String, first: String?): String? =
    if (first.orEmpty().any { it in '0'..'9' }) first else (UPI_NUMBER.find(s) ?: BANK_NUMBER.find(s))?.groupValues?.get(1)

// "Avl bal INR 32,196.36": what the account has after this payment. A card's "Avl limit" is something else.
private val BALANCE = i("""\b(?:avl|avail(?:able)?|a\/c|acct?|clr|closing|current|updated|net|total)\.?\s*bal(?:ance)?\.?\s*(?:is|:|-)?\s*(?:Rs\.?|INR|₹)\s*(-?[\d,]*\d(?:\.\d{1,2})?)""")
fun balanceIn(raw: String?): Long? {
    if (raw == null || !raw.contains("bal", ignoreCase = true)) return null
    return sumIn(BALANCE, raw)
}
private fun sumIn(pattern: Regex, raw: String): Long? {
    val text = pattern.find(raw.collapseSpaces())?.groupValues?.get(1)?.replace(",", "") ?: return null
    return parsePaise(text.removePrefix("-"))?.let { if (text.startsWith("-")) -it else it }
}

/** "Avl Lmt: INR 1,23,456.00", "Your available limit is Rs.55,000.00": what is left of a card's limit after this payment. Not the whole limit. */
private val LIMIT = i("""\b(?:avl|avail(?:able)?|avbl|remaining)\.?\s*(?:(?:credit|cr|card|spend)\.?\s*)?(?:limit|lmt)\.?\s*(?:is|:|-|=)?\s*(?:now\s+)?(?:Rs\.?|INR|₹)\s*(-?[\d,]*\d(?:\.\d{1,2})?)""")
fun limitIn(raw: String?): Long? = if (raw == null || !(raw.contains("limit", ignoreCase = true) || raw.contains("lmt", ignoreCase = true))) null else sumIn(LIMIT, raw)

private fun bankIn(text: String) = BANKS.firstOrNull { (_, re) -> re.containsMatchIn(text) }?.first
private val CARD_OR_ACCOUNT = i("""\b(?:card|a\/c|acct?|account)\b""")
private val PART_END = js("""[.;:!?]""")
private val SIGNATURE = js("""-\s*[A-Za-z .]{2,25}$""")
/** The bank just before "card" or "a/c": "HDFC Bank Debit Card XX3344 at SBI CARDS" is a card of HDFC. */
private fun bankOf(s: String): String? =
    CARD_OR_ACCOUNT.findAll(s).firstNotNullOfOrNull { m -> bankIn(s.substring(maxOf(0, m.range.first - 30), m.range.first).split(PART_END).last()) }
        ?: SIGNATURE.find(s)?.let { bankIn(it.value) } ?: bankIn(s)                 // signed "- slice", or named anywhere

/** [receivedOn] fills in for an SMS without a date (or without a year): the day it arrived, not the day it is read. */
fun parseSms(raw: String, receivedOn: LocalDate = LocalDate.now()): ParsedSms {
    val s = raw.collapseSpaces()
    val amount = parseAmount(s)
    val words = if (CREDIT_WORDS.containsMatchIn(s) && !DEBIT_WORDS.containsMatchIn(s)) "credit" else "debit"
    val direction = if (isMoneyBack(s)) "credit" else words
    val named = parseInstrument(s)
    val from = if (direction == "debit" && named.first != "debit_card") FROM_ACCOUNT.find(s) else null
    val (type, last4) = if (from == null) named else "bank_account" to from.groupValues[2].takeLast(4)
    val merchant = parseMerchant(withoutHelp(s), direction)
    val seen = firstReading(s, named.second, words, direction)
    return ParsedSms(
        amountPaise = amount,
        direction = direction,
        date = parseDate(s, receivedOn) ?: receivedOn.toString(),
        bank = from?.let { bankIn(it.groupValues[1]) } ?: bankOf(s),
        instrumentType = type,
        last4 = last4,
        viaUpi = UPI.containsMatchIn(s),
        merchant = merchant,
        merchantKey = merchantKey(merchant),
        ref = refIn(s, seen.ref),
        warnings = buildList {
            if (amount == null) add("No amount found")
            if (looksLikeAlert(s)) add("Looks like an alert, not a transaction")
        },
        raw = raw.jsTrim(),
        seen = seen,
        balancePaise = if (type == "credit_card") null else balanceIn(s),
    )
}

/** The date an SMS carries, or [fallback] when it is not a real day ("99/99/26"). */
fun ParsedSms.validDate(fallback: LocalDate): LocalDate = runCatching { LocalDate.parse(date) }.getOrDefault(fallback)

private val MESSAGE_BREAK = i("""\n\s*\n|(?=(?:Rs\.?|INR|₹)\s*[\d,]+(?:\.\d{1,2})?\s+(?:spent|debited|credited))""")

/** A paste of several SMS -> one string each */
fun splitMessages(text: String): List<String> =
    text.split(MESSAGE_BREAK).map { it.jsTrim() }.filter { it.length > 20 }
