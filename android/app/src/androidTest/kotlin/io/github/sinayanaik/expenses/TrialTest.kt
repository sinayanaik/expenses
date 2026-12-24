package io.github.sinayanaik.expenses

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Rect
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import io.github.sinayanaik.expenses.core.amountIn
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Not to keep: shows the reader every digit the way a closer look does. Always fails, to print what it read. */
@RunWith(AndroidJUnit4::class)
class TrialTest {
    private val images = InstrumentationRegistry.getInstrumentation().context.assets
    private val reader = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private fun read(b: Bitmap) = Tasks.await(reader.process(InputImage.fromBitmap(b, 0))).textBlocks.flatMap { it.lines }
        .joinToString("+") { l -> "${l.text}@${l.angle.toInt()}(${l.elements.flatMap { it.symbols }.filter { it.text[0].isDigit() }.joinToString("/") { "%.1f".format(it.confidence).drop(1) }})" }

    @Test fun trial() {
        val out = mutableListOf<String>()
        val end = System.currentTimeMillis() + 120_000
        val sums = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "20", "45", "1.50", "500")
        val sheets = listOf("dark", "light").map { theme -> theme to images.open("trial/$theme.png").use { BitmapFactory.decodeStream(it) }.copy(Bitmap.Config.ARGB_8888, true) }
        for (sum in listOf("6", "9", "1", "8", "7", "2", "3", "4", "5", "10", "1.50", "45")) for ((theme, sheet) in sheets) {
            if (System.currentTimeMillis() > end) break
            val top = sums.indexOf(sum) * 160
            val shapes = amountIn(IntArray(1272 * 160).also { sheet.getPixels(it, 0, 1272, 0, top, 1272, 160) }, 1272, 0, top)
            fun plain(): Bitmap {                                         // as before: without a word
                val s = shapes.drop(1); val w = s.last().right - s[0].left; val h = shapes.maxOf { it.bottom } - shapes.minOf { it.top }; val y = shapes.minOf { it.top }
                val b = Bitmap.createBitmap((w + h / 2) * 3 + h * 2, h * 3, Bitmap.Config.ARGB_8888).also { it.eraseColor(sheet.getPixel(5, top + 5)) }
                repeat(3) { n -> Canvas(b).drawBitmap(sheet, Rect(s[0].left, y, s[0].left + w, y + h), (h + n * (w + h / 2)).let { x -> Rect(x, h, x + w, h * 2) }, null) }
                return Bitmap.createScaledBitmap(b, b.width * 42 / h, 126, true)
            }
            out += "TRIAL $theme $sum : 42=${read(sheet.threeTimes(shapes.drop(1)))} ; 34=${read(sheet.threeTimes(shapes.drop(1), 34f))} ; 56=${read(sheet.threeTimes(shapes.drop(1), 56f))}" + if (sum in "69") " ; plain=${read(plain())}" else ""
        }
        assertEquals("", out.joinToString("\n"))
    }
}
