package io.github.sinayanaik.expenses.core

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

// When to remind you of card bills, rent, instalments and money you borrowed. Only this app can: a web page cannot wake a phone at a time that you choose.
// Nothing here knows about Android, so all of it can be tested. alerts/BillAlerts.kt sets the alarms.

const val MOST_DAYS = 10
const val MOST_TIMES = 4
private const val STOP_AFTER = 45L                               // so many days after the due date nobody reminds you any more, as under "Coming up"

/**
 * [days]: so many days before a bill is due, 0 is the day itself. [times]: when on those days. [afterDue]: also on every day after that, until it is paid.
 * [onBill]: also when the bank tells of a new bill.
 */
data class AlertPlan(val on: Boolean = true, val days: Set<Int> = setOf(3, 0), val times: List<LocalTime> = listOf(LocalTime.of(9, 0), LocalTime.of(19, 0)), val afterDue: Boolean = true, val onBill: Boolean = false) {
    /** Within what the screen offers, in order. */
    fun tidy() = copy(days = days.filter { it in 0..MOST_DAYS }.sortedDescending().toSet(), times = times.map { it.withSecond(0).withNano(0) }.distinct().sorted().take(MOST_TIMES))

    /** "on|3,0|09:00,19:00|after|quiet" */
    fun asText() = tidy().run { listOf(if (on) "on" else "off", days.joinToString(","), times.joinToString(","), if (afterDue) "after" else "until", if (onBill) "new" else "quiet").joinToString("|") }

    companion object {
        fun of(text: String?): AlertPlan? = runCatching {
            val (on, days, times, after, new) = text!!.split('|')
            AlertPlan(on == "on", days.split(',').filter { it.isNotEmpty() }.map { it.toInt() }.toSet(), times.split(',').filter { it.isNotEmpty() }.map(LocalTime::parse), after == "after", new == "new").tidy()
        }.getOrNull()
    }
}

/** What belongs together, and has one alert at a time: a card, rent, a loan. A bill of a card that is not in the app stands for itself. */
val Due.alertKey: String get() = commitment?.id ?: cardId ?: reminder.id

/** Every plan by [alertKey], and [all] for those without one of their own. */
class AlertPlans(val all: AlertPlan = AlertPlan(), val own: Map<String, AlertPlan> = emptyMap()) {
    fun of(due: Due) = own[due.alertKey] ?: all
}

/** Those that are still to be paid and that this app reminds of: bills of cards, and what you promised. Of other bills their company does. Nobody is reminded to ask for money. */
fun List<Due>.toRemindOf() = filter { (it.reminder.kind == "card" || it.commitment != null && it.commitment.kind != CommitmentKind.LENT) && it.isOpen && it.due != null }

private fun remindsOn(day: LocalDate, bill: Due, plan: AlertPlan): Boolean {
    val before = daysBetween(day, bill.due!!)
    return if (before >= 0) before.toInt() in plan.days
        // Nobody knows whether there was anything to pay: no need to go on about it
        else plan.afterDue && -before <= STOP_AFTER && !(bill.estimated && bill.totalPaise == null)
}

/** Whether the first of its days has come, or it is overdue. */
fun AlertPlan.hasBegun(bill: Due, today: LocalDate) = daysBetween(today, bill.due!!) <= (days.maxOrNull() ?: 0)

/** The first time after [now] at which you want to hear of one of these [bills], as things are now. */
fun nextAlert(bills: List<Due>, plans: AlertPlans, now: LocalDateTime): LocalDateTime? = bills.toRemindOf().mapNotNull { bill ->
    val plan = plans.of(bill)
    if (!plan.on || plan.times.isEmpty()) return@mapNotNull null
    val last = maxOf(bill.due!!.plusDays(STOP_AFTER), now.toLocalDate())
    generateSequence(now.toLocalDate()) { it.plusDays(1) }.takeWhile { it <= last }.filter { remindsOn(it, bill, plan) }
        .flatMap { day -> plan.times.sorted().map(day::atTime) }.firstOrNull { it > now }
}.minOrNull()

/** The bills whose time came between these two, the first one included. Each of them once, however often it was missed while the phone was off. */
fun alertsBetween(bills: List<Due>, plans: AlertPlans, from: LocalDateTime, to: LocalDateTime): List<Due> = bills.toRemindOf().filter { bill ->
    val plan = plans.of(bill)
    // What was missed longer ago than a week is not worth going back to
    plan.on && generateSequence(maxOf(from.toLocalDate(), to.toLocalDate().minusDays(7))) { it.plusDays(1) }.takeWhile { it <= to.toLocalDate() }
        .any { day -> remindsOn(day, bill, plan) && plan.times.any { day.atTime(it) in from..to } }
}
