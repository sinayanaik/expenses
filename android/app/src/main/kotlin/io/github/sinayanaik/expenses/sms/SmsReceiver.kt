package io.github.sinayanaik.expenses.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import io.github.sinayanaik.expenses.core.SmsVerdict
import io.github.sinayanaik.expenses.core.checkSms
import java.time.Instant
import java.time.ZoneId

/** Android runs this for every SMS that arrives, also when the app is closed. */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        // A long SMS arrives in parts: put them back together, one message per sender
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent).orEmpty().filterNotNull()
        for ((sender, sms) in parts.groupBy { it.originatingAddress })
            handleSms(context, sender, sms.joinToString("") { it.messageBody.orEmpty() })
    }
}

/** Notifies about a payment and ignores everything else. Only the outcome is kept, never the text of an ignored SMS. */
fun handleSms(context: Context, sender: String?, body: String, now: Instant = Instant.now()): SmsVerdict {
    val verdict = checkSms(sender, body, now.atZone(ZoneId.systemDefault()).toLocalDate())
    val shown = verdict is SmsVerdict.Transaction && ReviewNotifier(context).show(verdict.sms, now)
    LastSms.save(context, LastSms(now, when (verdict) {
        is SmsVerdict.Ignored -> "Ignored: ${verdict.reason}"
        is SmsVerdict.Transaction -> if (shown) "Payment found, notification shown" else "Payment found, but notifications are off"
    }))
    return verdict
}
