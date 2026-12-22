package io.github.sinayanaik.expenses.ui

import io.github.sinayanaik.expenses.core.Known
import io.github.sinayanaik.expenses.data.Review
import io.github.sinayanaik.expenses.data.TransactionRow
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** "26 Oct", with the year when it is not this one */
fun shortDate(date: LocalDate, today: LocalDate = LocalDate.now()): String =
    date.format(DateTimeFormatter.ofPattern(if (date.year == today.year) "d MMM" else "d MMM yyyy"))

/** "SBI Credit Card · Groceries?" */
fun details(review: Review): String {
    val method = review.known.methodName(review.draft.methodId) ?: review.draft.newMethod?.name
    val category = review.known.category(review.draft.categoryId)?.let { "${it.name}?" } ?: "Choose a category"
    return listOfNotNull(method, category).joinToString(" · ")
}

/** "Groceries · SBI Credit Card" */
fun details(row: TransactionRow, known: Known): String =
    listOfNotNull(known.category(row.categoryId)?.name ?: "No category", known.methodName(row.paymentMethodId)).joinToString(" · ")
