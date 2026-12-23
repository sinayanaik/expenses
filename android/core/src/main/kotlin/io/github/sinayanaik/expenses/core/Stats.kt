package io.github.sinayanaik.expenses.core

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.roundToInt

// What the Stats screen shows. A port of js/ui/stats.js, which knows one month; here it can be a year too.
// Transfers (category kind = transfer) are not spending, so they are left out.

/** The parts of a saved entry that sums and filters need. */
data class Money(
    val amountPaise: Long,
    val direction: String,
    val date: LocalDate,
    val merchant: String? = null,
    val merchantKey: String? = null,
    val categoryId: String? = null,
    val methodId: String? = null,
    val tags: List<String> = emptyList(),
    val addedAt: Instant? = null,
    val id: String = "",
    val refNo: String? = null,
    /** The SMS it came from. */
    val sms: String? = null,
)

/** A month or a year. Compares with the one before it. */
sealed interface Period {
    val first: LocalDate
    val last: LocalDate
    fun move(by: Long): Period
    operator fun contains(date: LocalDate) = date in first..last

    data class Month(val month: YearMonth) : Period {
        override val first: LocalDate get() = month.atDay(1)
        override val last: LocalDate get() = month.atEndOfMonth()
        override fun move(by: Long) = Month(month.plusMonths(by))
    }
    data class Year(val year: Int) : Period {
        override val first: LocalDate get() = LocalDate.of(year, 1, 1)
        override val last: LocalDate get() = LocalDate.of(year, 12, 31)
        override fun move(by: Long) = Year(year + by.toInt())
    }
}

/** One bar. [key] is a category or payment method id, a merchant key or a tag; null for entries that have none. */
data class Share(val key: String?, val label: String, val amountPaise: Long, val count: Int)
data class MonthSum(val month: YearMonth, val amountPaise: Long)

data class Stats(
    val period: Period,
    val spent: Long,
    val received: Long,
    val spentBefore: Long,
    val entries: Int,
    /** Per day that has passed, or null when none has. */
    val perDay: Long?,
    val byCategory: List<Share>,
    val byMethod: List<Share>,
    val byMerchant: List<Share>,
    val byTag: List<Share>,
    /** The months of the year, or the six up to this one. */
    val months: List<MonthSum>,
    /** The same time, with what came in told apart. */
    val flows: Flows = Flows(),
    val cashbackByMethod: List<Share> = emptyList(),
) {
    /** +25: a quarter more than in the period before. Null when nothing was spent then. */
    val changePercent: Int? get() = if (spentBefore == 0L) null else ((spent - spentBefore) * 100.0 / spentBefore).roundToInt()
}

private const val TREND = 6L

fun isTransfer(t: Money, known: Known) = known.category(t.categoryId)?.kind == "transfer"
fun isSpending(t: Money, known: Known) = t.direction == "debit" && !isTransfer(t, known)

fun stats(all: List<Money>, known: Known, period: Period, today: LocalDate): Stats {
    val now = all.filter { it.date in period }
    val spending = all.filter { isSpending(it, known) }
    val spent = spending.filter { it.date in period }
    val total = spent.sumOf { it.amountPaise }
    val before = period.move(-1)

    val passed = when {
        today < period.first -> 0
        else -> (minOf(today, period.last).toEpochDay() - period.first.toEpochDay() + 1).toInt()
    }
    val perMonth = spending.groupBy { YearMonth.from(it.date) }
    val months = when (period) {
        is Period.Month -> (TREND - 1 downTo 0).map { period.month.minusMonths(it) }
        is Period.Year -> (1..12).map { YearMonth.of(period.year, it) }
    }
    return Stats(
        period = period,
        spent = total,
        received = now.filter { it.direction == "credit" && !isTransfer(it, known) }.sumOf { it.amountPaise },
        spentBefore = spending.filter { it.date in before }.sumOf { it.amountPaise },
        entries = now.size,
        perDay = if (passed == 0) null else total / passed,
        byCategory = shares(spent, { known.category(it.categoryId)?.id }, { known.category(it.categoryId)?.name ?: "No category" }),
        byMethod = byMethod(spent, known, "No method"),
        byMerchant = shares(spent, { it.merchantKey ?: it.merchant }, { it.merchant ?: "No merchant" }),
        byTag = spent.flatMap { t -> t.tags.distinctBy { it.lowercase() }.map { it to t } }.groupBy { it.first.lowercase() }
            .map { (key, rows) -> Share(key, "#${rows.first().first}", rows.sumOf { it.second.amountPaise }, rows.size) }.sortedWith(LARGEST),
        months = months.map { m -> MonthSum(m, perMonth[m].orEmpty().sumOf { it.amountPaise }) },
        flows = flows(now, known),
        cashbackByMethod = byMethod(now.filter { flowOf(it, known) == Flow.CASHBACK }, known, "No card"),
    )
}

private fun byMethod(rows: List<Money>, known: Known, none: String) = shares(rows, { t -> t.methodId.takeIf { known.methodName(it) != null } }, { known.methodName(it.methodId) ?: none })

private val LARGEST = compareByDescending<Share> { it.amountPaise }.thenBy { it.label.lowercase() }

private fun shares(rows: List<Money>, key: (Money) -> String?, label: (Money) -> String): List<Share> =
    rows.groupBy(key).map { (k, same) -> Share(k, label(same.first()), same.sumOf { it.amountPaise }, same.size) }.sortedWith(LARGEST)

/** 45 of 180 -> 25. Whole percent, and "less than 1" is 0. */
fun percentOf(part: Long, whole: Long): Int = if (whole <= 0) 0 else (part * 100.0 / whole).roundToInt()
