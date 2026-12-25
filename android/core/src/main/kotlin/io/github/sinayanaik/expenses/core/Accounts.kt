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

private val NEWEST_FIRST = compareByDescending<Money> { it.date }.thenByDescending { it.addedAt ?: Instant.MIN }

/** Where counting starts. [said]: the entry whose SMS has this balance, or null when you entered it. */
data class Start(val paise: Long, val day: LocalDate, val at: Instant, val said: Money?)
// On the day itself, the start already has the entries that were there
private fun Money.isAfter(start: Start) = date > start.day || (date == start.day && (addedAt ?: Instant.MIN) > start.at)

/** What you entered, or what the bank said later in an SMS ("Avl bal"). The latter only for bank accounts: the cards of one bank can share a limit. */
fun startOf(account: Method, rows: List<Money>, zone: ZoneId): Start? {
    val at = account.balanceAt
    val entered = if (account.balancePaise == null || at == null || sideOf(account) == null) null else Start(account.balancePaise, at.atZone(zone).toLocalDate(), at, null)
    if (account.type != "bank_account") return entered
    return rows.sortedWith(NEWEST_FIRST).asSequence().takeWhile { entered == null || it.isAfter(entered) }
        .firstNotNullOfOrNull { t -> t.sms?.let(::balanceIn)?.let { Start(it, t.date, t.addedAt ?: Instant.MIN, t) } } ?: entered
}

/**
 * What it has, or for a credit card what you owe, now: the start, and everything after that. Null as long as neither you
 * nor the bank said. [rows] are the entries of this account. Below zero on a card: you paid too much.
 */
fun balanceOf(account: Method, rows: List<Money>, zone: ZoneId, start: Start? = startOf(account, rows, zone)): Long? {
    if (start == null) return null
    val came = rows.filter { it.isAfter(start) }.sumOf { if (it.direction == "credit") it.amountPaise else -it.amountPaise }
    return if (sideOf(account) == Side.OWE) start.paise - came else start.paise + came
}

/** Whether a balance can be known at all: you entered one, or there is a bank account whose SMS may say it. Spares the work when not. */
fun mayHaveBalance(methods: List<Method>) = methods.any { it.balancePaise != null || it.type == "bank_account" }

// ---- Refunds ---------------------------------------------------------------------

private const val DAYS_BACK = 120L                               // that long after a purchase, the same amount from the same shop is its refund

/** [back]: what came back of a purchase, by its id. [purchase]: the purchase of a refund, by the id of the refund. */
data class Refunds(val back: Map<String, Long> = emptyMap(), val purchase: Map<String, Money> = emptyMap())

/**
 * Which refund belongs to which purchase. UPI refunds have the number of their payment. Without one it is the newest
 * purchase of the same amount at the same shop.
 */
fun refundsOf(rows: List<Money>, known: Known): Refunds {
    val byFlow = rows.groupBy { flowOf(it, known) }
    val refunds = byFlow[Flow.REFUND]?.sortedWith(NEWEST_FIRST.reversed()) ?: return Refunds()
    val bought = byFlow[Flow.SPENT].orEmpty().sortedWith(NEWEST_FIRST)
    val numbers = bought.associateBy { paymentNumber(it.refNo, it.sms) }                       // the oldest one of each
    val shops = bought.groupBy { it.amountPaise to it.merchantKey }
    val back = mutableMapOf<String, Long>()
    val purchase = mutableMapOf<String, Money>()
    for (r in refunds) {
        val p = paymentNumber(r.refNo, r.sms)?.let { numbers[it] }?.takeIf { it.date <= r.date }
            ?: r.merchantKey?.let { key -> shops[r.amountPaise to key]?.firstOrNull { it.id !in back && it.date <= r.date && it.date >= r.date.minusDays(DAYS_BACK) } }
            ?: continue
        purchase[r.id] = p
        back[p.id] = (back[p.id] ?: 0) + r.amountPaise
    }
    return Refunds(back, purchase)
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
    /** The day of the SMS that the balance comes from, or null. */
    val said: LocalDate?,
    /** What is left of a card's limit. */
    val left: Long?, val cycle: Cycle?)

/** [have] and [owe] are null when no balance is known. */
data class Overview(val have: Long?, val owe: Long?, val accounts: List<AccountState>)

/** Everything the Accounts screen shows. [cards]: from cardsOf(), which knows their bills. Then both screens say the same. [promised]: what you owe besides cards, from its totals. */
fun overview(methods: List<Method>, known: Known, rows: List<Money>, month: YearMonth, today: LocalDate, zone: ZoneId, cards: List<CardState> = emptyList(), promised: Long? = null): Overview {
    val live = methods.filterNot { it.deleted }
    fun inMonth(t: Money) = YearMonth.from(t.date) == month
    val accounts = live.filter { accountOf(it, live).id == it.id }.map { account ->
        val own = entriesOf(account, live, rows)
        val side = sideOf(account)
        val start = startOf(account, own, zone)
        val card = cards.firstOrNull { it.card.id == account.id }
        val balance = if (card != null) card.owed else balanceOf(account, own, zone, start)
        val cycle = account.billDay?.takeIf { side == Side.OWE }?.let { billCycle(it, today) }
        AccountState(account, side, balance, own, flows(own.filter(::inMonth), known), start?.said?.date,
            left = if (card != null) card.left else if (side == Side.OWE && account.limitPaise != null && balance != null) account.limitPaise - balance else null,
            cycle = cycle?.copy(spentPaise = flows(own.filter { it.date in cycle.from..cycle.bill }, known).spent))
    }.filter { a -> !a.account.archived || a.entries.any(::inMonth) }
    fun total(side: Side) = accounts.filter { it.side == side && !it.account.archived }.mapNotNull { a -> cards.firstOrNull { it.card.id == a.account.id }.let { if (it != null) it.counts else a.balance } }.takeIf { it.isNotEmpty() }?.sum()
    val onCards = total(Side.OWE)
    return Overview(total(Side.HAVE), if (onCards == null && promised == null) null else (onCards ?: 0) + (promised ?: 0), accounts)
}
