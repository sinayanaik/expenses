package io.github.sinayanaik.expenses.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import io.github.sinayanaik.expenses.alerts.BillAlerts
import io.github.sinayanaik.expenses.background
import io.github.sinayanaik.expenses.core.SmsVerdict
import io.github.sinayanaik.expenses.core.checkSms
import io.github.sinayanaik.expenses.data.Review
import io.github.sinayanaik.expenses.ledger
import io.github.sinayanaik.expenses.survives
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Android runs this for every SMS that arrives, also when the app is closed. */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        // A long SMS arrives in parts: put them back together, one message per sender
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent).orEmpty().filterNotNull()
        inBackground {
            for ((sender, sms) in parts.groupBy { it.originatingAddress })
                if (!survives { handleSms(context, sender, sms.joinToString("") { it.messageBody.orEmpty() }) })
                    LastSms.save(context, LastSms(Instant.now(), "Something went wrong with it. If it was a payment, tap Scan old SMS"))
        }
    }
}

/** The Messages app shows a banner for the same SMS, on top of any that is already there. So ours comes after it. */
private val AFTER_MESSAGES = 4.seconds

/**
 * Keeps a payment for review and notifies: quietly at once, with a banner [bannerAfter] that.
 * A reminder goes under "Coming up" without a word, unless you want to hear of new card bills. Of everything else only the outcome is kept, never the text.
 */
suspend fun handleSms(context: Context, sender: String?, body: String, now: Instant = Instant.now(), bannerAfter: Duration = AFTER_MESSAGES): SmsVerdict {
    val verdict = checkSms(sender, body, now.atZone(ZoneId.systemDefault()).toLocalDate())
    LastSms.save(context, LastSms(now, when (verdict) {
        is SmsVerdict.Ignored -> "Ignored: ${verdict.reason}"
        is SmsVerdict.Later -> if (context.ledger.addReminder(verdict.reminder, now)) {
            BillAlerts(context).run { if (verdict.reminder.kind == "card") arrived(verdict.reminder); check() }          // here, as Android may end the app right after this
            "A reminder, now under Coming up"
        } else "A reminder you already have"
        // Stored first: if the banner is missed, or the phone restarts, it is still under "To review"
        is SmsVerdict.Transaction -> {
            val review = context.ledger.addArrived(body, now)
            if (review == null) "Told about a payment you already have"
            else if (notify(context, review, bannerAfter)) "Payment found, notification shown"
            else "Payment found, but notifications are off"
        }
    }))
    return verdict
}

private fun notify(context: Context, review: Review, bannerAfter: Duration): Boolean {
    val notifier = ReviewNotifier(context)
    if (bannerAfter == Duration.ZERO) return notifier.show(review)
    if (!notifier.show(review, banner = false)) return false
    // Not in the receiver: the phone hands out the next SMS, maybe a one-time code, only when every receiver is done
    context.background.launch {
        delay(bannerAfter)
        // Not if you already opened it, swiped it away or saved it
        survives { if (notifier.isShown(review.id)) context.ledger.review(review.id)?.let { notifier.show(it) } }
    }
    return true
}

/** Keeps the app running until [work] is done, which Android allows for about ten seconds. */
internal fun BroadcastReceiver.inBackground(work: suspend () -> Unit) {
    val running = goAsync()
    CoroutineScope(Dispatchers.IO).launch { try { survives(work) } finally { running.finish() } }
}
