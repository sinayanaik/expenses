package io.github.sinayanaik.expenses.ui

import io.github.sinayanaik.expenses.core.BudgetUse
import io.github.sinayanaik.expenses.core.EVERYTHING
import io.github.sinayanaik.expenses.core.Known
import io.github.sinayanaik.expenses.core.Level
import io.github.sinayanaik.expenses.core.Period
import io.github.sinayanaik.expenses.core.rupees
import io.github.sinayanaik.expenses.data.Duplicate
import io.github.sinayanaik.expenses.data.Review
import io.github.sinayanaik.expenses.data.TransactionRow
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import kotlin.math.abs

/** "26 Oct", with the year when it is not this one */
fun shortDate(date: LocalDate, today: LocalDate = LocalDate.now()): String =
    date.format(DateTimeFormatter.ofPattern(if (date.year == today.year) "d MMM" else "d MMM yyyy"))

/** "October 2026", "2026" */
fun titleOf(period: Period): String = when (period) {
    is Period.Month -> period.month.format(DateTimeFormatter.ofPattern("MMMM yyyy"))
    is Period.Year -> period.year.toString()
    is Period.Days -> period.label
}
/** "October", with the year when it is not this one */
fun shortTitleOf(period: Period, today: LocalDate = LocalDate.now()): String =
    if (period is Period.Month && period.month.year == today.year) period.month.format(DateTimeFormatter.ofPattern("MMMM")) else titleOf(period)
fun monthName(month: YearMonth): String = titleOf(Period.Month(month))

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

/** " · 85% of budget", or nothing while there is plenty left */
fun budgetNote(use: BudgetUse?): String {
    if (use == null || use.level == Level.FINE) return ""
    val budget = if (use.key == EVERYTHING) "the month's budget" else "the ${use.label} budget"
    return " · " + if (use.level == Level.OVER) "${rupees(-use.leftPaise)} over $budget" else "${use.percent}% of $budget"
}

/** "₹500.00 more than in November" */
fun changeNote(now: Long, before: Long, then: String): String = when {
    before == 0L -> "none in $then"
    now == before -> "the same as in $then"
    else -> "${rupees(abs(now - before))} ${if (now > before) "more" else "less"} than in $then"
}

/** "1 payment", "18 payments" */
fun counted(n: Int, one: String, many: String = one + "s") = "$n ${if (n == 1) one else many}"
