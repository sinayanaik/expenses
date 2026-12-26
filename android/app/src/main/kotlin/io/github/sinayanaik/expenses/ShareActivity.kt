package io.github.sinayanaik.expenses

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import io.github.sinayanaik.expenses.core.ReceiptVerdict
import io.github.sinayanaik.expenses.core.readReceipt
import io.github.sinayanaik.expenses.data.Review
import io.github.sinayanaik.expenses.data.Target
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Messages → Share → Expenses, or a UPI app → Share receipt → Expenses. One SMS or receipt opens its card right there;
 * several go to "To review". Nothing is saved without you.
 */
class ShareActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return                    // already being handled
        val images = intent.images(contentResolver)
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
        // UPI apps can send an advertisement along with the image, so the image counts
        lifecycleScope.launch { withContext(NonCancellable) { if (images.isNotEmpty()) openReceipts(images) else openText(text); finish() } }
    }
}

private const val MAX_IMAGES = 30

/** Only what another app hands over. A path could point at this app's own files. Some apps do not say that it is an image. */
private fun Intent.images(files: ContentResolver): List<Uri> {
    fun isImage(type: String?) = type?.startsWith("image/") == true
    val all = if (action == Intent.ACTION_SEND_MULTIPLE) IntentCompat.getParcelableArrayListExtra(this, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        else listOfNotNull(IntentCompat.getParcelableExtra(this, Intent.EXTRA_STREAM, Uri::class.java))
    return all.filter { it.scheme == ContentResolver.SCHEME_CONTENT && (isImage(type) || isImage(runCatching { files.getType(it) }.getOrNull())) }
}

/** Reads shared receipts and opens what they hold. The images are not kept. */
private suspend fun ComponentActivity.openReceipts(shared: List<Uri>) {
    val images = shared.take(MAX_IMAGES)
    val found = newReader().use { reader ->
        images.map { image ->
            try { readReceipt(reader.read(image)) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { Log.w("Receipt", "Not read", e); ReceiptVerdict.No("This image could not be opened") }
        }
    }
    val added = found.filterIsInstance<ReceiptVerdict.Paid>().map { ledger.addReceipt(it.receipt) }.distinctBy { it.id }
    val not = found.filterIsInstance<ReceiptVerdict.No>()
    if (not.isNotEmpty()) say(if (images.size == 1) not.single().reason else "No payment in ${not.size} of ${images.size} images")
    if (images.size < shared.size) say("Only the first $MAX_IMAGES images were read. Share the others again")
    if (added.isNotEmpty()) open(added)
}

/** Reads pasted or shared text and opens what it holds. */
suspend fun ComponentActivity.openText(text: String) {
    val (payments, reminders) = ledger.addText(text)
    if (reminders.isNotEmpty()) say(if (reminders.size == 1) "Under Coming up: ${reminders.single().payee ?: "one bill"}" else "Under Coming up: ${reminders.size} reminders")
    if (payments.isEmpty() && reminders.isEmpty()) say("There is no text to read") else open(payments)
}

private fun ComponentActivity.say(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

private fun ComponentActivity.open(payments: List<Review>) {
    if (payments.size == 1) startActivity(ReviewActivity.intent(this, Target.Waiting(payments.single().id)))
    else if (this !is MainActivity) startActivity(Intent(this, MainActivity::class.java))
}
