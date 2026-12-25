package io.github.sinayanaik.expenses.alerts

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.os.bundleOf
import io.github.sinayanaik.expenses.MainActivity
import io.github.sinayanaik.expenses.R
import io.github.sinayanaik.expenses.core.Due
import io.github.sinayanaik.expenses.core.alertKey
import io.github.sinayanaik.expenses.core.rupees
import io.github.sinayanaik.expenses.data.PaidFor
import io.github.sinayanaik.expenses.ui.billState
import io.github.sinayanaik.expenses.ui.shortDate

private const val CHANNEL = "bills"
private const val BILL = "bill:"                                 // and what the alert is about. Payments to review have a number and no tag
private const val PAID = "paid:"
private const val DUE = "due"
private const val SAMPLE = "sample"
private const val PAID_SHOWN_FOR = 8_000L

/** The alert for a card bill, rent or an instalment. One for each card or commitment: the next one takes its place. */
class BillNotifier(private val context: Context) {
    private val manager = NotificationManagerCompat.from(context)

    fun show(bill: Due, isNew: Boolean = false) = post(BILL + bill.alertKey, about(bill, isNew))

    /** What an alert looks and sounds like. Its buttons do nothing. */
    fun showSample() = post(SAMPLE, builder("${rupees(12_345_00)} · SBI Credit Card", null).setContentText("A sample. Due in 3 days · minimum ${rupees(618_00)}"))

    private fun about(bill: Due, isNew: Boolean): NotificationCompat.Builder {
        val pay = bill.toPay
        val least = bill.reminder.minPaise?.takeIf { bill.leftPaise != null && it > bill.paidPaise }
        val open = open(bill)
        val alert = builder((if (isNew) "New bill: " else "") + listOfNotNull(pay?.let(::rupees), bill.title).joinToString(" · "), open, isCard = bill.commitment == null)
            .addExtras(bundleOf(DUE to bill.due.toString()))
            .setContentText(listOfNotNull(billState(bill), if (pay == null) "amount not known" else least?.let { "minimum ${rupees(it)}" }).joinToString(" · "))
        if (bill.cardId == null || bill.leftPaise != null) alert.addAction(action("Paid", BillAlarm.paid(context, bill.alertKey, bill.due!!), locked = true))
        else alert.addAction(NotificationCompat.Action.Builder(0, "Enter bill", open).build())
        return alert.addAction(action("In 3 hours", BillAlarm.later(context, bill.alertKey), locked = false))
    }

    /** For a few seconds, that it worked. Tap it to see the card. [paid]: which month of rent or a loan it was. */
    fun showPaid(bill: Due, paid: PaidFor? = null) = post(PAID + bill.alertKey, builder("Paid: ${bill.title}", open(bill), isCard = paid == null)
        .setContentText(if (paid != null) "${rupees(paid.amountPaise)}, saved for ${shortDate(paid.due ?: bill.due!!)}" else bill.leftPaise?.takeIf { it > 0 }?.let { "${rupees(it)}, saved as a payment on the card" } ?: "Marked as paid")
        .setSilent(true).setTimeoutAfter(PAID_SHOWN_FOR))

    fun cancel(key: String) = manager.cancel(BILL + key, 0)

    /** Takes away the alerts of bills that are paid or gone. Of rent that is another month's than the next one that is [open]. */
    fun keepOnly(open: List<Due>) = manager.activeNotifications.filter { it.tag?.startsWith(BILL) == true }
        .filter { shown -> open.none { it.alertKey == shown.tag.removePrefix(BILL) && (it.commitment == null || it.due.toString() == shown.notification.extras.getString(DUE)) } }
        .forEach { manager.cancel(it.tag, 0) }

    @SuppressLint("MissingPermission")                          // areNotificationsEnabled() covers it
    private fun post(tag: String, notification: NotificationCompat.Builder) {
        createChannel(context)
        if (manager.areNotificationsEnabled()) manager.notify(tag, 0, notification.build())
    }

    private fun builder(title: String, onTap: PendingIntent?, isCard: Boolean = true) = plain(title).setContentIntent(onTap).setAutoCancel(true)
        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        .setPublicVersion(plain(if (isCard) "A card bill is to be paid" else "A payment is due").build())     // on the lock screen, in place of the name and the amount

    private fun plain(title: String) = NotificationCompat.Builder(context, CHANNEL)
        .setSmallIcon(R.drawable.ic_notification)
        .setColor(context.getColor(R.color.brand))
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setCategory(NotificationCompat.CATEGORY_REMINDER)
        .setContentTitle(title)

    // [locked]: Android 12+ asks for the fingerprint or PIN first when the phone is locked
    private fun action(label: String, intent: Intent, locked: Boolean) =
        NotificationCompat.Action.Builder(0, label, PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)).setAuthenticationRequired(locked).build()

    private fun open(bill: Due) = PendingIntent.getActivity(context, 0, bill.commitment?.let { MainActivity.commitment(context, it.id) } ?: MainActivity.card(context, bill.cardId), PendingIntent.FLAG_IMMUTABLE)

    companion object {
        private fun createChannel(context: Context) = context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Bills, rent and loans", NotificationManager.IMPORTANCE_HIGH).apply { description = "Before and when a card bill, rent or an instalment is due" })

        /** Off when you turned these alerts off in Android's settings, or all of the app's. */
        fun isOn(context: Context): Boolean {
            createChannel(context)
            return NotificationManagerCompat.from(context).areNotificationsEnabled() &&
                context.getSystemService(NotificationManager::class.java).getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
        }

        const val CHANNEL_ID = CHANNEL
    }
}
