package io.github.sinayanaik.expenses.core

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.Collections
import java.util.IdentityHashMap
import kotlin.math.abs

// What a card bill has and your entries do not, or the other way round: how much it is, and what it may be.
// Only an entry changes how much it is. The reasons are hints: each names something that you can put right.
// A port of js/gaps.js: change both together, then run `node tests/export-golden.mjs`.

/** Less than a rupee is rounding. */
const val TINY = 100L
private const val LAST_DAYS = 3L                                 // what you bought on the last days before a bill may come into the next one
private const val LAG = 5L                                       // so many days it can take until money back shows in the limit
private const val ROUNDED = 200L                                 // some banks write the limit without paise
private const val TWICE = 3L                                     // the same purchase, entered again so many days later
private const val REFUND_DAYS = 120L                             // a purchase can come back for so long
private const val COST = 0.1                                     // interest and tax of up to two months, ...
private const val LATE_FEE = 160000L                             // ... and the highest late fee with its tax
private const val TAX = 0.18                                     // on the interest that is in an instalment

enum class ReasonType {
    // The bill is higher. NOWHERE: an entry without an account, of another sum
    WAITING, DELETED, CHARGES, NOWHERE,
    // The bill is lower. SENT: your bank paid that to a card
    TWICE, SENT, REFUND,
    // Either
    ELSEWHERE, LIMIT,
}
/** Why interest or tax is likely: the bill before was paid late, or in part, or something is on EMI. */
enum class Charge { LATE, PART, EMI }

/** [entry]: what it is about, and [other] the same purchase again. [from], [to]: between those days the limit fell. [count]: how many wait. */
data class Reason(val type: ReasonType, val paise: Long, val entry: Money? = null, val other: Money? = null, val from: LocalDate? = null, val to: LocalDate? = null, val count: Int = 0, val charge: Charge? = null)

/**
 * [paise]: what the bill has and your entries do not, less than 0 when they have more. [from]: the first day on which it may have come about.
 * [ok]: you said that it can stay so. [rest]: how much of it has no reason.
 */
data class Gap(val paise: Long, val from: LocalDate, val ok: Boolean, val reasons: List<Reason> = emptyList(), val rest: Long = maxOf(0, paise))

/** Between two messages the limit fell by [paise] more than your entries say, or rose when it is less than 0. */
data class LimitJump(val paise: Long, val from: LocalDate, val to: LocalDate)

/** A payment that is not saved yet. */
data class Waiting(val day: LocalDate, val direction: String, val paise: Long, val methodId: String?)

/** Something that changes what you owe: [owe] is what it adds. [on]: its own day. [limit]: what its message says is left of the limit. */
internal class Move(val on: LocalDate, val at: Instant, val owe: Long, val t: Money?, val flow: Flow? = null, val limit: Long? = null) {
    /** The day that it counts from: later when the bank put it into the next bill. */
    var day = on
}
internal fun moveOf(t: Money, flow: Flow? = null, limit: Long? = null) = Move(t.date, t.addedAt ?: Instant.MIN, if (t.direction == "credit") -t.amountPaise else t.amountPaise, t, flow, limit)

private fun List<Move>.owe() = sumOf { it.owe }
private val NEWEST = compareByDescending<Move> { it.day }.thenByDescending { it.at }.thenByDescending { it.t!!.id }

/** Which of the last entries before a bill are not in it but in the next one: exactly one, or all of the last days. The bill is [off] by so much. */
internal fun inTheNextBill(events: List<Move>, made: LocalDate, off: Long): List<Move> {
    val last = events.filter { it.day <= made && daysBetween(it.day, made) < LAST_DAYS }.sortedWith(NEWEST)
    fun fits(group: List<Move>) = group.isNotEmpty() && abs(group.owe() + off) < TINY
    last.firstOrNull { fits(listOf(it)) }?.let { return listOf(it) }
    for (back in 0 until LAST_DAYS) {
        val all = last.filter { daysBetween(it.day, made) <= back }
        listOf(all, all.filter { it.owe > 0 }).firstOrNull(::fits)?.let { return it }
    }
    return emptyList()
}

// ---- What the limit says -----------------------------------------------------------

/**
 * Two messages that tell what is left of the limit also tell how much was spent between them. What the entries do not have of that,
 * or less than 0 when more came back than the entries say. [events]: those of all cards that share the limit.
 */
internal fun limitJumps(events: List<Move>): List<LimitJump> {
    val mixed = events.filter { it.limit != null && it.owe <= 0 }.mapTo(HashSet()) { it.day }
    // Nobody tells the order of a day. When everything was spent, the limit only went down
    val told = events.filter { it.limit != null }.sortedWith(compareBy<Move> { it.day }.then { a, b -> if (a.day in mixed) a.at.compareTo(b.at) else b.limit!!.compareTo(a.limit!!) }.thenBy { it.t!!.id })
    val others = events.filter { it.limit == null }.sortedWith(compareBy({ it.day }, { it.t!!.id }))
    val jumps = mutableListOf<LimitJump>()
    val old = identitySet<Move>()
    var open = emptyList<Move>()                                 // what the limit may not have yet
    var at = 0
    for ((i, now) in told.withIndex()) {
        val came = mutableListOf<Move>()
        while (at < others.size && others[at].day <= now.day) came += others[at++]
        if (i == 0) {
            open = came.filter { if (it.owe > 0) it.day == now.day else daysBetween(it.day, now.day) <= LAG }
            old += open
            continue
        }
        val before = told[i - 1]
        open = open + came
        val (sure, may) = open.partition { it !in old && if (it.owe > 0) it.day < now.day else daysBetween(it.day, now.day) > LAG }
        val off = before.limit!! - now.limit!! - now.owe - sure.owe()
        // Of these the one that explains the most, and none when that is as good
        val has = (listOf(emptyList(), may, may.filter { it.owe > 0 }, may.filter { it.owe <= 0 }) + may.map { listOf(it) }).minBy { abs(off - it.owe()) }
        val paise = off - has.owe()
        if (abs(paise) >= ROUNDED) jumps += LimitJump(paise, before.day, now.day)
        val seen = identitySet<Move>().apply { addAll(sure); addAll(has) }
        open = open.filter { it !in seen && !(it in old && (it.owe > 0 || daysBetween(it.day, now.day) > LAG)) }
    }
    return jumps
}

internal fun <T> identitySet(): MutableSet<T> = Collections.newSetFromMap(IdentityHashMap())

// ---- What it may be ------------------------------------------------------------------

/**
 * The reasons for a gap of [paise] between [from] and [made]. [own]: what is on the card, [others]: entries on other accounts, [deleted] and [waiting]: of this card,
 * [jumps]: of its limit, less those in [claimed], [sent]: payments from your bank that nothing else used, [back]: what came back of a purchase,
 * [prev]: the bill before, and [emi]: instalments in this one.
 */
internal fun reasonsFor(paise: Long, from: LocalDate, made: LocalDate, own: List<Move>, others: List<Move>, deleted: List<Move>, waiting: List<Move>, jumps: List<LimitJump>, claimed: MutableSet<LimitJump>,
    sent: List<Move>, back: Map<String, Long>, prev: Due?, emi: Long): Pair<List<Reason>, Long> {
    val reasons = mutableListOf<Reason>()
    var rest = paise
    fun has(e: Move, a: LocalDate = from, z: LocalDate = made) = e.day in a..z
    fun equal(a: Long, b: Long) = abs(a - b) < TINY
    fun take(r: Reason) { reasons += r; rest -= r.paise }
    val wait = waiting.filter { has(it) }
    if (wait.isNotEmpty()) take(Reason(ReasonType.WAITING, wait.owe(), count = wait.size))
    val near = jumps.filter { it !in claimed && it.to >= from && it.from <= made }

    if (rest >= TINY) {
        val gone = deleted.filter { d -> has(d) && d.owe > 0 && own.none { it.owe == d.owe && abs(daysBetween(it.on, d.day)) < TWICE } }.sortedWith(NEWEST).map { ReasonType.DELETED to it }
        val away = others.filter { has(it) && it.flow == Flow.SPENT }.sortedWith(compareBy<Move> { it.t!!.methodId != null }.then(NEWEST)).map { ReasonType.ELSEWHERE to it }
        val left = (gone + away).toMutableList()
        fun find(sum: Long, a: LocalDate = from, z: LocalDate = made): Boolean {
            val at = left.indexOfFirst { (_, e) -> has(e, a, z) && equal(abs(e.owe), sum) }
            if (at < 0) return false
            val (type, e) = left.removeAt(at)
            take(Reason(type, abs(e.owe), e.t))
            return true
        }
        if (!find(rest)) {
            for (j in near) {
                if (j.paise <= 0 || j.paise >= rest + TINY) continue
                claimed += j
                if (!find(j.paise, maxOf(j.from, from), minOf(j.to, made))) take(Reason(ReasonType.LIMIT, j.paise, from = j.from, to = j.to))
            }
            if (rest >= TINY) find(rest)
        }
        val before = prev?.totalPaise
        val why = when {
            prev == null -> null
            prev.late -> Charge.LATE
            before != null && prev.paidPaise < before && prev.state != DueState.PAID -> Charge.PART
            else -> null
        }
        if (rest >= TINY && why != null && rest <= (before ?: 0) * COST + LATE_FEE) take(Reason(ReasonType.CHARGES, rest, charge = why))
        else if (rest >= TINY && emi > 0 && rest <= emi * TAX) take(Reason(ReasonType.CHARGES, rest, charge = Charge.EMI))
        // Not the same sum, but nobody knows where it belongs
        if (rest >= TINY) left.filter { (type, e) -> type == ReasonType.ELSEWHERE && e.t!!.methodId == null && abs(e.owe) < rest + TINY }.take(3).forEach { (_, e) -> reasons += Reason(ReasonType.NOWHERE, abs(e.owe), e.t) }
    } else if (rest <= -TINY) {
        val sum = -rest
        val bought = own.filter { it.owe > 0 && equal(it.owe, sum) }.sortedWith(NEWEST)
        val again = bought.filter { has(it) }.firstNotNullOfOrNull { e ->
            bought.firstOrNull { o -> o !== e && NEWEST.compare(e, o) < 0 && abs(daysBetween(e.on, o.on)) < TWICE && (e.t!!.merchantKey == null || o.t!!.merchantKey == null || e.t.merchantKey == o.t.merchantKey) }?.let { e to it }
        }
        if (again != null) reasons += Reason(ReasonType.TWICE, -sum, again.first.t, again.second.t)
        val paid = sent.filter { has(it) && equal(abs(it.owe), sum) }.sortedWith(NEWEST).firstOrNull()
        val away = others.filter { has(it) && it.flow == Flow.BILL && it.t!!.direction == "credit" && equal(abs(it.owe), sum) }.sortedWith(NEWEST).firstOrNull()
        if (paid != null) reasons += Reason(ReasonType.SENT, -sum, paid.t)
        if (away != null) reasons += Reason(ReasonType.ELSEWHERE, -sum, away.t)
        if (again == null && paid == null) bought.firstOrNull { it.on <= made && daysBetween(it.on, made) <= REFUND_DAYS && it.t!!.id !in back }?.let { reasons += Reason(ReasonType.REFUND, -sum, it.t) }
        near.firstOrNull { equal(-it.paise, sum) }?.let { claimed += it; reasons += Reason(ReasonType.LIMIT, -sum, from = it.from, to = it.to) }
    }
    return reasons to if (rest >= TINY) rest else 0
}

/** An entry that was gone again within minutes: you took it back. That one is not to be suggested. */
fun takenBack(createdAt: Instant?, deletedAt: Instant) = createdAt != null && Duration.between(createdAt, deletedAt) < SOON
private val SOON = Duration.ofMinutes(10)

/** How far back something that is not accounted for is counted. */
fun isRecent(made: LocalDate, today: LocalDate) = made >= today.minusDays(365)
