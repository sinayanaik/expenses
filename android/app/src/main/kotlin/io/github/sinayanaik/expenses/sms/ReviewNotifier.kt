package io.github.sinayanaik.expenses.sms

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.github.sinayanaik.expenses.R
import io.github.sinayanaik.expenses.ReviewActivity
import io.github.sinayanaik.expenses.core.BudgetUse
import io.github.sinayanaik.expenses.core.Known
import io.github.sinayanaik.expenses.core.headline
import io.github.sinayanaik.expenses.core.quickCategories
import io.github.sinayanaik.expenses.data.Review
import io.github.sinayanaik.expenses.data.Target
import io.github.sinayanaik.expenses.data.TransactionRow
import io.github.sinayanaik.expenses.ui.asked
import io.github.sinayanaik.expenses.ui.budgetNote
import io.github.sinayanaik.expenses.ui.details
import io.github.sinayanaik.expenses.ui.shortDate

private const val CHANNEL = "review"
private const val SAVED_SHOWN_FOR = 8_000L

/** The banner that asks you to check a payment. One per waiting SMS, with that SMS's id. */
class ReviewNotifier(private val context: Context) {
    private val manager = NotificationManagerCompat.from(context)

    /** Without [banner] it only appears in the list of notifications. False when notifications are turned off for the app. */
    fun show(review: Review, banner: Boolean = true): Boolean {
        val open = open(Target.Waiting(review.id))
        val notification = builder(review.title, open).setWhen(review.receivedAt.toEpochMilli()).setSilent(!banner)
        val category = review.known.category(review.draft.categoryId)
        when {
            // No one-tap save: it may be the same payment twice
            review.duplicate != null -> notification
                .setContentText("Possible duplicate of ${review.duplicate.title}, ${shortDate(review.duplicate.date)}")
                .addAction(action("Check", open))
            review.lookalike != null -> notification
                .setContentText("Same as ${review.lookalike.asked}?")
                .addAction(action("Check", open))
            category != null -> notification
                .setContentText(details(review))
                .addAction(action("Save", save(review.id, category.id)))
                .addAction(action("Change", open))
            else -> {
                notification.setContentText(details(review))
                for (c in quickCategories(review.known, review.draft.sms.direction)) notification.addAction(action(c.name, save(review.id, c.id)))
                notification.addAction(action("Choose…", open(Target.Waiting(review.id), chooseCategory = true)))
            }
        }
        return post(review.id, notification.build())
    }

    /** Takes the banner's place for a few seconds. Tap it to change what was saved. */
    fun showSaved(id: Long, row: TransactionRow, known: Known, budget: BudgetUse? = null) {
        post(id, builder("Saved ${headline(row.amountPaise, row.direction, row.merchant)}", open(Target.Saved(row.id)))
            .setContentText(details(row, known) + budgetNote(budget))
            .setSilent(true)
            .setTimeoutAfter(SAVED_SHOWN_FOR)
            .build())
    }

    fun isShown(id: Long) = manager.activeNotifications.any { it.tag == null && it.id == id.toInt() }     // card bills have a tag
    fun cancel(id: Long) = manager.cancel(id.toInt())

    @SuppressLint("MissingPermission")                          // areNotificationsEnabled() covers it
    private fun post(id: Long, notification: Notification): Boolean {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Payments to review", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Drops down when a bank message arrives"
            })
        if (!manager.areNotificationsEnabled()) return false
        manager.notify(id.toInt(), notification)
        return true
    }

    private fun builder(title: String, onTap: PendingIntent) = plain(title)
        .setContentIntent(onTap)
        .setAutoCancel(true)
        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        .setPublicVersion(plain("Payment to review").build())   // on the lock screen, in place of the amount and merchant

    private fun plain(title: String) = NotificationCompat.Builder(context, CHANNEL)
        .setSmallIcon(R.drawable.ic_notification)
        .setColor(context.getColor(R.color.brand))
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setContentTitle(title)

    // Android 12+ asks for the fingerprint or PIN first when the phone is locked
    private fun action(label: String, intent: PendingIntent) =
        NotificationCompat.Action.Builder(0, label, intent).setAuthenticationRequired(true).build()

    // Each intent carries what it is about in its address, so Android keeps them apart
    private fun open(target: Target, chooseCategory: Boolean = false) = PendingIntent.getActivity(context, 0,
        ReviewActivity.intent(context, target, chooseCategory).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)

    private fun save(id: Long, categoryId: String) =
        PendingIntent.getBroadcast(context, 0, ReviewActions.save(context, id, categoryId), PendingIntent.FLAG_IMMUTABLE)
}
