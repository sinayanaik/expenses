package io.github.sinayanaik.expenses.core

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

// Credit cards and everything else that is still to be paid: each bill, what is left of it, and what you owe on each card.
// One pass works all of it out. Every screen and every alert reads it from here, so they cannot disagree.
// A port of js/cards.js: change both together, then run `node tests/export-golden.mjs`.

private val EARLY = mapOf("card" to 20L, "bill" to 10L, "loan" to 7L, "autopay" to 1L)   // a payment counts from that many days before the due date, or from the message
private const val LATE = 45L                                     // and until so many days after it. Then nobody needs to be reminded
private const val TAKEN = 2L                                     // autopay that did not show up as an entry after so many days is not waited for
private const val BOTH_SIDES = 5L                                // the bank and the card tell of one payment within so many days
private const val A_WEEK = 7L                                    // at least that long after a bill was made it is due
private const val MONTHS_BACK = 24L                              // that far back bills are worked out from entries
private val END_OF_DAY = Instant.MAX                             // a bill is made after everything else of its day

enum class DueState { OPEN, PART, PAID }

/**
 * A bill, an instalment or autopay, and how far it is paid. [leftPaise] is null when only a minimum is known, or nothing at all.
 * Of a card bill: [made], [due] (null when neither a message nor the card's settings say), [estimated]: worked out from your entries, no bill was
 * seen; [interest]: the minimum is paid and the day has passed, so it is not overdue, but the rest costs interest; [paidOn]: the day it was paid in full.
 * [gap]: what is not accounted for. [first]: of a bill that has none before it, what your entries say.
 * One month of a [commitment]: [day] is when its schedule has it, [stored]: there is a row for that month, [skipped]: you said that it is not to be paid, [now]: its month has come.
 */
data class Due(val reminder: Reminder, val account: Method?, val state: DueState, val paidPaise: Long, val leftPaise: Long?, val overdue: Boolean,
    val made: LocalDate? = null, val due: LocalDate? = reminder.dueOn, val estimated: Boolean = false, val interest: Boolean = false, val paidOn: LocalDate? = null, val late: Boolean = false,
    val payments: List<Money> = emptyList(), val check: BillCheck? = null,
    val commitment: Commitment? = null, val day: LocalDate? = null, val stored: Boolean = true, val skipped: Boolean = false, val now: Boolean = true,
    val gap: Gap? = null, val first: FirstBill? = null) {
    val isOpen get() = state != DueState.PAID
    val totalPaise get() = reminder.amountPaise
    /** The id of the credit card in the app that this is a bill of, or null. */
    val cardId: String? get() = account?.takeIf { reminder.kind == "card" && it.type == "credit_card" }?.id
    /** What to pay, or the least that is known of it. */
    val toPay: Long? get() = leftPaise ?: reminder.minPaise
    val title: String get() = if (account != null && reminder.kind == "card") account.name
        else (reminder.payee ?: if (reminder.kind == "autopay") "Autopay" else "Bill") + if (reminder.last4 != null && (reminder.kind == "card" || reminder.kind == "loan")) " ••${reminder.last4}" else ""
}

/**
 * What a bill should be: the figure before it (a bill, or what you typed) and everything since. The rest, [difference], is fees, interest, or
 * entries you do not have. [from]: the first day that [sums] cover. [emi]: instalments, less the price of what was turned into them.
 * [bankPaise]: payments that only your bank or you told of, not the card. [earlier]: from the last days of the bill before, and [later]: of the last days
 * of this one, but only in the next.
 */
data class BillCheck(val beforePaise: Long, val beforeDay: LocalDate, val beforeBill: String?, val beforeEstimated: Boolean, val from: LocalDate, val sums: Flows, val bankPaise: Long,
    val expected: Long, val difference: Long?, val emi: Long = 0, val earlier: Long = 0, val later: Long = 0)

/** What your entries of its month add up to. The rest of the bill may be from before. */
data class FirstBill(val from: LocalDate, val paise: Long, val count: Int)

data class NextBill(val made: LocalDate, val due: LocalDate?)

/** [knownOn]: the day of the last figure that you or the bank gave, and [knownBill] the bill it is from, or null when you typed it. [bills]: the newest first.
 * [emi]: what is still to come into its bills, of purchases that it takes in instalments. [sinceEmi]: what of that came since the last bill, less what was turned into it, and [sinceEarlier]
 * what is from before it but was not in it. [missing], [extra]: what its bills of a year have and your entries do not, and the other way round, in [off] bills. [jumps]: what the limit says is missing since the last bill. */
data class CardState(val card: Method, val entries: List<Money>, val owed: Long?, val knownOn: LocalDate?, val knownBill: String?, val bills: List<Due>, val sinceDay: LocalDate?, val since: Flows,
    val next: NextBill?, val emi: Long = 0, val sinceEmi: Long = 0, val limit: Long? = null, val left: Long? = null, val shares: List<Method> = emptyList(),
    val missing: Long = 0, val extra: Long = 0, val off: Int = 0, val jumps: List<LimitJump> = emptyList(), val sinceEarlier: Long = 0) {
    val bill get() = bills.firstOrNull()
    /** What the totals add up: all you owe on it, or the bill alone while the day it was made is not known. */
    val counts: Long? get() = owed ?: bill?.takeIf { it.isOpen }?.leftPaise
}

/**
 * Everything together. [minimum] is of cards only and leaves out [noMinimum] bills, [due] leaves out [noAmount], and [owed] the cards in [notKnown]. Of those in [billOnly] it has only the bill.
 * [cardBills]: how many of the [bills] are of cards. [promised]: how much of [owed] is no card's. [lent]: what others owe you.
 * [missing], [extra], [gaps]: what is not accounted for in the bills of a year, what your entries have too much, and how many bills are off.
 */
data class CardTotals(val due: Long, val bills: Int, val noAmount: Int, val overdue: Int, val minimum: Long, val noMinimum: Int, val owed: Long?, val notKnown: Int, val limit: Long?, val used: Long?, val billOnly: Int,
    val cardBills: Int = bills, val promised: Long? = null, val lent: Long? = null, val missing: Long = 0, val extra: Long = 0, val gaps: Int = 0)

/** [due]: what is still to be paid or was just paid, the next one first. [commitments]: rent, loans and the others. Their months are in [due] too. */
data class Cards(val due: List<Due> = emptyList(), val cards: List<CardState> = emptyList(), val totals: CardTotals = CardTotals(0, 0, 0, 0, 0, 0, null, 0, null, null, 0), val commitments: List<CommitmentState> = emptyList()) {
    /** What an alert can be about: also the next month of a commitment, which is not among [due] until some days before. */
    val ahead: List<Due> get() = due + commitments.mapNotNull { it.next }
}

// ---- The days of a card ----------------------------------------------------------

/** [day] in the month of [date], or [shift] months later. A shorter month ends earlier. */
fun inMonth(date: LocalDate, day: Int, shift: Long = 0): LocalDate = YearMonth.from(date).plusMonths(shift).let { it.atDay(min(day, it.lengthOfMonth())) }

/** When a bill that is due then was made, as far as the card's settings say: on its last bill day at least a week earlier. */
fun madeBefore(card: Method, due: LocalDate): LocalDate? {
    val day = card.billDay ?: return card.dueAfter?.let { due.minusDays(it.toLong()) }
    val latest = due.minusDays(min(A_WEEK, card.dueAfter?.toLong() ?: A_WEEK))
    return inMonth(latest, day).takeIf { it <= latest } ?: inMonth(latest, day, -1)
}

/** When a bill of that day is due: so many days later, or the next time that day of the month comes, at least a week later. */
fun dueAfter(card: Method, made: LocalDate): LocalDate? {
    if (card.dueAfter != null) return made.plusDays(card.dueAfter.toLong())
    val day = card.dueDay ?: return null
    val first = made.plusDays(A_WEEK)
    return inMonth(first, day).takeIf { it >= first } ?: inMonth(first, day, 1)
}

/** The card whose limit this one uses: itself, unless you said that it shares the limit of another. */
fun limitOf(card: Method, methods: List<Method>): Method {
    var at = card
    repeat(5) {
        val from = at.limitFrom ?: return at
        at = methods.firstOrNull { it.id == from && !it.deleted && it.type == "credit_card" && it.id != card.id } ?: return at
    }
    return at
}

// ---- What is known, and what came after --------------------------------------------

private class Figure(val day: LocalDate, val at: Instant, val paise: Long, val bill: Work?)
private fun Move.isAfter(f: Figure) = day > f.day || (day == f.day && at > f.at)

private class CardWork(val card: Method, val entries: List<Money>, start: Start?) {
    val moves = entries.mapTo(mutableListOf()) { moveOf(it) }
    val emis = mutableListOf<Emi>()
    /** Payments that only your bank or you told of, not the card. */
    val fromBank = mutableListOf<Move>()
    val figures = start?.let { mutableListOf(Figure(it.day, it.at, it.paise, null)) } ?: mutableListOf()
    val bills = mutableListOf<Work>()                            // the newest first
    // What is not accounted for, see explain()
    var missing = 0L
    var extra = 0L
    var off = 0
    var jumps: List<LimitJump> = emptyList()

    fun newest(until: LocalDate = LocalDate.MAX, some: (Figure) -> Boolean = { true }) = figures.filter { it.day <= until && some(it) }.maxWithOrNull(compareBy({ it.day }, { it.at }))
    /** What you owe at the end of a day, from a figure that was true before. */
    fun owed(from: Figure, until: LocalDate = LocalDate.MAX) = from.paise + (moves + fromBank).filter { it.isAfter(from) && it.day <= until }.sumOf { it.owe }
}

private class Work(var r: Reminder, val account: Method?, val card: CardWork?, val made: LocalDate?, val due: LocalDate?, val estimated: Boolean) {
    val total get() = r.amountPaise
    var state = DueState.OPEN
    var paid = 0L
    var left: Long? = null
    var overdue = false
    var interest = false
    var paidOn: LocalDate? = null
    var late = false
    var payments: List<Money> = emptyList()
    var check: BillCheck? = null
    var first: FirstBill? = null
    var gap: Gap? = null
    fun now() = Due(r, account, state, paid, left, overdue, made, due, estimated, interest, paidOn, late, payments, check, gap = gap, first = first)
    val result by lazy { now() }     // once everything is known
}

private class Near(val t: Money, val flow: Flow)

// ---- The pass -------------------------------------------------------------------------

/** [deleted]: entries that you removed, and [waiting]: payments that are not saved yet. Both are only to say why a bill is off. */
fun cardsOf(reminders: List<Reminder>, rows: List<Money>, known: Known, today: LocalDate, zone: ZoneId, commitments: List<Commitment> = emptyList(), deleted: List<Money> = emptyList(), waiting: List<Waiting> = emptyList()): Cards {
    val live = known.allMethods
    fun day(at: Instant) = at.atZone(zone).toLocalDate()
    val cards = live.filter { it.type == "credit_card" }.map { card -> entriesOf(card, live, rows).let { CardWork(card, it, startOf(card, it, zone)) } }
    if (cards.isEmpty() && reminders.isEmpty() && commitments.isEmpty()) return Cards()

    fun made(r: Reminder, card: CardWork?): LocalDate? {
        if (r.kind != "card") return null
        if (r.billedOn != null && r.billedOn <= r.dueOn) return r.billedOn
        val made = card?.let { madeBefore(it.card, r.dueOn) } ?: return null
        return minOf(made, r.createdAt?.let(::day) ?: made)      // it cannot be made after it came
    }
    val promised = commitmentsOf(commitments, reminders, rows, today, ::day) { flowOf(it, known) == Flow.BILL }
    val told = reminders.filter { it.id !in promised.joined }.map { r ->
        val account = accountOf(r, live)
        val card = if (r.kind == "card") cards.firstOrNull { it.card.id == account?.id } else null
        Work(r, account, card, made(r, card), r.dueOn, false)
    }
    val list = (onlyOnce(told.filter { !it.r.deleted }) + cards.flatMap { withoutMessage(it, told, today) }).sortedWith(compareBy({ it.r.dueOn }, { it.r.id }))
    for (c in commitments.filter { it.kind == CommitmentKind.CARD_EMI && !it.deleted }) {
        val on = cards.firstOrNull { it.card.id == c.methodId }
        val emi = emiOf(c, on?.card, rows, if (on == null) emptyList() else list.filter { it.card === on && it.made != null && !it.estimated }.map { it.made!! }, today, ::day)
        promised.states += emi.state
        if (on != null) { on.moves += emi.moves; on.emis += emi }
    }

    val oldest = list.minOfOrNull { minOf(it.r.dueOn, it.made ?: it.r.dueOn) }?.let { minOf(it, today) } ?: today
    val near = rows.filter { it.date >= oldest.minusDays(LATE) }.map { Near(it, flowOf(it, known)) }
    val used = promised.used                                                              // one payment ticks off one bill
    used += bothSides(near, cards.mapTo(HashSet()) { it.card.id })

    fun first(b: Work) = b.made?.plusDays(1) ?: minOf(b.r.createdAt?.let(::day) ?: b.r.dueOn, b.r.dueOn.minusDays(EARLY[b.r.kind] ?: 10))
    // The next bill of a card, or of a shop, has in it what was left of this one
    fun same(a: Work, b: Work) = if (a.card != null && b.card != null) a.card === b.card else a.r.who() == b.r.who()
    val next = list.withIndex().associate { (i, b) -> b to if (b.r.kind != "card" && b.r.kind != "bill") null
        else list.subList(i + 1, list.size).firstOrNull { it.r.kind == b.r.kind && it.r.dueOn > b.r.dueOn && same(it, b) } }

    for (b in list) {
        val card = b.card
        if (b.estimated) b.r = b.r.copy(amountPaise = card!!.newest(b.made!!)?.let { card.owed(it, b.made) })
        if (card != null && b.made != null) {
            b.check = check(b, known)
            if (b.total != null && !b.estimated && b.check == null) b.first = firstBill(b)
            b.total?.let { card.figures += Figure(b.made, END_OF_DAY, it, b) }
        }
        val days = first(b)..(next[b]?.let { first(it).minusDays(1) } ?: b.r.dueOn.plusDays(LATE))
        pay(b, near.filter { it.t.id !in used && it.t.date in days }, used, days.endInclusive, ::day)
        b.overdue = b.state != DueState.PAID && b.r.kind != "autopay" && b.r.dueOn < today && b.due != null
        if (b.r.kind == "card" && b.overdue) {
            b.interest = b.total != null && (b.r.minPaise ?: 0) > 0 && b.paid >= b.r.minPaise!!     // the minimum is paid: not late, but the rest costs interest
            b.overdue = !b.interest && !(b.estimated && b.total == null)                            // nobody knows whether there was anything to pay
        }
        card?.bills?.add(0, b)
    }

    explain(cards, rows, known, near.filter { it.flow == Flow.BILL && it.t.direction == "debit" && it.t.id !in used }.map { moveOf(it.t) }, deleted, waiting, today)
    val blocked = cards.associate { c -> c.card.id to c.emis.sumOf { it.blocked } }
    val states = cards.map { finish(it, known, today) }.filter { !it.card.archived || it.bill?.run { !estimated && isOpen } == true }
    val shown = states.map { s ->
        val home = limitOf(s.card, live)
        val group = states.filter { !it.card.archived && limitOf(it.card, live).id == home.id }
        s.copy(limit = home.limitPaise, shares = group.filter { it !== s }.map { it.card },
            // The limit is taken up by the whole price of a purchase on EMI, and given back with each instalment
            left = if (home.limitPaise == null || s.card.archived || group.any { it.owed == null }) null else home.limitPaise - group.sumOf { it.owed!! + blocked.getValue(it.card.id) })
    }.sortedWith(compareBy({ s -> s.bill?.takeIf { it.isOpen && it.due != null }?.let { "0${it.due}" } ?: s.next?.let { "1${it.made}" } ?: "2" }, { it.card.name.lowercase(Locale.ROOT) }, { it.card.id }))

    val due = list.filter { b ->
        val late = daysBetween(b.r.dueOn, today)
        val total = b.total
        when {
            late > (if (b.r.kind == "autopay") TAKEN else LATE) || b.due == null -> false
            b.estimated && (if (total == null) late > 0 else total <= 0) -> false                  // not known, or nothing to pay
            else -> b.state == DueState.PAID || next[b] == null
        }
    }.map { it.result }
    // Of a commitment every month that is not paid stays: the next one has nothing of it in it
    val months = promised.states.filter { it.commitment.kind != CommitmentKind.LENT }.flatMap { s -> s.dues.filter { it.now && (it.isOpen || daysBetween(it.due!!, today) <= LATE) } }
    val all = promised.states.sortedWith(compareBy({ it.commitment.name.lowercase(Locale.ROOT) }, { it.commitment.id }))
    return Cards((due + months).sortedWith(compareBy({ it.reminder.dueOn }, { it.reminder.id })), shown, totals(shown, due, live, months, all), all)
}

fun comingUp(reminders: List<Reminder>, rows: List<Money>, known: Known, today: LocalDate, zone: ZoneId): List<Due> = cardsOf(reminders, rows, known, today, zone).due

/** Instalments that came into a bill, less the price of what was turned into them. */
private fun List<Move>.emi() = filter { it.t == null }.sumOf { it.owe }

/** Two devices may each have a bill of their own for one month. The one with an SMS counts, or else the one that came last. */
private fun onlyOnce(bills: List<Work>): List<Work> {
    val better = compareBy<Work>({ it.r.sms != null }, { it.r.createdAt ?: Instant.MIN }).thenByDescending { it.r.id }
    return bills.filter { b -> b.card == null || bills.none { it !== b && it.card === b.card && abs(daysBetween(it.r.dueOn, b.r.dueOn)) <= SAME_BILL && better.compare(it, b) > 0 } }
}

/** The bills that no message told of: on every bill day since something is known about the card, and always the last one. */
private fun withoutMessage(c: CardWork, bills: List<Work>, today: LocalDate): List<Work> {
    val card = c.card
    val billDay = card.billDay?.takeIf { !card.archived } ?: return emptyList()
    val told = bills.filter { it.card === c && it.made != null } // also removed ones: those are not to come back
    val since = (c.figures.map { it.day } + told.filter { !it.r.deleted && it.total != null }.map { it.made!! }).minOrNull()
    return (0..MONTHS_BACK).map { inMonth(today, billDay, -it) }.filter { it < today }
        .filterIndexed { i, day -> i == 0 || since != null && day >= since }
        .filter { day -> told.none { abs(daysBetween(it.made!!, day)) <= SAME_BILL } }
        .map { day ->
            val due = dueAfter(card, day)
            Work(Reminder("card", card.name, null, null, null, due ?: day.plusDays(EARLY.getValue("card")), card.bank, card.last4, id = "est|${card.id}|$day", methodId = card.id, billedOn = day), card, c, day, due, true)
        }
}

/** Your bank's side of the payments that the card told of too: each is one payment, so it cannot pay another bill. */
private fun bothSides(near: List<Near>, cards: Set<String?>): MutableSet<String> {
    val taken = mutableSetOf<String>()
    val out = near.filter { it.flow == Flow.BILL && it.t.direction == "debit" }
    val byDay = compareBy<Near>({ it.t.date }, { it.t.id })
    for (came in near.filter { it.flow == Flow.BILL && it.t.direction == "credit" && it.t.methodId in cards }.sortedWith(byDay)) {
        fun apart(e: Near) = abs(daysBetween(e.t.date, came.t.date))
        out.filter { it.t.amountPaise == came.t.amountPaise && it.t.methodId != came.t.methodId && it.t.id !in taken && apart(it) <= BOTH_SIDES }
            .minWithOrNull(compareBy<Near> { apart(it) }.then(byDay))?.let { taken += it.t.id }
    }
    return taken
}

private fun List<Near>.sum() = sumOf { it.t.amountPaise }

/** Finds what paid this bill among the entries that [could]. */
private fun pay(b: Work, could: List<Near>, used: MutableSet<String>, until: LocalDate, day: (Instant) -> LocalDate) {
    val r = b.r
    val total = b.total
    val out = could.filter { it.t.direction == "debit" }
    val by: List<Near> = when {
        r.kind == "card" -> {
            val came = if (b.account == null) emptyList() else could.filter { it.t.direction == "credit" && it.flow == Flow.BILL && it.t.methodId == b.account.id }
            val sent = out.firstOrNull { it.flow == Flow.BILL && (it.t.amountPaise == total || it.t.amountPaise == r.minPaise) }       // the bank account's side of it
            val more = (sent?.t?.amountPaise ?: 0) - came.sum()
            val by = if (sent != null && more > 0) listOf(sent) else came
            if (sent != null && more > 0) b.card?.fromBank?.add(Move(sent.t.date, sent.t.addedAt ?: Instant.MIN, -more, sent.t))
            // You said that it is paid, and nothing else shows it
            if (r.doneAt != null && total != null && total > by.sum()) b.card?.fromBank?.add(Move(minOf(day(r.doneAt), until), r.doneAt, by.sum() - total, null))
            by
        }
        r.doneAt != null -> emptyList()
        else -> {
            val named = out.filter { it.t.merchantKey != null && it.t.merchantKey == r.payeeKey }
            val exact = named.firstOrNull { it.t.amountPaise == total }
                ?: out.firstOrNull { it.t.amountPaise == total && it.flow != Flow.BILL && abs(daysBetween(r.dueOn, it.t.date)) <= if (r.kind == "autopay") TAKEN else 7 }
            if (exact != null) listOf(exact) else if (r.kind == "bill") named else emptyList()
        }
    }
    by.forEach { used += it.t.id }
    b.payments = by.map { it.t }
    b.paid = by.sum()
    val whole = total ?: r.minPaise
    val nothing = r.kind == "card" && total != null && total <= 0
    b.state = if (r.doneAt != null || nothing || (b.paid > 0 && b.paid >= (whole ?: 0))) DueState.PAID else if (b.paid > 0) DueState.PART else DueState.OPEN
    b.left = if (b.state == DueState.PAID) 0 else total?.minus(b.paid)
    // The day on which it was paid in full
    var sum = 0L
    val last = if (nothing || whole == null) null else by.sortedBy { it.t.date }.firstOrNull { sum += it.t.amountPaise; sum >= whole }
    b.paidOn = last?.t?.date ?: r.doneAt?.let(day)
    b.late = last != null && b.due != null && last.t.date > b.due
}

private fun check(b: Work, known: Known): BillCheck? {
    val c = b.card!!
    val made = b.made!!
    val before = c.newest(made) ?: return null
    val expected = c.owed(before, made)
    val difference = if (b.estimated) null else b.total?.minus(expected)
    val moves = c.moves.filter { it.isAfter(before) && it.day <= made }
    val bank = c.fromBank.filter { it.isAfter(before) && it.day <= made }
    val check = BillCheck(before.paise, before.day, before.bill?.r?.id, before.bill?.estimated == true, if (before.bill != null) before.day.plusDays(1) else before.day,
        flows(moves.filter { it.on == it.day }.mapNotNull { it.t }, known), -bank.filter { it.on == it.day }.sumOf { it.owe }, expected, difference, moves.emi(), earlier = (moves + bank).fromBefore())
    if (difference == null || abs(difference) < TINY) return check
    val next = inTheNextBill((moves + bank).filter { it.t != null && it.on == it.day }, made, difference)
    next.forEach { it.day = made.plusDays(1) }
    val later = next.sumOf { it.owe }
    return check.copy(expected = expected - later, difference = difference + later, later = later)
}

/** What the bank did not put into the bill before. */
private fun List<Move>.fromBefore() = filter { it.t != null && it.on != it.day }.sumOf { it.owe }

private fun firstBill(b: Work): FirstBill {
    val c = b.card!!
    val made = b.made!!
    val from = (c.card.billDay?.let { inMonth(made, it, -1) } ?: made.minusDays(30)).plusDays(1)
    val own = c.moves.filter { it.day in from..made }
    return FirstBill(from, own.sumOf { it.owe }, own.count { it.t != null })
}

/** Every bill gets its gap. [sent]: payments from your bank that no bill used. */
private fun explain(cards: List<CardWork>, rows: List<Money>, known: Known, sent: List<Move>, deleted: List<Money>, waiting: List<Waiting>, today: LocalDate) {
    val live = known.allMethods
    for (b in cards.flatMap { it.bills }) {
        val check = b.check
        val off = check?.difference?.takeIf { abs(it) >= TINY } ?: continue
        b.gap = Gap(off, check.from, b.r.gapOkPaise != null && abs(b.r.gapOkPaise!! - off) < TINY)
    }
    val home = live.associate { it.id to accountOf(it, live).id }
    val limits = HashMap<CardWork, Pair<List<LimitJump>, MutableSet<LimitJump>>>()                 // one gap is told of once, also when cards share the limit
    for (group in cards.groupBy { limitOf(it.card, live).id }.values) {
        val jumps = limitJumps(group.flatMap { c -> c.moves.mapNotNull { it.t } }.map { moveOf(it, limit = limitIn(it.sms)) })
        val claimed = identitySet<LimitJump>()
        group.forEach { limits[it] = jumps to claimed }
    }
    // Its message names the account, or the bill there adds up with it: then it is not from here
    val lastFour = live.associate { it.id to it.last4?.ifEmpty { null } }
    fun certain(t: Money) = t.methodId != null && lastFour[t.methodId]?.let { t.sms?.contains(it) } == true
    fun fits(t: Money) = t.methodId != null && cards.firstOrNull { it.card.id == home[t.methodId] }?.bills?.any { b -> b.check?.difference != null && b.gap == null && t.date in b.check!!.from..b.made!! } == true
    val open = cards.flatMap { it.bills }.filter { it.gap?.ok == false }.sortedWith(compareBy({ it.made!! }, { it.r.id }))
    if (open.isNotEmpty()) {
        val events = rows.map { moveOf(it, flowOf(it, known)) }.filter { !certain(it.t!!) && !fits(it.t) }
        val back = refundsOf(rows, known).back
        for (b in open) {
            val c = b.card!!
            val made = b.made!!
            val check = b.check!!
            fun here(methodId: String?) = methodId != null && home[methodId] == c.card.id
            val told = c.newest(made.minusDays(1)) { it.bill?.estimated != true }
            val from = if (told == null) check.from else if (told.bill != null) told.day.plusDays(1) else told.day
            val (jumps, claimed) = limits.getValue(c)
            val (reasons, rest) = reasonsFor(b.gap!!.paise, from, made, own = c.moves.filter { it.t != null }, others = events.filter { !here(it.t!!.methodId) },
                deleted = deleted.filter { here(it.methodId) }.map { moveOf(it) }, waiting = waiting.filter { here(it.methodId) }.map { Move(it.day, Instant.MIN, if (it.direction == "credit") -it.paise else it.paise, null) },
                jumps = jumps, claimed = claimed, sent = sent, back = back, prev = c.bills.firstOrNull { it.r.id == check.beforeBill }?.now(), emi = c.moves.filter { it.t == null && it.owe > 0 && it.day in check.from..made }.sumOf { it.owe })
            b.gap = b.gap!!.copy(from = from, reasons = reasons, rest = rest)
        }
    }
    for (c in cards) {
        val last = c.bills.firstNotNullOfOrNull { it.made }
        val recent = c.bills.filter { it.gap?.ok == false && isRecent(it.made!!, today) }.map { it.gap!!.paise }
        c.missing = recent.sumOf { max(0, it) }
        c.extra = recent.sumOf { max(0, -it) }
        c.off = recent.size
        val (jumps, claimed) = limits.getValue(c)
        c.jumps = if (last == null) emptyList() else jumps.filter { it.paise > 0 && it.to > last && it !in claimed }
    }
}

/** What follows once all bills of a card are known. */
private fun finish(c: CardWork, known: Known, today: LocalDate): CardState {
    val card = c.card
    val owed = c.newest()?.let { c.owed(it) }
    // The last figure that you or the bank gave: a bill that is worked out is none
    val given = c.newest { it.bill?.estimated != true }
    val bill = c.bills.firstOrNull()
    if (bill != null && bill.state != DueState.PAID && owed != null && given != null) {
        // You never have to pay more than you owe: money back from a shop comes off the bill too. Only when what you owe is newer than the bill.
        val covers = if (bill.made != null) given.day > bill.made || given.bill === bill || (bill.estimated && bill.total != null) else given.bill == null && bill.r.createdAt != null && given.at > bill.r.createdAt
        val most = max(0, owed)
        if (covers && bill.left.let { if (it == null) most == 0L else it > most }) {
            bill.left = most
            if (most == 0L) { bill.state = DueState.PAID; bill.overdue = false; bill.interest = false }
        }
    }
    val last = c.bills.firstNotNullOfOrNull { it.made }
    val cycle = card.billDay?.let { billCycle(it, today) }
    val from = last?.plusDays(1) ?: cycle?.from
    val next = cycle?.bill?.let { if (last != null && daysBetween(last, it) <= SAME_BILL) billCycle(card.billDay, it.plusDays(1)).bill else it }       // this month's was made already
    return CardState(card, c.entries, owed, given?.day, given?.bill?.r?.id, c.bills.map { it.result }, from, if (from == null) Flows() else flows(c.entries.filter { it.date >= from }, known),
        next?.let { NextBill(it, dueAfter(card, it)) }, c.emis.sumOf { it.state.left }, if (from == null) 0 else c.moves.filter { it.day >= from }.emi(),
        missing = c.missing, extra = c.extra, off = c.off, jumps = c.jumps, sinceEarlier = if (from == null) 0 else (c.moves + c.fromBank).filter { it.on < from && it.day >= from }.fromBefore())
}

private fun totals(cards: List<CardState>, due: List<Due>, methods: List<Method>, months: List<Due>, states: List<CommitmentState>): CardTotals {
    val now = cards.filter { !it.card.archived }
    // Also bills of cards that are not in the app
    val ids = methods.filter { it.type == "credit_card" }.mapTo(HashSet()) { it.id }
    val open = (cards.mapNotNull { it.bill } + due.filter { it.reminder.kind == "card" && it.account?.id !in ids }).filter { it.isOpen }
    val limits = now.filter { it.left != null }.associateBy { limitOf(it.card, methods).id }.values
    val dues = months.filter { it.isOpen }
    val owing = states.filter { it.commitment.kind != CommitmentKind.LENT && !it.finished }
    val lent = states.filter { it.commitment.kind == CommitmentKind.LENT && !it.finished }
    val promised = if (owing.isEmpty()) null else owing.sumOf { it.counts }
    val counted = now.mapNotNull { it.counts }
    return CardTotals((open + dues).sumOf { it.leftPaise ?: 0 }, open.size + dues.size, open.count { it.leftPaise == null }, (open + dues).count { it.overdue },
        open.sumOf { b -> b.reminder.minPaise?.let { min(max(0, it - b.paidPaise), b.leftPaise ?: Long.MAX_VALUE) } ?: 0 }, open.count { it.reminder.minPaise == null },
        if (counted.isEmpty() && promised == null) null else counted.sum() + (promised ?: 0), now.size - counted.size,
        limits.takeIf { it.isNotEmpty() }?.sumOf { it.limit!! }, limits.takeIf { it.isNotEmpty() }?.sumOf { it.limit!! - it.left!! }, now.count { it.owed == null && it.counts != null },
        cardBills = open.size, promised = promised, lent = if (lent.isEmpty()) null else lent.sumOf { it.left },
        missing = now.sumOf { it.missing }, extra = now.sumOf { it.extra }, gaps = now.sumOf { it.off })
}
