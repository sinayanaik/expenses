package io.github.sinayanaik.expenses

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import io.github.sinayanaik.expenses.data.Target
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Messages → Share → Expenses. One SMS opens its card right there; several go to "To review". Nothing is saved without you. */
class ShareActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return                    // already being handled
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
        lifecycleScope.launch { withContext(NonCancellable) { openText(text); finish() } }
    }
}

/** Reads pasted or shared text and opens what it holds. */
suspend fun ComponentActivity.openText(text: String) {
    val added = ledger.addText(text)
    val (payments, reminders) = added
    if (reminders.isNotEmpty()) Toast.makeText(this, if (reminders.size == 1) "Under Coming up: ${reminders.single().payee ?: "one bill"}" else "Under Coming up: ${reminders.size} reminders", Toast.LENGTH_SHORT).show()
    when (payments.size) {
        0 -> if (reminders.isEmpty()) Toast.makeText(this, "There is no text to read", Toast.LENGTH_SHORT).show()
            else if (this !is MainActivity) startActivity(Intent(this, MainActivity::class.java))
        1 -> startActivity(ReviewActivity.intent(this, Target.Waiting(payments.single().id)))
        else -> if (this !is MainActivity) startActivity(Intent(this, MainActivity::class.java))
    }
}
