package io.github.sinayanaik.expenses.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

// What you have promised to pay besides card bills: rent and other fixed payments, loans, purchases on EMI, and money borrowed or lent.
// A commitment says how much and when. Which months are paid follows from the entries, as for the bills in Cards.kt, which calls this.
// A port of js/commitments.js: change both together, then run `node tests/export-golden.mjs`.

enum class CommitmentKind(val key: String, val label: String, val group: String) {
    FIXED("fixed", "Fixed payment", "Fixed payments"), LOAN("loan", "Loan or EMI", "Loans and EMIs"), CARD_EMI("card_emi", "Card purchase on EMI", "Card purchases on EMI"),
    BORROWED("borrowed", "Money you borrowed", "You borrowed"), LENT("lent", "Money you lent", "Others owe you");

    /** Paid again and again, straight from your account. */
    val isRegular get() = this == FIXED || this == LOAN
    val isPersonal get() = this == BORROWED || this == LENT

    companion object { fun of(key: String) = entries.firstOrNull { it.key == key } ?: FIXED }
}

/**
 * [amountPaise]: each time. Borrowed or lent: all of it. [pricePaise]: of a card purchase that is paid in instalments. [every]: so many months from one to the next.
 * [startsOn]: when the first one is due; borrowed or lent: when it is to be paid back. [dueDay]: the day of the month, also when the first month is shorter.
 * [times]: how many from [startsOn] on, if it ends. [timesAll]: how many it was in all. [countsFrom]: payments before this moment were for earlier months.
 * [madeOn]: when you borrowed or lent it, or turned the purchase into EMI. [methodId]: the account that it is paid from, or the card. [doneAt]: you said that it is settled.
 */
data class Commitment(
    val kind: CommitmentKind,
    val name: String,
    val amountPaise: Long,
    val startsOn: LocalDate? = null,
    val payee: String? = null,
    val payeeKey: String? = null,
    val pricePaise: Long? = null,
    val every: Int = 1,
    val dueDay: Int? = null,
    val times: Int? = null,
    val timesAll: Int? = null,
    val countsFrom: Instant? = null,
    val madeOn: LocalDate? = null,
    val methodId: String? = null,
    val categoryId: String? = null,
    val doneAt: Instant? = null,
    val id: String = "",
    val deleted: Boolean = false,
)

/**
 * [dues]: the months, the oldest first. [due]: the oldest that is to be paid now. [next]: the first one after those. [left]: all that is still to come, as far as that is known.
 * [counts]: what it adds to what you owe, or are owed. [timesLeft]: null when it has no end. [payments]: the entries that are linked to it.
 */
data class CommitmentState(val commitment: Commitment, val dues: List<Due>, val due: Due?, val next: Due?, val left: Long, val counts: Long, val timesLeft: Int?, val finished: Boolean, val overdue: Boolean,
    val payments: List<Money>, /** Of a purchase on EMI: the bill that has the next instalment. */ val nextBill: LocalDate? = null) {
    /** What to pay next: the oldest month that is open, or the first one that is still to come. */
    val open: Due? get() = due ?: next
}

private val EARLY = mapOf(CommitmentKind.FIXED to 10L, CommitmentKind.LOAN to 7L)      // a payment that you did not link counts from that many days before the due date, or from the message
private const val NEAR = 7L                                      // the right amount without the right name counts so many days before or after it
private const val NEARLY = 0.9                                   // ₹2,950 to the maid instead of ₹3,000 is that month's
private const val SAME_MONTH = 15L                               // what is kept about one month belongs to the due date at most so far away
private const val MOST = 600                                     // fifty years of months
private const val SOON = 10L                                     // it is to be paid now from that many days before the due date

/** The first day on which something that is [due] then is among what is to be paid now. */
fun soonFrom(due: LocalDate): LocalDate = due.minusDays(SOON)

/** The due date number [i] of a commitment, the first one is 0. */
private fun dueDate(c: Commitment, i: Int, day: Int = c.dueDay ?: c.startsOn!!.dayOfMonth) = inMonth(c.startsOn!!, day, i.toLong() * max(1, c.every))
private fun apart(a: LocalDate, b: LocalDate) = abs(daysBetween(a, b))

// ---- Which months are paid ----------------------------------------------------------

private class Entry(val t: Money, val of: String?) {
    val at: Instant = t.addedAt ?: Instant.MIN
    /** What of it is not given to a month yet. */
    var rest = t.amountPaise
}

/** [states]: one for each commitment that is not deleted, but not of purchases on EMI: see emiOf(). [joined]: the reminders that are about one of their months, so they are no bills of their own. [used]: the entries that paid one. */
internal class Promised(val states: MutableList<CommitmentState>, val joined: Set<String>, val used: MutableSet<String>)

internal fun commitmentsOf(commitments: List<Commitment>, reminders: List<Reminder>, rows: List<Money>, today: LocalDate, dayOf: (Instant) -> LocalDate, isCardBill: (Money) -> Boolean): Promised {
    val live = commitments.filterNot { it.deleted }
    val ids = live.mapTo(HashSet()) { it.id }
    val joined = reminders.filter { it.commitmentId != null }.mapTo(HashSet()) { it.id }
    val used = HashSet<String>()
    val states = mutableListOf<CommitmentState>()
    if (live.isEmpty()) return Promised(states, joined, used)
    val told = reminders.filter { it.commitmentId == null && it.kind != "card" }
    // An entry that pays someone else's bill by its name is not taken for a month that only has the same amount
    val names = (live.map { it.payeeKey } + reminders.filterNot { it.deleted }.map { it.payeeKey }).filterNotTo(HashSet()) { it.isNullOrEmpty() }
    val entries = rows.map { t -> Entry(t, t.commitmentId?.takeIf { it in ids }) }.sortedWith(compareBy({ it.t.date }, { it.at }, { it.t.id }))

    fun regular(c: Commitment, own: List<Entry>): CommitmentState {
        val early = EARLY.getValue(c.kind)
        val from = c.countsFrom?.let(dayOf)
        fun counted(e: Entry) = from == null || e.t.date > from || e.at > c.countsFrom
        val links = own.filter { it.t.direction == "debit" && counted(it) }
        val mine = reminders.filter { it.commitmentId == c.id }
        // Once the bank's name for it is known, only that counts
        val known = !c.payeeKey.isNullOrEmpty() && entries.any { it.t.fromSms && it.t.merchantKey == c.payeeKey }
        val dues = mutableListOf<Due>()

        // Whether a message is about this: from the same company, or the same instalment of a loan
        fun about(r: Reminder) = (!c.payeeKey.isNullOrEmpty() && r.payeeKey == c.payeeKey) || (c.kind == CommitmentKind.LOAN && r.kind == "loan" && r.amountPaise == c.amountPaise)

        fun month(i: Int): Due {
            val day = dueDate(c, i)
            val until = dueDate(c, i + 1).minusDays(early + 1)
            val changed = mine.filter { r -> apart(r.dueOn, day) <= SAME_MONTH && dues.none { it.reminder.id == r.id } }
            val sms = told.filter { it.id !in joined && apart(it.dueOn, day) <= SAME_BILL && about(it) }
            sms.mapTo(joined) { it.id }
            val row = changed.firstOrNull { !it.deleted } ?: changed.firstOrNull() ?: sms.firstOrNull { !it.deleted } ?: sms.firstOrNull()
            val message = row != null && (row.sms != null || row.commitmentId == null)      // the phone can be set not to keep the text of messages
            val due = row?.dueOn ?: day
            val total = row?.amountPaise ?: c.amountPaise
            val skipped = row?.deleted == true
            val r = Reminder(if (c.kind == CommitmentKind.LOAN) "loan" else "bill", c.name, c.payeeKey, total, null, due, row?.bank, row?.last4, row?.sms, row?.sure ?: true, row?.id ?: "due|${c.id}|$day", row?.doneAt, row?.createdAt, skipped, commitmentId = c.id)
            val by = mutableListOf<Entry>()
            var paid = 0L
            if (!skipped && r.doneAt == null) {
                for (e in links) {
                    val whole = e.t.amountPaise
                    if (e.rest == 0L || paid >= total) continue
                    // A little more than a month is not a part of the next one: ₹15,500 with the water is one rent
                    if (e.rest < whole && whole > total && e.rest * 2 < total) { e.rest = 0; continue }
                    val sum = min(e.rest, total - paid)
                    e.rest -= sum
                    by += e
                    paid += sum
                }
                if (paid < total) {
                    val since = listOfNotNull(due.minusDays(early), r.createdAt?.takeIf { message }?.let(dayOf)).min()
                    val free = entries.filter { it.t.direction == "debit" && it.of == null && it.t.id !in used && counted(it) && it.t.date >= since }
                    val named = free.filter { !c.payeeKey.isNullOrEmpty() && it.t.merchantKey == c.payeeKey }
                    val rest = total - paid
                    val exact = named.firstOrNull { it.t.amountPaise == rest }
                        ?: if (known) null else free.firstOrNull { it.t.amountPaise == rest && it.t.merchantKey !in names && !isCardBill(it.t) && apart(due, it.t.date) <= NEAR }
                    for (e in if (exact != null) listOf(exact) else if (c.kind == CommitmentKind.FIXED) named.filter { it.t.date <= until } else emptyList()) { used += e.t.id; by += e; paid += e.t.amountPaise }
                }
            }
            val enough = if (by.any { it.of != null }) total else ceil(total * NEARLY).toLong()
            val state = if (r.doneAt != null || (paid > 0 && paid >= enough)) DueState.PAID else if (paid > 0) DueState.PART else DueState.OPEN
            val left = if (state == DueState.PAID || skipped) 0 else total - paid
            val paidOn = if (state != DueState.PAID) null else by.maxOfOrNull { it.t.date } ?: dayOf(r.doneAt!!)
            return Due(r, null, state, paid, left, overdue = left > 0 && due < today, due = due, paidOn = paidOn, late = by.isNotEmpty() && paidOn != null && paidOn > due, payments = by.map { it.t },
                commitment = c, day = day, stored = row != null, skipped = skipped,
                now = today >= soonFrom(due) || (message && !skipped))       // it is to be paid now from some days before, or from when a message told of it
        }

        var next: Due? = null
        if (c.startsOn != null && c.doneAt == null) for (i in 0 until min(c.times ?: MOST, MOST)) {
            val b = month(i)
            if (!b.now && b.isOpen && !b.skipped) { next = b; break }
            dues += b
        }
        val open = dues.filter { it.isOpen && !it.skipped }
        val timesLeft = if (c.doneAt != null) 0 else c.times?.let { max(0, it - (dues.size - open.size)) }
        val still = open.sumOf { it.leftPaise!! }
        // Of a loan all that is still to come, as far as you said how often. Of anything else the months that are open.
        val left = if (timesLeft == null) still else still + (timesLeft - open.size) * c.amountPaise - (next?.paidPaise ?: 0)
        // What you owe is never without the next one: when no month is open, that one counts
        val counts = if (c.kind == CommitmentKind.LOAN && timesLeft != null) left else if (open.isNotEmpty()) still else next?.leftPaise ?: 0
        return CommitmentState(c, dues.filterNot { it.skipped }, open.firstOrNull(), next, left, counts, timesLeft, timesLeft == 0, open.any { it.overdue }, own.map { it.t })
    }

    for (c in live.filter { it.kind != CommitmentKind.CARD_EMI }.sortedWith(compareBy<Commitment, LocalDate?>(nullsFirst()) { it.startsOn }.thenBy { it.id })) {
        val own = entries.filter { it.of == c.id }
        own.mapTo(used) { it.t.id }
        states += if (c.kind.isPersonal) personal(c, own.map { it.t }, today) else regular(c, own)
    }
    return Promised(states, joined, used)
}

/** Money that a person has from you, or you from them. Only what you linked counts: you may pay them for other things too. */
private fun personal(c: Commitment, own: List<Money>, today: LocalDate): CommitmentState {
    val (by, more) = own.partition { it.direction == if (c.kind == CommitmentKind.BORROWED) "debit" else "credit" }
    val total = c.amountPaise + more.sumOf { it.amountPaise }
    val paid = by.sumOf { it.amountPaise }
    val left = if (c.doneAt != null) 0 else max(0, total - paid)
    val due = c.startsOn
    val last = by.lastOrNull()?.date
    val r = Reminder(c.kind.key, c.name, c.payeeKey, total, null, due ?: c.madeOn ?: today, id = "due|${c.id}", doneAt = c.doneAt, commitmentId = c.id)
    val b = Due(r, null, if (left == 0L) DueState.PAID else if (paid > 0) DueState.PART else DueState.OPEN, paid, left, overdue = left > 0 && due != null && due < today, due = due, paidOn = last.takeIf { left == 0L },
        late = left == 0L && due != null && last != null && last > due, payments = by, commitment = c, day = due, stored = false, now = due != null && today >= soonFrom(due))
    return CommitmentState(c, listOf(b), b.takeIf { left > 0 && it.now }, b.takeIf { left > 0 && due != null && !it.now }, left, left, null, left == 0L, b.overdue, own)
}

// ---- A purchase that a card takes in instalments ---------------------------------------

/** [moves] change what you owe on the card, as entries do. [blocked]: how much of its limit the purchase still takes up. */
internal class Emi(val state: CommitmentState, val moves: List<Move>, val blocked: Long)

/** Its price comes off the running bill on the day it is turned into EMI, and each bill then has one instalment. [bills]: when bills of this card were made, as far as messages or you told. */
internal fun emiOf(c: Commitment, card: Method?, rows: List<Money>, bills: List<LocalDate>, today: LocalDate, dayOf: (Instant) -> LocalDate): Emi {
    val purchase = rows.firstOrNull { it.commitmentId == c.id && it.direction == "debit" }
    val moves = mutableListOf<Move>()
    val times = c.times ?: 0
    val until = c.doneAt?.let(dayOf) ?: today                    // settled early: no more instalments after that
    if (purchase != null && c.pricePaise != null) {
        val day = maxOf(purchase.date, c.madeOn ?: purchase.date)
        moves += Move(day, if (day == purchase.date) purchase.addedAt ?: Instant.MIN else Instant.MIN, -c.pricePaise, null)
    }
    var billed = 0
    var next: LocalDate? = null
    if (c.startsOn != null) for (i in 0 until min(times, MOST)) {
        val wanted = if (card?.billDay != null) dueDate(c, i, card.billDay) else dueDate(c, i)
        // The bank does not make every bill on the same day
        val day = bills.filter { apart(it, wanted) <= SAME_BILL }.minWithOrNull(compareBy({ apart(it, wanted) }, { it })) ?: wanted
        if (day > until) { next = day; break }
        billed++
        moves += Move(day, Instant.MIN, c.amountPaise, null)
    }
    val timesLeft = if (c.doneAt != null) 0 else times - billed
    val left = timesLeft * c.amountPaise
    return Emi(CommitmentState(c, emptyList(), null, null, left, left, timesLeft, timesLeft == 0, false, listOfNotNull(purchase), next.takeIf { timesLeft > 0 }), moves,
        if (c.pricePaise == null || timesLeft == 0) left else (c.pricePaise.toDouble() * timesLeft / (c.timesAll ?: times)).roundToLong())
}

// ---- Changing one -----------------------------------------------------------------------

/** [settled]: months after [startsOn] that are paid already. */
data class GoesOn(val startsOn: LocalDate?, val dueDay: Int?, val times: Int?, val countsFrom: Instant?, val settled: List<Due> = emptyList())

/** Where a changed schedule goes on: at the oldest month that is not paid. Older ones stay as they were, and their payments are not counted again. */
fun goesOn(state: CommitmentState, now: Instant): GoesOn {
    val c = state.commitment
    val open = state.open ?: return GoesOn(c.startsOn, c.dueDay, c.times, c.countsFrom)
    // A month that is paid in part keeps that part
    val since = open.payments.minOfOrNull { it.addedAt ?: now }?.minusMillis(1) ?: now
    val settled = state.dues.filter { !it.isOpen && it.due!! > open.due!! }
    return GoesOn(open.due, c.dueDay, state.timesLeft?.plus(settled.size), since, settled)
}

/** From when the payments of a new one count: the first month may be paid already. */
fun countsFrom(startsOn: LocalDate, kind: CommitmentKind, now: Instant, dayOf: (Instant) -> LocalDate): Instant {
    val first = startsOn.minusDays(EARLY[kind] ?: 0)
    return if (first < dayOf(now)) first.atStartOfDay(ZoneOffset.UTC).toInstant() else now
}
