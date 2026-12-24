package io.github.sinayanaik.expenses

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import io.github.sinayanaik.expenses.core.shapesIn
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Not to keep: measures how the reader best sees a short amount. */
@RunWith(AndroidJUnit4::class)
class TrialTest {
    private val images = InstrumentationRegistry.getInstrumentation().context.assets
    private fun open(name: String) = images.open(name).use { BitmapFactory.decodeStream(it) }.copy(Bitmap.Config.ARGB_8888, true)
    private val reader = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    private fun smaller(b: Bitmap, by: Float): Bitmap {
        var now = b; var left = by
        while (left <= 0.5f) { now = Bitmap.createScaledBitmap(now, now.width / 2, now.height / 2, true); left *= 2 }
        return if (left == 1f) now else Bitmap.createScaledBitmap(now, (now.width * left).toInt(), (now.height * left).toInt(), true)
    }
    private fun read(b: Bitmap, by: Float, from: Int, to: Int): String = Tasks.await(reader.process(InputImage.fromBitmap(smaller(b, by), 0))).textBlocks.flatMap { it.lines }
        .filter { l -> l.boundingBox!!.centerY() / by in from.toFloat()..to.toFloat() }.joinToString("+") { l -> l.text + l.elements.flatMap { it.symbols }.joinToString("/", "(", ")") { "%.1f".format(it.confidence).drop(1) } }

    @Test fun trial() {
        val out = mutableListOf<String>()
        val sums = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "20", "45", "1.50", "500")
        val end = System.currentTimeMillis() + 60_000
        for (wanted in listOf(listOf("7", "1", "5"), listOf("9", "20", "2", "3"), listOf("4", "6", "8", "1.50", "10", "45"))) for ((theme, base) in listOf("dark" to "googlepay/from-dark-120.jpg", "light" to "googlepay/from-light-100000.jpg")) {
            val rows = open("trial/$theme.png")
            for (sum in wanted) {
                if (System.currentTimeMillis() > end) break
                val i = sums.indexOf(sum)
                val page = open(base)
                Canvas(page).drawBitmap(rows, Rect(0, i * 160, 1272, i * 160 + 160), Rect(0, 624, 1272, 784), null)
                val zone = Bitmap.createBitmap(page, 0, 590, 1272, 215)
                val shapes = shapesIn(IntArray(1272 * 160).also { page.getPixels(it, 0, 1272, 0, 624, 1272, 160) }, 1272, 0, 624)
                val back = page.getPixel(5, 700)
                fun part(from: Int, times: Int): Bitmap {
                    val left = shapes[from].left; val top = shapes.minOf { it.top }; val wide = shapes.last().right - left; val high = shapes.maxOf { it.bottom } - top
                    val b = Bitmap.createBitmap((wide + high / 2) * times + high * 2, high * 3, Bitmap.Config.ARGB_8888); b.eraseColor(back)
                    val c = Canvas(b)
                    repeat(times) { n -> val x = high + n * (wide + high / 2); c.drawBitmap(page, Rect(left, top, left + wide, top + high), Rect(x, high, x + wide, high * 2), null) }
                    return b
                }
                fun timed(name: String, read: () -> String): String { val start = System.currentTimeMillis(); val t = read(); return "$name=$t ${System.currentTimeMillis() - start}ms" }
                val got = listOf(timed("P0.35") { read(page, 0.35f, 600, 800) }) + listOf(1f, 0.5f, 0.35f).map { timed("Z$it") { read(zone, it, 0, 215) } } +
                    listOf(1f, 0.35f).flatMap { by -> listOf("S1", "S3", "D1", "D3").map { timed("$it-$by") { read(part(if (it[0] == 'S') 0 else 1, it.drop(1).toInt()), by, 0, 999) } } }
                out += "TRIAL $theme $sum [${shapes.size}] " + got.joinToString(" ; ")
            }
        }
        assertEquals("", out.joinToString("\n"))
    }
}
