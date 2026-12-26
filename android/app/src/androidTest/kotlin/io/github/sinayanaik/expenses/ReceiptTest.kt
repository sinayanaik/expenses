package io.github.sinayanaik.expenses

import android.app.job.JobScheduler
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.sinayanaik.expenses.core.Receipt
import io.github.sinayanaik.expenses.core.ReceiptVerdict
import io.github.sinayanaik.expenses.core.readReceipt
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate

/**
 * The real reader, on images laid out like PhonePe's and Google Pay's receipts, with made-up names and numbers. This
 * repository is public: never add a real one. The file names say the amount.
 */
@RunWith(AndroidJUnit4::class)
class ReceiptTest {
    private val images = InstrumentationRegistry.getInstrumentation().context.assets
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private val phonePe = Receipt(null, "debit", "Test Kirana Store", LocalDate.of(2026, 11, 14), "612345678901", "46", "Green tea", null)
    private val googlePay = phonePe.copy(account = "4321")

    @Test fun readsEveryPhonePeReceipt() = readsEvery("receipts") { phonePe }

    @Test fun readsEveryGooglePayReceipt() = readsEvery("googlepay") { name ->
        when (name.substringBefore('-')) {
            "from" -> googlePay.copy(direction = "credit", payee = "asha rao", note = null)
            "long" -> googlePay.copy(payee = "Shri Balaji Super Market And General Stores", note = null)
            else -> googlePay
        }
    }

    private fun readsEvery(folder: String, right: (name: String) -> Receipt) = runBlocking {
        val file = File(context.cacheDir, "receipt")
        val wrong = PhoneReader(context).use { reader ->         // each test has its own, so this also shows that one can follow another
            images.list(folder)!!.sorted().mapNotNull { name ->
                images.open("$folder/$name").use { from -> file.outputStream().use { from.copyTo(it) } }
                val text = reader.read(Uri.fromFile(file))
                val paise = Regex("""\d+(\.\d+)?""").find(name)!!.value.toBigDecimal().movePointRight(2).toLong()
                readReceipt(text).takeIf { it != ReceiptVerdict.Paid(right(name).copy(amountPaise = paise)) }?.let {
                    "$name gave $it\n  from ${text.lines.joinToString(" | ") { l -> l.text }}\n  with ${text.lines.filter { l -> l.shapes.isNotEmpty() }.joinToString("\n       ")}"
                }
            }
        }
        file.delete()
        assertEquals("", wrong.joinToString("\n"))
        assertEquals("no statistics for Google wait to be sent", emptyList<String>(), context.getSystemService(JobScheduler::class.java).allPendingJobs.map { it.service.className }.filter { it.startsWith("com.google") })
    }
}
