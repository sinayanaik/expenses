package io.github.sinayanaik.expenses.alerts

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import io.github.sinayanaik.expenses.sms.inBackground
import java.time.LocalDate

/** Woken by the alarm for a card bill and by the buttons of its alert. Also after a restart, an update, or a change of the clock: those lose or move the alarm. */
class BillAlarm : BroadcastReceiver() {
    companion object {
        private const val RING = "io.github.sinayanaik.expenses.RING"
        private const val PAID = "io.github.sinayanaik.expenses.PAID"
        private const val LATER = "io.github.sinayanaik.expenses.LATER"
        /** What Android tells of: see the manifest. */
        private val SYSTEM = setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED")

        fun ring(context: Context): Intent = Intent(context, BillAlarm::class.java).setAction(RING)
        // What a button is about is in its address, so Android keeps them apart
        fun paid(context: Context, key: String, due: LocalDate): Intent = Intent(context, BillAlarm::class.java).setAction(PAID).setData(Uri.fromParts("expenses", "$due/$key", null))
        fun later(context: Context, key: String): Intent = Intent(context, BillAlarm::class.java).setAction(LATER).setData(Uri.fromParts("expenses", key, null))
    }

    override fun onReceive(context: Context, intent: Intent) {
        val about = intent.data?.schemeSpecificPart.orEmpty()
        inBackground {
            val alerts = BillAlerts(context)
            when (intent.action) {
                PAID -> alerts.paid(about.substringAfter('/'), LocalDate.parse(about.substringBefore('/')))
                LATER -> alerts.later(about)
                RING -> alerts.start()                           // looks at all bills, unless the start of the app has just done so
                in SYSTEM -> alerts.check()
            }
        }
    }
}
