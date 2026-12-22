package io.github.sinayanaik.expenses.core

// The parser's patterns come from the web app (js/parser/parse.js) and must read an SMS exactly as it does there,
// because the result decides the row id. JavaScript, desktop Java and Android disagree about what \b, \d, \w, \s, . and $
// mean for non-English text, so js() spells those out the way JavaScript defines them.

private const val WORD = "A-Za-z0-9_"
private const val SPACE = "\\t\\n\\x0B\\f\\r \\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff"
private const val BOUNDARY = "(?:(?<![$WORD])(?=[$WORD])|(?<=[$WORD])(?![$WORD]))"

internal fun js(pattern: String, ignoreCase: Boolean = false): Regex {
    val out = StringBuilder()
    var inClass = false
    var i = 0
    while (i < pattern.length) {
        val c = pattern[i]
        when {
            c == '\\' -> {
                val e = pattern[++i]
                out.append(when (e) {
                    'd' -> if (inClass) "0-9" else "[0-9]"
                    'w' -> if (inClass) WORD else "[$WORD]"
                    's' -> if (inClass) SPACE else "[$SPACE]"
                    'S' -> { require(!inClass) { "\\S inside a class is not supported" }; "[^$SPACE]" }
                    'b' -> { require(!inClass) { "\\b inside a class is not supported" }; BOUNDARY }
                    else -> "\\$e"
                })
            }
            inClass -> { if (c == ']') inClass = false; out.append(c) }
            c == '[' -> {
                inClass = true
                out.append(c)
                if (pattern.getOrNull(i + 1) == '^') { out.append('^'); i++ }
            }
            c == '.' -> out.append("[^\\n\\r\\u2028\\u2029]")
            c == '$' -> out.append("\\z")
            else -> out.append(c)
        }
        i++
    }
    return if (ignoreCase) Regex(out.toString(), RegexOption.IGNORE_CASE) else Regex(out.toString())
}

private val SPACES = js("""\s+""")
private val ENDS = js("""^\s+|\s+$""")

internal fun String.jsTrim() = replace(ENDS, "")
internal fun String.collapseSpaces() = replace(SPACES, " ").jsTrim()

// match[1] in JavaScript: null when the group took no part in the match
internal fun MatchResult.group(n: Int): String? = groups[n]?.value
