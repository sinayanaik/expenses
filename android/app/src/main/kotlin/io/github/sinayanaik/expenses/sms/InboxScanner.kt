package io.github.sinayanaik.expenses.sms

import android.content.Context
import android.provider.Telephony
import io.github.sinayanaik.expenses.core.Reminder
import io.github.sinayanaik.expenses.core.SmsVerdict
import io.github.sinayanaik.expenses.core.checkSms
import io.github.sinayanaik.expenses.data.Added
import io.github.sinayanaik.expenses.data.FoundSms
import io.github.sinayanaik.expenses.data.Ledger
import io.github.sinayanaik.expenses.ledger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** A business SMS that names an amount but was not taken for a payment. Only shown, never stored. */
data class LeftOut(val sender: String, val body: String, val receivedAt: Instant, val reason: String)

/** [reminders]: how many bills and autopays are new under "Coming up". */
data class ScanResult(val read: Int, val added: Added, val leftOut: List<LeftOut>, val reminders: Int = 0)

/** Looks for payments in the SMS that are on the phone, received on or after [since]. */
suspend fun scanInbox(context: Context, since: LocalDate, again: Boolean = false, ledger: Ledger = context.ledger): ScanResult = withContext(Dispatchers.Default) {
    val zone = ZoneId.systemDefault()
    val payments = mutableListOf<FoundSms>()
    val reminders = mutableListOf<Pair<Reminder, Instant>>()
    val others = mutableListOf<LeftOut>()
    var read = 0
    val inbox = context.contentResolver.query(Telephony.Sms.Inbox.CONTENT_URI,
        arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
        "${Telephony.Sms.DATE} >= ?", arrayOf(since.atStartOfDay(zone).toInstant().toEpochMilli().toString()), "${Telephony.Sms.DATE} DESC")
    checkNotNull(inbox) { "Android did not hand out the SMS" }.use {
        while (it.moveToNext()) {
            ensureActive()                                       // stops when you leave the screen
            read++
            val sender = it.getString(0)
            val body = it.getString(1) ?: continue
            val at = Instant.ofEpochMilli(it.getLong(2))
            when (val verdict = checkSms(sender, body, at.atZone(zone).toLocalDate())) {
                is SmsVerdict.Transaction -> payments += FoundSms(body, at)
                is SmsVerdict.Later -> reminders += verdict.reminder to at
                is SmsVerdict.Ignored -> if (verdict.couldBePayment) others += LeftOut(sender, body, at, verdict.reason)
            }
        }
    }
    val seen = ledger.seenBefore()                       // left out once, but added by hand since
    ScanResult(read, ledger.addFound(payments, again), if (again) others else others.filterNot { seen(it.body) }, ledger.addOldReminders(reminders, again))
}
