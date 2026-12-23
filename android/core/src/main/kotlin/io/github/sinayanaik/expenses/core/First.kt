package io.github.sinayanaik.expenses.core

import java.util.Locale

// How earlier versions of this app read an SMS: js/parser/first.js, which explains why nothing here may ever change.

/** [merchants]: the name as the first version read it, and as version 0.1.43 did. */
data class Seen(val last4: String?, val merchantKey: String?, val ref: String? = null, val merchants: List<String?> = emptyList())

private fun i(pattern: String) = js(pattern, ignoreCase = true)

private val REF = i("""\b(?:UPI\s*)?(?:Ref(?:erence)?|Txn(?:\s*ID)?)\s*(?:no|num(?:ber)?|id)?\.?[\s:#]*(\d{6,}|[A-Z0-9]{8,})""")

private val AFTER_NAME = i("""\s+(?:has|have|is|was)\s+(?:been\s+)?(?:credited|debited|refunded|reversed|processed|received)\b.*$""")
private val OWN = i("""^(?:your|my|a\/c|acct|account)\b""")
private fun cleanName(name: String): String? = if (OWN.containsMatchIn(name)) null else name.replace(AFTER_NAME, "").ifEmpty { null }

private const val END = """(?=\s+(?:on|via|ref\w*|UPI|Avl|Txn|has|is|was|credited|debited)\b|\.\s|\.?$)"""
private val TO_NAME = i("""\b(?:trf to|to)\s+(?!VPA\b)(.+?)$END""")
private val FROM_NAME = i("""\bfrom\s+(?!(?:your|a\/c)\b)(.+?)$END""")
private val MERCHANT = listOf(
    i("""\bat\s+(.+?)\s+on\s+\d"""),
    i("""\bat\s+(.+?)(?:\.|\s+Avl|\s+Txn|\s+Ref|$)"""),
    i("""\b(?:to|trf to)\s+VPA\s+(\S+?)(?:\s|$)"""),
    js(""";\s*([A-Z][A-Za-z0-9 .&'-]{1,40}?)\s+credited"""),
    i("""\bInfo[\s:]+(.+?)(?:\.|$)"""),
)
private val TRAILING_PUNCTUATION = js("""[.,;:]+$""")

private fun names(s: String, direction: String) = (MERCHANT + if (direction == "credit") listOf(FROM_NAME, TO_NAME) else listOf(TO_NAME, FROM_NAME)).asSequence()
    .mapNotNull { it.find(s) }.map { it.groupValues[1].collapseSpaces().replace(TRAILING_PUNCTUATION, "") }

private val UPI_PARTS = js("""upi\/|\/.*$""")
private val COMPANY_WORDS = js("""\b(pvt|private|ltd|limited|india|technologies|tech|retail|marketplace|payments?|services|online|com|www)\b""")
private val NOT_ALNUM = js("""[^a-z0-9]+""")

internal fun firstKey(name: String?): String? {
    if (name.isNullOrEmpty()) return null
    var k = name.lowercase(Locale.ROOT)
    if ('@' in k) k = k.substringBefore('@')                                      // VPA
    k = k.replace(UPI_PARTS, "").replace(COMPANY_WORDS, "").replace(NOT_ALNUM, " ").jsTrim()   // UPI/BLINKIT/... -> blinkit
    return k.split(' ').take(2).joinToString(" ").ifEmpty { null }
}

/** [words]: the direction by its words alone, as the first version had it. [direction]: as version 0.1.43 had it. */
internal fun firstReading(s: String, last4: String?, words: String, direction: String): Seen {
    val first = names(s, words).firstOrNull()?.ifEmpty { null }
    return Seen(last4, firstKey(first), REF.find(s)?.groupValues?.get(1), listOf(first, names(s, direction).firstNotNullOfOrNull(::cleanName)))
}
