package io.github.sinayanaik.expenses.core

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

// What an entry means for your money, and what each account has or owes. The same as js/accounts.js: golden.json compares them.

enum class Flow(val label: String) {
    SPENT("Spent"), INCOME("Income"),
    /** What others sent you: money in, but no income. */
    PEOPLE("From people"),
    /** A credit in a spending category: money back from a shop. */
    REFUND("Refund"), CASHBACK("Cashback"),
    /** Paying a credit card. The purchases on it are what you spent, so this is not. */
    BILL("Card bill"),
    /** Between your own accounts. */
    MOVED("Transfer"),
}

fun flowOf(direction: String, category: Category?): Flow = when {
    category.hasRole(CARD_BILL) -> Flow.BILL
    category?.kind == "transfer" -> Flow.MOVED
    direction == "debit" -> Flow.SPENT
    category.hasRole(CASHBACK) -> Flow.CASHBACK
    category.hasRole(PEOPLE) -> Flow.PEOPLE
    category.hasRole(REFUNDS) || category?.kind == "expense" -> Flow.REFUND
    else -> Flow.INCOME
}
fun flowOf(t: Money, known: Known) = flowOf(t.direction, known.category(t.categoryId))

/** Sums in paise. Bills and transfers go both ways: out of your savings and into your card. */
data class Flows(val spent: Long = 0, val income: Long = 0, val people: Long = 0, val refund: Long = 0, val cashback: Long = 0,
    val billIn: Long = 0, val billOut: Long = 0, val movedIn: Long = 0, val movedOut: Long = 0, val into: Long = 0, val out: Long = 0) {
    /** What your spending really cost you. */
    val net get() = spent - refund - cashback
    val received get() = income + people + refund + cashback
}

fun flows(rows: List<Money>, known: Known): Flows {
    val sums = rows.groupBy { flowOf(it, known) to (it.direction == "credit") }.mapValues { (_, same) -> same.sumOf { it.amountPaise } }
    fun of(flow: Flow, credit: Boolean) = sums[flow to credit] ?: 0
    return Flows(of(Flow.SPENT, false), of(Flow.INCOME, true), of(Flow.PEOPLE, true), of(Flow.REFUND, true), of(Flow.CASHBACK, true),
        of(Flow.BILL, true), of(Flow.BILL, false), of(Flow.MOVED, true), of(Flow.MOVED, false),
        into = sums.filterKeys { it.second }.values.sum(), out = sums.filterKeys { !it.second }.values.sum())
}

// ---- Accounts --------------------------------------------------------------------

enum class Side { HAVE, OWE }

/** Money you have, money you owe, or null: a debit card or UPI only spends what another account has. */
fun sideOf(type: String): Side? = when (type) { "credit_card" -> Side.OWE; "bank_account", "wallet", "cash" -> Side.HAVE; else -> null }
fun sideOf(m: Method) = sideOf(m.type)
fun canPayFrom(type: String) = type == "debit_card" || type == "upi"
fun canBePaidFrom(m: Method) = m.type == "bank_account" || m.type == "credit_card"

/** The account whose money a payment method spends: itself, unless you said that it pays from another one. */
fun accountOf(m: Method, methods: List<Method>): Method =
    if (!canPayFrom(m.type) || m.paysFrom == null) m else methods.firstOrNull { it.id == m.paysFrom && !it.deleted && canBePaidFrom(it) } ?: m

/** Entries of an account: its own, and those of what pays from it. */
fun entriesOf(account: Method, methods: List<Method>, rows: List<Money>): List<Money> {
    val ids = methods.filter { !it.deleted && accountOf(it, methods).id == account.id }.mapTo(HashSet()) { it.id }
    return rows.filter { it.methodId != null && it.methodId in ids }
}

/**
 * What it has, or for a credit card what you owe, now: what you entered, and everything after that. Null until you enter
 * a balance. [rows] are the entries of this account. Below zero on a card: you paid too much.
 */
fun balanceOf(account: Method, rows: List<Money>, zone: ZoneId): Long? {
    val start = account.balancePaise ?: return null
    val at = account.balanceAt ?: return null
    val side = sideOf(account) ?: return null
    val day = at.atZone(zone).toLocalDate()
    // On the day itself, what you entered already has the entries that were there
    val came = rows.filter { it.date > day || (it.date == day && (it.addedAt ?: Instant.MIN) > at) }.sumOf { if (it.direction == "credit") it.amountPaise else -it.amountPaise }
    return if (side == Side.OWE) start - came else start + came
}

/** The days that the next bill of a card covers, and what you spent on it in them. */
data class Cycle(val from: LocalDate, val bill: LocalDate, val spentPaise: Long = 0)

/** The bill is made at the end of [billDay], or of the last day of a shorter month. */
fun billCycle(billDay: Int, today: LocalDate): Cycle {
    fun on(month: YearMonth) = month.atDay(minOf(billDay, month.lengthOfMonth()))
    val month = YearMonth.from(today)
    val next = if (on(month) >= today) month else month.plusMonths(1)
    return Cycle(on(next.minusMonths(1)).plusDays(1), on(next))
}

data class AccountState(val account: Method, val side: Side?, val balance: Long?, val entries: List<Money>, val month: Flows,
    /** What is left of a card's limit. */
    val left: Long?, val cycle: Cycle?)

/** [have] and [owe] are null when no balance is known. */
data class Overview(val have: Long?, val owe: Long?, val accounts: List<AccountState>)

/** Everything the Accounts screen shows. */
fun overview(methods: List<Method>, known: Known, rows: List<Money>, month: YearMonth, today: LocalDate, zone: ZoneId): Overview {
    val live = methods.filterNot { it.deleted }
    fun inMonth(t: Money) = YearMonth.from(t.date) == month
    val accounts = live.filter { accountOf(it, live).id == it.id }.map { account ->
        val own = entriesOf(account, live, rows)
        val side = sideOf(account)
        val balance = balanceOf(account, own, zone)
        val cycle = account.billDay?.takeIf { side == Side.OWE }?.let { billCycle(it, today) }
        AccountState(account, side, balance, own, flows(own.filter(::inMonth), known),
            left = if (side == Side.OWE && account.limitPaise != null && balance != null) account.limitPaise - balance else null,
            cycle = cycle?.copy(spentPaise = flows(own.filter { it.date in cycle.from..cycle.bill }, known).spent))
    }.filter { a -> !a.account.archived || a.entries.any(::inMonth) }
    fun total(side: Side) = accounts.filter { it.side == side && it.balance != null && !it.account.archived }.takeIf { it.isNotEmpty() }?.sumOf { it.balance!! }
    return Overview(total(Side.HAVE), total(Side.OWE), accounts)
}
