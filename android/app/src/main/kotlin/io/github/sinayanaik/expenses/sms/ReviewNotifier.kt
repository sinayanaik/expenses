package io.github.sinayanaik.expenses.sms

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.github.sinayanaik.expenses.R
import io.github.sinayanaik.expenses.ReviewActivity
import io.github.sinayanaik.expenses.core.ParsedSms
import io.github.sinayanaik.expenses.core.matchPaymentMethod
import io.github.sinayanaik.expenses.core.rupees
import io.github.sinayanaik.expenses.core.starterCategories
import io.github.sinayanaik.expenses.core.suggestCategory
import java.time.Instant

private const val CHANNEL = "review"

/** The banner that asks you to check a payment. */
class ReviewNotifier(private val context: Context) {
    private val manager = NotificationManagerCompat.from(context)

    /** False when notifications are turned off for the app. */
    @SuppressLint("MissingPermission")                          // areNotificationsEnabled() covers it
    fun show(sms: ParsedSms, receivedAt: Instant): Boolean {
        createChannel()
        if (!manager.areNotificationsEnabled()) return false

        val id = "${receivedAt.toEpochMilli()}|${sms.raw}".hashCode()
        val open = PendingIntent.getActivity(context, id,
            ReviewActivity.intent(context, sms.raw, receivedAt).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        // Shown on the lock screen in place of the amount and merchant
        val hidden = builder().setContentTitle("Payment to review").build()
        manager.notify(id, builder()
            .setContentTitle(title(sms))
            .setContentText(details(sms))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setWhen(receivedAt.toEpochMilli())
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(hidden)
            .build())
        return true
    }

    private fun builder() = NotificationCompat.Builder(context, CHANNEL)
        .setSmallIcon(R.drawable.ic_notification)
        .setColor(context.getColor(R.color.brand))
        .setPriority(NotificationCompat.PRIORITY_HIGH)

    private fun createChannel() = context.getSystemService(NotificationManager::class.java).createNotificationChannel(
        NotificationChannel(CHANNEL, "Payments to review", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Drops down when a bank message arrives"
        })
}

/** "₹1,002.00 at ZEPTO", "₹5,000.00 from RAHUL KUMAR" */
fun title(sms: ParsedSms): String {
    val credit = sms.direction == "credit"
    val amount = rupees(sms.amountPaise ?: 0)
    return when {
        sms.merchant == null -> if (credit) "$amount received" else "$amount spent"
        credit -> "$amount from ${sms.merchant}"
        else -> "$amount at ${sms.merchant}"
    }
}

/** "SBI Credit Card ••1046 · Groceries?" */
private fun details(sms: ParsedSms): String {
    val method = matchPaymentMethod(sms, emptyList()).method?.name
    val category = suggestCategory(sms, emptyList(), starterCategories()).category?.name
    return listOfNotNull(method, category?.let { "$it?" } ?: "Choose a category").joinToString(" · ")
}
