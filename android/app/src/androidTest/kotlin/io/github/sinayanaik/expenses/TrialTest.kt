package io.github.sinayanaik.expenses

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Rect
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.sinayanaik.expenses.core.readReceipt
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Not to keep: tries every digit. Always fails, to print what it read. */
@RunWith(AndroidJUnit4::class)
class TrialTest {
    private val images = InstrumentationRegistry.getInstrumentation().context.assets
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun open(name: String) = images.open(name).use { BitmapFactory.decodeStream(it) }.copy(Bitmap.Config.ARGB_8888, true)

    @Test fun trial() = runBlocking {
        val out = mutableListOf<String>()
        val sums = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "20", "45", "1.50", "500")
        val reader = PhoneReader(context)
        val file = File(context.cacheDir, "trial")
        val pages = listOf("dark" to "googlepay/from-dark-120.jpg", "light" to "googlepay/from-light-100000.jpg").map { (theme, base) -> Triple(theme, open(base).let { Bitmap.createBitmap(it, 0, 0, 1272, 1060) }.copy(Bitmap.Config.ARGB_8888, true), open("trial/$theme.png")) }
        val end = System.currentTimeMillis() + 130_000
        for ((i, sum) in sums.withIndex()) for ((theme, page, rows) in pages) {
            if (System.currentTimeMillis() > end) break
            val start = System.currentTimeMillis()
            Canvas(page).drawBitmap(rows, Rect(0, i * 160, 1272, i * 160 + 160), Rect(0, 624, 1272, 784), null)
            file.outputStream().use { page.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            out += "TRIAL $theme $sum ${readReceipt(reader.read(Uri.fromFile(file)))} ${System.currentTimeMillis() - start}ms"
        }
        file.delete()
        assertEquals("", out.joinToString("\n"))
    }
}
