package io.github.sinayanaik.expenses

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
 * The real reader, on images laid out like PhonePe's receipts, with made-up names and numbers. This repository is public:
 * never add a real one. The file names say the amount.
 */
@RunWith(AndroidJUnit4::class)
class ReceiptTest {
    private val images = InstrumentationRegistry.getInstrumentation().context.assets
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun readsEveryReceipt() = runBlocking {
        val reader = PhoneReader(context)
        val file = File(context.cacheDir, "receipt")
        val wrong = images.list("receipts")!!.sorted().mapNotNull { name ->
            images.open("receipts/$name").use { from -> file.outputStream().use { from.copyTo(it) } }
            val text = reader.read(Uri.fromFile(file))
            val paise = name.substringBeforeLast('.').substringAfter('-').toBigDecimal().movePointRight(2).toLong()
            val right = ReceiptVerdict.Paid(Receipt(paise, "debit", "Test Kirana Store", LocalDate.of(2026, 11, 14), "612345678901", "46", "Green tea", null))
            readReceipt(text).takeIf { it != right }?.let { "$name gave $it\n  from ${text.lines.joinToString(" | ") { l -> l.text }}" }
        }
        file.delete()
        assertEquals("", wrong.joinToString("\n"))
    }
}
