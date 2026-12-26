package io.github.sinayanaik.expenses

import io.github.sinayanaik.expenses.core.CommitmentForm
import io.github.sinayanaik.expenses.core.CommitmentKind
import io.github.sinayanaik.expenses.core.DueState
import io.github.sinayanaik.expenses.core.Reminder
import io.github.sinayanaik.expenses.ui.shortDate
import java.time.temporal.ChronoUnit
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.sinayanaik.expenses.alerts.BillAlarm
import io.github.sinayanaik.expenses.alerts.BillAlerts
import io.github.sinayanaik.expenses.core.AlertPlan
import io.github.sinayanaik.expenses.core.Method
import io.github.sinayanaik.expenses.sms.ReviewNotifier
import io.github.sinayanaik.expenses.sms.handleSms
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.time.Duration

/** Reminders of card bills as the phone sees them: the alarm that is set, and what appears. Which days and times these are is tested in core. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class BillAlertsTest {
    private val app = ApplicationProvider.getApplicationContext<App>()
    private val today = LocalDate.now()
    private var now = at(0, "08:00")

    @Before fun aPhoneThatAllowsIt() {
        app.watching?.cancel()                                   // here the test says when to look, and what time it is
        shadowOf(app).grantPermissions("android.permission.POST_NOTIFICATIONS")
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    private fun at(days: Long, time: String): Instant = today.plusDays(days).atTime(LocalTime.parse(time)).atZone(ZoneId.systemDefault()).toInstant()
    private fun alerts() = BillAlerts(app) { now }
    private fun look(days: Long, time: String) { now = at(days, time); runBlocking { alerts().check() } }
    private fun alarm(): Instant? = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.also { assertTrue("only one at a time", it.size < 2) }.singleOrNull()?.let { Instant.ofEpochMilli(it.triggerAtMs) }
    private fun shown(): List<Notification> = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications
    private fun Notification.title() = extras.getCharSequence(Notification.EXTRA_TITLE).toString()
    private fun Notification.text() = extras.getCharSequence(Notification.EXTRA_TEXT).toString()
    private fun card() = runBlocking { app.ledger.cards().cards.first { it.card.last4 == "1046" } }

    /** A bill of ₹12,000 that is due in so many days. */
    private fun bill(inDays: Long, card: Method = card().card): Method = runBlocking {
        app.ledger.saveBill(card.id!!, null, 12_000_00, 600_00, minOf(today, today.plusDays(inDays)).minusDays(1), today.plusDays(inDays))
        card
    }

    private fun until(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!check()) {
            if (System.currentTimeMillis() > end) throw AssertionError(what)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    @Test fun setsOnlyTheNextAlarm() {
        look(0, "08:00")
        assertNull("nothing to pay", alarm())
        bill(5)
        look(0, "08:00")
        assertEquals("three days before", at(2, "09:00"), alarm())
        assertTrue("nothing yet", shown().isEmpty())
        runBlocking { app.ledger.setAlertPlan(null, AlertPlan(days = setOf(4), times = listOf(LocalTime.of(20, 15)))) }
        look(0, "08:00")
        assertEquals("the day and time you chose", at(1, "20:15"), alarm())
        runBlocking { app.ledger.setAlertPlan(null, AlertPlan(on = false)) }
        look(0, "08:00")
        assertNull("off", alarm())
    }

    @Test fun anAlertSaysWhatToPayAndWhen() {
        bill(3)
        look(0, "08:59"); assertEquals(at(0, "09:00"), alarm()); assertTrue(shown().isEmpty())
        look(0, "09:00")
        val alert = shown().single()
        assertEquals("₹12,000.00 · SBI Credit Card", alert.title())
        assertTrue(alert.text(), alert.text().endsWith("in 3 days · minimum ₹600.00"))
        assertEquals(listOf("Paid", "In 3 hours"), alert.actions.map { it.title })
        assertEquals("a payment asks for the fingerprint, a delay does not", listOf(true, false), alert.actions.map { it.isAuthenticationRequired })
        assertEquals("nothing about it on the lock screen", "A card bill is to be paid", alert.publicVersion.title())
        assertEquals(at(0, "19:00"), alarm())
        app.getSystemService(NotificationManager::class.java).cancelAll()
        look(0, "09:01")
        assertTrue("not a second time", shown().isEmpty())
    }

    @Test fun goesOnUntilItIsPaid() {
        bill(-4)
        look(0, "08:00"); assertEquals("overdue: today again", at(0, "09:00"), alarm())
        look(0, "09:00")
        assertTrue(shown().single().text(), shown().single().text().startsWith("Overdue since"))
        shown().single().actions.first { it.title == "Paid" }.actionIntent.send()
        until("not paid") { !card().bill!!.isOpen }
        until("no answer") { shown().any { it.title() == "Paid: SBI Credit Card" } }
        until("still there") { shown().none { it.title().endsWith("· SBI Credit Card") } }
        assertEquals("a payment like any other", listOf(12_000_00L), runBlocking { app.ledger.entries().rows }.map { it.amountPaise })
        until("still set") { alarm() == null }
    }

    @Test fun whatWasPaidMeanwhileIsNotAnnounced() {
        val card = bill(3)
        look(0, "08:00"); assertEquals(at(0, "09:00"), alarm())
        runBlocking { app.ledger.payCard(card.id!!, 12_000_00) }
        look(0, "09:00")
        assertTrue(shown().isEmpty()); assertNull(alarm())
    }

    @Test fun payingInTheAppTakesTheAlertAway() {
        val card = bill(3)
        look(0, "08:00"); look(0, "09:00"); assertEquals(1, shown().size)
        runBlocking { app.ledger.payCard(card.id!!, 5_000_00) }
        look(0, "09:05"); assertEquals("not all of it", 1, shown().size)
        runBlocking { app.ledger.payCard(card.id!!, 7_000_00) }
        look(0, "09:06"); assertTrue(shown().isEmpty())
    }

    @Test fun inThreeHours() {
        bill(3)
        look(0, "08:00"); look(0, "09:00")
        runBlocking { alerts().later(card().card.id!!) }
        assertTrue(shown().isEmpty()); assertEquals(at(0, "12:00"), alarm())
        look(0, "11:59"); assertTrue(shown().isEmpty())
        look(0, "12:00"); assertEquals(1, shown().size); assertEquals(at(0, "19:00"), alarm())
        // Paid in the meantime
        runBlocking { alerts().later(card().card.id!!); app.ledger.payCard(card().card.id!!, 12_000_00) }
        look(0, "12:01"); assertNull(alarm())
        look(0, "15:00"); assertTrue(shown().isEmpty())
    }

    @Test fun missedWhileThePhoneWasOff() {
        bill(0)
        look(-4, "10:00"); assertEquals(at(-3, "09:00"), alarm())
        look(0, "10:00")
        assertEquals("once, however many were missed", 1, shown().size)
        assertEquals(at(0, "19:00"), alarm())
    }

    /** Android forgets the alarm then. */
    @Test fun setAgainAfterARestartOrAnotherClock() {
        bill(5)
        for (action in listOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED)) {
            app.getSystemService(AlarmManager::class.java).cancel(PendingIntent.getBroadcast(app, 0, BillAlarm.ring(app), PendingIntent.FLAG_IMMUTABLE)); assertNull(alarm())
            app.sendBroadcast(Intent(action).setClass(app, BillAlarm::class.java))
            until("$action does not set it") { alarm() == at(2, "09:00") }
        }
    }

    // ---- Without reading everything each time an SMS wakes the app ----

    private fun forgetAlarm() = app.getSystemService(AlarmManager::class.java).cancel(PendingIntent.getBroadcast(app, 0, BillAlarm.ring(app), PendingIntent.FLAG_IMMUTABLE)).also { assertNull(alarm()) }
    private fun startApp(days: Long, time: String) { now = at(days, time); runBlocking { alerts().start() } }

    @Test fun startingTheAppOnlySetsTheSameAlarmAgain() {
        bill(5)
        look(0, "08:00"); assertEquals(at(2, "09:00"), alarm())
        // Nobody tells the alerts of this, so what the alarm says shows whether the bills were looked at
        runBlocking { app.ledger.setAlertPlan(null, AlertPlan(days = setOf(4))) }
        forgetAlarm()
        startApp(0, "08:05"); assertEquals("some phones drop the alarm", at(2, "09:00"), alarm())
        startApp(1, "08:00"); assertEquals("once a day it looks", at(1, "09:00"), alarm())
        startApp(1, "09:00"); assertEquals("the alarm is due", 1, shown().size); assertEquals(at(1, "19:00"), alarm())
        app.getSystemService(NotificationManager::class.java).cancelAll()
        startApp(1, "09:00"); assertTrue("not a second time", shown().isEmpty()); assertEquals(at(1, "19:00"), alarm())
    }

    @Test fun withNothingToPayThereIsNoAlarmToSetAgain() {
        startApp(0, "08:00"); assertNull(alarm())
        startApp(0, "08:05"); assertNull(alarm())
    }

    /** Android may end the app as soon as the SMS or the button is dealt with. */
    @Test fun aReminderSetsTheAlarmBeforeTheAppCanEnd() {
        assertNull(alarm())
        runBlocking { handleSms(app, "VM-SBICRD", "Your SBI Credit Card ending 1046 statement is generated. Total Amount Due: Rs.12,345.00, Minimum Amount Due: Rs.617.00. Due date: ${today.plusDays(18).format(DateTimeFormatter.ofPattern("dd-MM-yy"))}.") }
        assertEquals(at(15, "09:00"), alarm())
    }

    @Test fun savingFromTheBannerLooksAtTheBills() {
        bill(5); assertNull(alarm())
        runBlocking { handleSms(app, "VM-SBICRD", "Rs.1,002.00 spent on your SBI Credit Card ending 1046 at ZEPTO on ${today.format(DateTimeFormatter.ofPattern("dd/MM/yy"))}.", bannerAfter = Duration.ZERO) }
        press("Save")
        until("not looked at") { alarm() == at(2, "09:00") }
    }

    @Test fun aPhoneThatDoesNotAllowExactTimes() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        bill(5)
        look(0, "08:00")
        assertEquals("somewhat later is better than not at all", at(2, "09:00"), alarm())
        assertFalse(BillAlerts.isExact(app))
    }

    @Test fun aNewBillOnlyIfYouWantToHear() {
        val sms = "Your SBI Credit Card ending 1046 statement is generated. Total Amount Due: Rs.12,345.00, Minimum Amount Due: Rs.617.00. Due date: ${today.plusDays(18).format(DateTimeFormatter.ofPattern("dd-MM-yy"))}."
        runBlocking { handleSms(app, "VM-SBICRD", sms) }
        assertTrue("without a word", shown().isEmpty())
        runBlocking { app.ledger.setAlertPlan(null, AlertPlan(onBill = true)); app.ledger.removeReminder(app.ledger.cards().due.single().reminder.id); handleSms(app, "VM-SBICRD", sms.replace("12,345", "12,346")) }
        assertTrue("you removed that one", shown().isEmpty())
        val other = sms.replace("SBI", "HDFC").replace("1046", "4321")
        runBlocking { handleSms(app, "VM-HDFCBK", other) }
        assertTrue(shown().single().title(), shown().single().title().startsWith("New bill: "))
        assertEquals("a card that is not in the app is only marked", listOf("Paid", "In 3 hours"), shown().single().actions.map { it.title })
    }

    @Test fun anUnknownAmountAsksForTheBill() {
        runBlocking { app.ledger.saveMethod(card().card.copy(billDay = today.minusDays(10).dayOfMonth, dueAfter = 13)) }
        look(0, "08:00"); look(0, "09:00")
        val alert = shown().single()
        assertEquals("SBI Credit Card", alert.title())
        assertTrue(alert.text(), alert.text().endsWith("amount not known"))
        assertEquals(listOf("Enter bill", "In 3 hours"), alert.actions.map { it.title })
    }

    // ---- Rent, loans and what you borrowed ----

    private fun rent(inDays: Long, name: String = "House rent", kind: CommitmentKind = CommitmentKind.FIXED) = runBlocking {
        app.ledger.saveCommitment(CommitmentForm(kind, name, "15000", today.plusDays(inDays), madeOn = today.minusDays(60)))
        app.ledger.cards().commitments.first { it.commitment.name == name }.commitment.id
    }
    private fun months() = runBlocking { app.ledger.cards().commitments.single() }
    private fun press(button: String) = shown().single { it.actions != null }.actions.first { it.title == button }.actionIntent.send()

    @Test fun rentIsAnnouncedToo() {
        val id = rent(3)
        look(0, "08:00"); assertEquals("also before the first of its month", at(0, "09:00"), alarm())
        look(0, "09:00")
        val alert = shown().single()
        assertEquals(listOf("₹15,000.00 · House rent", "Due ${shortDate(today.plusDays(3))}, in 3 days", "A payment is due"), listOf(alert.title(), alert.text(), alert.publicVersion.title()))
        assertEquals("expenses:commitments/$id", shadowOf(alert.contentIntent).savedIntent.data!!.run { "$scheme:$schemeSpecificPart" })
        press("Paid")
        until("no answer") { shown().any { it.title() == "Paid: House rent" && it.text() == "₹15,000.00, saved for ${shortDate(today.plusDays(3))}" } }
        until("still there") { shown().size == 1 }
        assertEquals(listOf(id), runBlocking { app.ledger.entries().rows }.map { it.commitmentId })
        until("not for the next month") { alarm() == at(ChronoUnit.DAYS.between(today, months().next!!.due!!.minusDays(3)), "09:00") }
    }

    /** The next month is open all the time, and must neither keep the alert nor be put off in place of this one. */
    @Test fun paidInTheAppWhileItsAlertIsThere() {
        val id = rent(0)
        look(0, "08:00"); look(0, "09:00"); assertEquals(1, shown().size)
        runBlocking { alerts().later(id) }
        assertTrue(shown().isEmpty()); assertEquals(at(0, "12:00"), alarm())
        runBlocking { app.ledger.payOldest(id) }
        look(0, "12:00"); assertTrue("nothing about the next month yet", shown().isEmpty())
        rent(0, "Maid"); look(0, "18:00"); look(0, "19:00"); assertEquals("₹15,000.00 · Maid", shown().single().title())
        runBlocking { app.ledger.payOldest(app.ledger.cards().commitments.first { it.commitment.name == "Maid" }.commitment.id) }
        look(0, "19:01"); assertTrue(shown().isEmpty())
    }

    @Test fun theOldestMonthFirst() {
        val id = rent(-40)
        look(0, "08:00"); look(0, "09:00")
        val (old, new) = months().dues.map { it.due!! }
        assertEquals("one alert for all of them", "Overdue since ${shortDate(old)}", shown().single().text())
        press("Paid"); until("not paid") { months().dues.first().state == DueState.PAID }
        until("the other one stays") { shown().none { it.text().startsWith("Overdue since ${shortDate(old)}") } }
        look(0, "10:00"); look(0, "19:00")
        assertTrue(shown().any { it.text() == "Overdue since ${shortDate(new)}" })
        // A press on the alert of a month that is paid by now pays nothing
        runBlocking { alerts().paid(id, old) }
        assertEquals(1, runBlocking { app.ledger.entries().rows }.size)
    }

    @Test fun onlyWhatYouOwe() {
        rent(3, "Meera", CommitmentKind.LENT)
        look(0, "08:00"); assertNull("nobody is reminded to ask for money", alarm())
        val rahul = rent(3, "Rahul", CommitmentKind.BORROWED)
        look(0, "08:00"); assertEquals(at(0, "09:00"), alarm())
        runBlocking { app.ledger.setAlertPlan(rahul, AlertPlan(days = setOf(1))) }
        look(0, "08:00"); assertEquals("its own days", at(2, "09:00"), alarm())
        // The bank writes of another bill on that day
        runBlocking { app.ledger.setAlertPlan(null, AlertPlan(onBill = true)); alerts().arrived(Reminder("bill", "Airtel", "airtel", 999_00, null, today.plusDays(3))) }
        assertTrue(shown().isEmpty())
    }

    @Test fun aPaymentToReviewIsNotMixedUpWithABill() {
        bill(3); look(0, "08:00"); look(0, "09:00")
        assertFalse("the alert has the number 0 too", ReviewNotifier(app).isShown(0))
    }
}
