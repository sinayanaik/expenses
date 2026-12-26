package io.github.sinayanaik.expenses.alerts

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import io.github.sinayanaik.expenses.core.Due
import io.github.sinayanaik.expenses.core.Reminder
import io.github.sinayanaik.expenses.core.alertKey
import io.github.sinayanaik.expenses.core.alertsBetween
import io.github.sinayanaik.expenses.core.hasBegun
import io.github.sinayanaik.expenses.core.nextAlert
import io.github.sinayanaik.expenses.core.toRemindOf
import io.github.sinayanaik.expenses.ledger
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Reminds you of card bills, rent, instalments and money you borrowed, on the days and at the times you chose (core/Alerts.kt). Only the next alarm is set. When it goes off, the bills are
 * read again: one that was paid meanwhile is never announced.
 */
class BillAlerts(private val context: Context, private val now: () -> Instant = Instant::now) {
    private val ledger = context.ledger
    private val notifier = BillNotifier(context)

    /** Shows what is due by now, also what was missed while the phone was off, and sets the next alarm. Run it whenever something may have changed. */
    suspend fun check() = one.withLock { lookAtAll() }

    /**
     * When nothing has changed, as far as is known: the app was started, or the alarm went off. Most often it only has to set the same alarm again, because some phones
     * drop it. Looks at all bills when the alarm is due, and once a day: the app can have been ended before it had looked at a change.
     */
    suspend fun start() = one.withLock {
        val at = now()
        val next = ledger.alarmAt()
        if (next != null && next <= at || ledger.lookedOn() != at.here().toLocalDate()) lookAtAll() else setAlarm(next)
    }

    private suspend fun lookAtAll() {
        val at = now()
        val all = ledger.cards().ahead.toRemindOf()
        val plans = ledger.alertPlans()
        // Of rent that was not paid for months, the oldest month. One that is still to come is none of it yet: this month's rent may be paid by now
        val bills = all.filter { it.commitment == null || plans.of(it).hasBegun(it, at.here().toLocalDate()) }.groupBy { it.alertKey }.mapValues { it.value.first() }
        val ring = linkedMapOf<String, Due>()
        val was = ledger.alarmAt()
        if (was != null && was <= at) for (b in alertsBetween(all, plans, was.here(), at.here())) ring.getOrPut(b.alertKey) { b }
        var next = nextAlert(all, plans, at.here())?.atZone(ZoneId.systemDefault())?.toInstant()
        for ((key, until) in ledger.snoozed()) {
            val bill = bills[key]
            if (bill == null || until <= at) ledger.snooze(key, null) else if (next == null || until < next) next = until
            if (bill != null && until <= at) ring.getOrPut(key) { bill }
        }
        for (b in ring.values) notifier.show(b)
        notifier.keepOnly(all)
        ledger.setAlarmAt(next)
        ledger.setLookedOn(at.here().toLocalDate())
        setAlarm(next)
    }

    /** The bank told of a new bill of a card. */
    suspend fun arrived(r: Reminder) {
        val bill = ledger.cards().due.toRemindOf().firstOrNull { it.commitment == null && it.reminder.dueOn == r.dueOn && it.reminder.last4 == r.last4 && it.reminder.bank == r.bank } ?: return
        if (ledger.alertPlans().of(bill).run { on && onBill }) notifier.show(bill, isNew = true)
    }

    /** "Paid" on an alert. [due] is what it said: if there is another bill by now, that one is not paid by this. */
    suspend fun paid(key: String, due: LocalDate) {
        notifier.cancel(key)
        val bill = open(key).firstOrNull { it.due == due } ?: return check()
        val promise = bill.commitment
        if (promise != null) ledger.payOldest(promise.id)?.let { notifier.showPaid(bill, it) } else if (ledger.payBill(bill) != null) notifier.showPaid(bill)
        check()
    }

    /** "In 3 hours". */
    suspend fun later(key: String) {
        notifier.cancel(key)
        if (open(key).isNotEmpty()) ledger.snooze(key, now() + LATER)
        check()
    }

    private suspend fun open(key: String) = ledger.cards().ahead.toRemindOf().filter { it.alertKey == key }

    private fun Instant.here(): LocalDateTime = atZone(ZoneId.systemDefault()).toLocalDateTime()

    private fun setAlarm(at: Instant?) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val ring = PendingIntent.getBroadcast(context, 0, BillAlarm.ring(context), PendingIntent.FLAG_IMMUTABLE)
        when {
            at == null -> alarms.cancel(ring)
            isExact(context) -> alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), ring)
            else -> alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), ring)
        }
    }

    companion object {
        val LATER: Duration = Duration.ofHours(3)
        private val one = Mutex()                                // a change and an alarm at the same moment must not both show it

        /** Whether this phone rings at the minute, or somewhat later when it is asleep. */
        fun isExact(context: Context) = Build.VERSION.SDK_INT < 31 || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
    }
}
