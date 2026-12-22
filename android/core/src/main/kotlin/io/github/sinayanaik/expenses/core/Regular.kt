package io.github.sinayanaik.expenses.core

import java.time.LocalDate
import java.time.temporal.ChronoUnit

// Finds payments that come back every month: rent, subscriptions, bills.

data class Regular(val merchantKey: String, val label: String, val amountPaise: Long, val times: Int, val last: LocalDate, val next: LocalDate)

private const val AT_LEAST = 3
private val A_MONTH = 25L..36L                                   // days: bills are paid a few days earlier or later
private const val LATE = 10L                                     // days after which it has probably stopped

/**
 * A merchant paid once a month, at least three months in a row up to now, always about the same amount. A shop you go to
 * every week is not one: every payment to the merchant counts, so its gaps are too short.
 */
fun regularPayments(all: List<Money>, known: Known, today: LocalDate): List<Regular> =
    all.filter { isSpending(it, known) && it.merchantKey != null && it.date <= today }.groupBy { it.merchantKey!! }.mapNotNull { (key, rows) ->
        val newestFirst = rows.sortedByDescending { it.date }
        val latest = newestFirst.first()
        var months = 1
        while (months < newestFirst.size && ChronoUnit.DAYS.between(newestFirst[months].date, newestFirst[months - 1].date) in A_MONTH &&
            similar(newestFirst[months].amountPaise, latest.amountPaise)) months++
        // The next older one must not be close by: that would be a shop with a gap
        if (months < AT_LEAST || newestFirst.getOrNull(months)?.let { ChronoUnit.DAYS.between(it.date, newestFirst[months - 1].date) < A_MONTH.first } == true) return@mapNotNull null
        val next = latest.date.plusMonths(1)
        if (today > next.plusDays(LATE)) return@mapNotNull null
        Regular(key, latest.merchant ?: key, latest.amountPaise, months, latest.date, next)
    }.sortedWith(compareByDescending<Regular> { it.amountPaise }.thenBy { it.label.lowercase() })

/** An electricity bill goes up and down. A quarter either way is still the same kind of payment. */
private fun similar(a: Long, b: Long) = a * 4 in b * 3..b * 5
