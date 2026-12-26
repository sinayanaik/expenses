package io.github.sinayanaik.expenses.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import io.github.sinayanaik.expenses.alerts.BillAlerts
import io.github.sinayanaik.expenses.data.SaveResult
import io.github.sinayanaik.expenses.ledger

/** The save buttons on the banner. */
class ReviewActions : BroadcastReceiver() {
    companion object {
        /** Saves with the category the button showed, even if another one would be suggested by now. */
        fun save(context: Context, id: Long, categoryId: String): Intent =
            Intent(context, ReviewActions::class.java).setData(Uri.parse("expenses:save/$id/$categoryId"))
    }

    override fun onReceive(context: Context, intent: Intent) {
        val (_, id, categoryId) = intent.data?.schemeSpecificPart?.split('/')?.takeIf { it.size == 3 } ?: return
        val waiting = id.toLongOrNull() ?: return
        inBackground {
            val notifier = ReviewNotifier(context)
            when (val result = context.ledger.saveAsShown(waiting, categoryId)) {
                is SaveResult.Saved -> {
                    notifier.showSaved(waiting, result.row, context.ledger.known(), context.ledger.budgetOf(result.row))
                    BillAlerts(context).check()                  // it may have paid a bill, and Android may end the app right after this
                }
                is SaveResult.NeedsCheck -> context.ledger.review(waiting)?.let { notifier.show(it) }          // now with the duplicate warning
                SaveResult.AlreadyDone -> notifier.cancel(waiting)
            }
        }
    }
}
