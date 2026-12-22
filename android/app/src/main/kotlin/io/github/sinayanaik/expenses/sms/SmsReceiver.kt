package io.github.sinayanaik.expenses.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import io.github.sinayanaik.expenses.core.SmsVerdict
import io.github.sinayanaik.expenses.core.checkSms
import io.github.sinayanaik.expenses.ledger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

/** Android runs this for every SMS that arrives, also when the app is closed. */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        // A long SMS arrives in parts: put them back together, one message per sender
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent).orEmpty().filterNotNull()
        inBackground {
            for ((sender, sms) in parts.groupBy { it.originatingAddress })
                handleSms(context, sender, sms.joinToString("") { it.messageBody.orEmpty() })
        }
    }
}

/** Keeps a payment for review and shows its banner. Of everything else only the outcome is kept, never the text. */
suspend fun handleSms(context: Context, sender: String?, body: String, now: Instant = Instant.now()): SmsVerdict {
    val verdict = checkSms(sender, body, now.atZone(ZoneId.systemDefault()).toLocalDate())
    LastSms.save(context, LastSms(now, when (verdict) {
        is SmsVerdict.Ignored -> "Ignored: ${verdict.reason}"
        // Stored first: if the banner is missed, or the phone restarts, it is still under "To review"
        is SmsVerdict.Transaction ->
            if (ReviewNotifier(context).show(context.ledger.addWaiting(body, now))) "Payment found, notification shown"
            else "Payment found, but notifications are off"
    }))
    return verdict
}

/** Keeps the app running until [work] is done, which Android allows for about ten seconds. */
internal fun BroadcastReceiver.inBackground(work: suspend () -> Unit) {
    val running = goAsync()
    CoroutineScope(Dispatchers.IO).launch { try { work() } finally { running.finish() } }
}
