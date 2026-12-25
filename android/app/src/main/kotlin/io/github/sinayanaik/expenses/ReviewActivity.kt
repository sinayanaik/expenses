package io.github.sinayanaik.expenses

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.sinayanaik.expenses.data.Target
import io.github.sinayanaik.expenses.sms.ReviewNotifier
import io.github.sinayanaik.expenses.ui.Confirm
import io.github.sinayanaik.expenses.ui.EntrySheet
import io.github.sinayanaik.expenses.ui.ExpensesTheme
import java.time.LocalDate

/** The card that opens over whatever is on screen: from the banner, "To review", a saved entry, or for a manual one. */
class ReviewActivity : ComponentActivity() {
    companion object {
        private const val CHOOSE = "category"

        /** What to edit is in the address: expenses:waiting/12, expenses:saved/<id>, expenses:new, expenses:missing/<card>/<paise>/<day>. #category opens the list. */
        fun intent(context: Context, target: Target, chooseCategory: Boolean = false): Intent =
            Intent(context, ReviewActivity::class.java).setData(Uri.parse("expenses:" + when (target) {
                is Target.Waiting -> "waiting/${target.id}"
                is Target.Saved -> "saved/${target.id}"
                Target.Manual -> "new"
                is Target.Missing -> "missing/${target.cardId}/${target.paise}/${target.day}"
            } + if (chooseCategory) "#$CHOOSE" else ""))

        private fun target(address: Uri?): Target? {
            val (kind, id) = address?.schemeSpecificPart.orEmpty().split('/', limit = 2) + listOf("", "")
            return when (kind) {
                "waiting" -> id.toLongOrNull()?.let(Target::Waiting)
                "saved" -> Target.Saved(id)
                "new" -> Target.Manual
                "missing" -> runCatching { id.split('/').let { (card, paise, day) -> Target.Missing(card, paise.toLong(), LocalDate.parse(day)) } }.getOrNull()
                else -> null
            }
        }
    }

    private val entry by viewModels<EntryViewModel> { viewModelFactory { initializer { EntryViewModel(ledger) } } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val target = target(intent.data) ?: return finish()
        entry.load(target, chooseCategory = intent.data?.fragment == CHOOSE)
        setContent {
            ExpensesTheme {
                var asking by rememberSaveable { mutableStateOf(false) }
                val close = { if (entry.losesChanges) asking = true else finish() }
                BackHandler { if (entry.page != Page.Card) entry.page = Page.Card else close() }
                EntrySheet(entry, onClose = close)
                if (asking) Confirm("Discard your changes?", "Discard", onYes = ::finish, onNo = { asking = false })
                LaunchedEffect(entry.done) {
                    val message = entry.done ?: return@LaunchedEffect
                    if (target is Target.Waiting) ReviewNotifier(this@ReviewActivity).cancel(target.id)
                    Toast.makeText(this@ReviewActivity, message, Toast.LENGTH_SHORT).show()
                    finish()
                }
            }
        }
    }
}
