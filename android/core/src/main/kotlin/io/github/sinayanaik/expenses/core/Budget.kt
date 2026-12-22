package io.github.sinayanaik.expenses.core

import java.time.YearMonth

// How much you want to spend in a month, in all or on one category. Only on this phone.

/** The key of the budget for everything together, next to those of the categories. */
const val EVERYTHING = "all"

enum class Level { FINE, CLOSE, OVER }

data class BudgetUse(val key: String, val label: String, val limitPaise: Long, val spentPaise: Long) {
    val percent get() = percentOf(spentPaise, limitPaise)
    val leftPaise get() = limitPaise - spentPaise
    val level get() = when {
        spentPaise > limitPaise -> Level.OVER
        spentPaise * 100 >= limitPaise * CLOSE_AT -> Level.CLOSE
        else -> Level.FINE
    }
    private companion object { const val CLOSE_AT = 80 }
}

/** [budgets]: category id, or [EVERYTHING], to paise. In the order of the categories, everything first. A deleted category has none. */
fun budgetUse(budgets: Map<String, Long>, all: List<Money>, known: Known, month: YearMonth): List<BudgetUse> {
    if (budgets.isEmpty()) return emptyList()
    val spent = all.filter { YearMonth.from(it.date) == month && isSpending(it, known) }
    val byCategory = spent.groupBy { it.categoryId }.mapValues { (_, rows) -> rows.sumOf { it.amountPaise } }
    return listOfNotNull(budgets[EVERYTHING]?.let { BudgetUse(EVERYTHING, "Everything", it, spent.sumOf { t -> t.amountPaise }) }) +
        known.categories.mapNotNull { c -> budgets[c.id]?.let { BudgetUse(c.id, c.name, it, byCategory[c.id] ?: 0) } }
}
