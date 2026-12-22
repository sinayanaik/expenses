package io.github.sinayanaik.expenses.ui

import io.github.sinayanaik.expenses.core.Known
import io.github.sinayanaik.expenses.data.Duplicate
import io.github.sinayanaik.expenses.data.Review
import io.github.sinayanaik.expenses.data.TransactionRow
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** "26 Oct", with the year when it is not this one */
fun shortDate(date: LocalDate, today: LocalDate = LocalDate.now()): String =
    date.format(DateTimeFormatter.ofPattern(if (date.year == today.year) "d MMM" else "d MMM yyyy"))

fun methodOf(review: Review): String? = review.known.methodName(review.draft.methodId) ?: review.draft.newMethod?.name

/** "SBI Credit Card · Groceries?" */
fun details(review: Review): String {
    val category = review.known.category(review.draft.categoryId)?.let { "${it.name}?" } ?: "Choose a category"
    return listOfNotNull(methodOf(review), category).joinToString(" · ")
}

/** "Groceries · SBI Credit Card" */
fun details(row: TransactionRow, known: Known): String =
    listOfNotNull(known.category(row.categoryId)?.name ?: "No category", known.methodName(row.paymentMethodId)).joinToString(" · ")

/** "₹450.00 at SWIGGY, 26 Oct (saved)" */
val Duplicate.asked get() = "$title, ${shortDate(date)}${if (savedId != null) " (saved)" else ""}"

/** "1 payment", "18 payments" */
fun counted(n: Int, one: String, many: String = one + "s") = "$n ${if (n == 1) one else many}"
