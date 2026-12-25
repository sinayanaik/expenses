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
    /** Also when the text of the message was not kept. */
    val fromSms: Boolean = sms != null,
    /** The rent, loan or person that this payment is for: you said so. */
    val commitmentId: String? = null,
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
    /** Any days: those of one card bill, or all there are. */
    data class Days(override val first: LocalDate, override val last: LocalDate, val label: String) : Period {
        override fun move(by: Long): Days = (by * (last.toEpochDay() - first.toEpochDay() + 1)).let { copy(first = first.plusDays(it), last = last.plusDays(it)) }
    }
}

/** One bar. [key] is a category or payment method id, a merchant key or a tag; null for entries that have none. [before]: the same in the period before. */
data class Share(val key: String?, val label: String, val amountPaise: Long, val count: Int, val before: Long = 0)
/** One sum: how much, of how many entries, and how much it was in the period before. */
data class KindSum(val kind: Kind, val paise: Long, val count: Int, val before: Long)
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
    /** Every kind that has one sum. */
    val sums: Map<Kind, KindSum> = emptyMap(),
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
    val earlier = all.filter { it.date in before }
    val spentEarlier = earlier.filter { isSpending(it, known) }

    val passed = when {
        today < period.first -> 0
        else -> (minOf(today, period.last).toEpochDay() - period.first.toEpochDay() + 1).toInt()
    }
    val perMonth = spending.groupBy { YearMonth.from(it.date) }
    val months = when (period) {
        is Period.Year -> (1..12).map { YearMonth.of(period.year, it) }
        else -> (TREND - 1 downTo 0).map { YearMonth.from(period.last).minusMonths(it) }
    }
    val flows = flows(now, known)
    val flowsBefore = flows(earlier, known)
    val perFlow = now.groupingBy { flowOf(it, known) }.eachCount()
    val category = { t: Money -> known.category(t.categoryId)?.id }
    return Stats(
        period = period,
        spent = total,
        received = now.filter { it.direction == "credit" && !isTransfer(it, known) }.sumOf { it.amountPaise },
        spentBefore = spentEarlier.sumOf { it.amountPaise },
        entries = now.size,
        perDay = if (passed == 0) null else total / passed,
        byCategory = shares(spent, spentEarlier, category) { known.category(it.categoryId)?.name ?: "No category" },
        byMethod = byMethod(spent, spentEarlier, known, "No method"),
        byMerchant = shares(spent, spentEarlier, ::merchantOf) { it.merchant?.ifEmpty { null } ?: "No merchant" },
        byTag = byTag(spent).let { rows -> val then = byTag(spentEarlier); rows.map { (key, some) -> Share(key, "#${some.first().first}", some.sumOf { it.second.amountPaise }, some.size, then[key].orEmpty().sumOf { it.second.amountPaise }) } }.sortedWith(LARGEST),
        months = months.map { m -> MonthSum(m, perMonth[m].orEmpty().sumOf { it.amountPaise }) },
        flows = flows,
        cashbackByMethod = byMethod(now.filter { flowOf(it, known) == Flow.CASHBACK }, earlier.filter { flowOf(it, known) == Flow.CASHBACK }, known, "No card"),
        sums = Kind.entries.mapNotNull { kind -> totalOf(kind, flows)?.let { KindSum(kind, it, kind.flows.sumOf { f -> perFlow[f] ?: 0 }, totalOf(kind, flowsBefore) ?: 0) } }.associateBy { it.kind },
    )
}

/** A tag counts once an entry, whatever its case. */
private fun byTag(rows: List<Money>) = rows.flatMap { t -> t.tags.distinctBy { it.lowercase() }.map { it to t } }.groupBy { it.first.lowercase() }
private fun byMethod(rows: List<Money>, before: List<Money>, known: Known, none: String) = shares(rows, before, { t -> t.methodId.takeIf { known.methodName(it) != null } }) { known.methodName(it.methodId) ?: none }

private val LARGEST = compareByDescending<Share> { it.amountPaise }.thenBy { it.label.lowercase() }

private fun shares(rows: List<Money>, before: List<Money>, key: (Money) -> String?, label: (Money) -> String): List<Share> {
    val then = before.groupBy(key).mapValues { (_, same) -> same.sumOf { it.amountPaise } }
    return rows.groupBy(key).map { (k, same) -> Share(k, label(same.first()), same.sumOf { it.amountPaise }, same.size, then[k] ?: 0) }.sortedWith(LARGEST)
}

/** One sum of an account in a month, with the filter that finds its entries. [came]: money that came in. */
data class AccountSum(val label: String, val paise: Long, val filter: Filter, val came: Boolean = false)

/** What came in and went out of one account. The same as accountSums() in js/stats.js. */
fun accountSums(a: AccountState): List<AccountSum> {
    val m = a.month
    val card = a.side == Side.OWE
    fun line(label: String, paise: Long, kind: Kind, direction: String? = null, came: Boolean = false) = AccountSum(label, paise, Filter(direction, accountId = a.account.id, kind = kind), came)
    return listOf(
        line("Spent", m.spent, Kind.SPENT), line("Income", m.income, Kind.INCOME, came = true), line("From people", m.people, Kind.PEOPLE, came = true),
        line("Refunds", m.refund, Kind.REFUND, came = true), line("Cashback", m.cashback, Kind.CASHBACK, came = true),
        line(if (card) "Bills you paid" else "Card bills received", m.billIn, Kind.BILL, "credit", true), line(if (card) "Card bills paid from it" else "Card bills", m.billOut, Kind.BILL, "debit"),
        line("Transfers in", m.movedIn, Kind.MOVED, "credit", true), line("Transfers out", m.movedOut, Kind.MOVED, "debit"),
    ).filter { it.paise != 0L || it.filter.kind == Kind.SPENT } +
        listOfNotNull(line("Spent after refunds and cashback", m.net, Kind.NET).takeIf { m.refund + m.cashback > 0 })
}

/** 45 of 180 -> 25. Whole percent, and "less than 1" is 0. */
fun percentOf(part: Long, whole: Long): Int = if (whole <= 0) 0 else (part * 100.0 / whole).roundToInt()
