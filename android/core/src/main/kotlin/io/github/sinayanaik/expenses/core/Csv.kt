package io.github.sinayanaik.expenses.core

// The CSV export, column for column that of js/ui/settings.js.

private val HEADER = listOf("date", "direction", "amount", "merchant", "category", "payment_method", "notes", "tags", "source", "ref_no")

data class CsvEntry(val money: Money, val notes: String?, val source: String, val ref: String?)

/** Oldest first. */
fun toCsv(entries: List<CsvEntry>, known: Known): String =
    (listOf(HEADER) + entries.sortedBy { it.money.date }.map { e ->
        val t = e.money
        listOf(t.date.toString(), t.direction, plainAmount(t.amountPaise), t.merchant, known.category(t.categoryId)?.name, known.methodName(t.methodId),
            e.notes, t.tags.joinToString("; "), e.source, e.ref)
    }).joinToString("\n") { row -> row.joinToString(",") { cell(it.orEmpty()) } }

private fun cell(text: String) = if (text.any { it in "\",\n\r" }) "\"${text.replace("\"", "\"\"")}\"" else text
