package io.github.sinayanaik.expenses

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import com.google.mlkit.common.MlKit
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import io.github.sinayanaik.expenses.core.ImageText
import io.github.sinayanaik.expenses.core.Shape
import io.github.sinayanaik.expenses.core.Sign
import io.github.sinayanaik.expenses.core.TextLine
import io.github.sinayanaik.expenses.core.amountIn
import io.github.sinayanaik.expenses.core.amountLine
import io.github.sinayanaik.expenses.core.missedAmount
import io.github.sinayanaik.expenses.core.shapesIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs

/** Image -> the text in it. The real one only works on a phone, so the desktop tests put another one in [App.reader]. Close it when all images are read: it takes a lot of memory. */
fun interface ImageReader : AutoCloseable {
    /** @throws Exception when the image cannot be opened or read */
    suspend fun read(image: Uri): ImageText
    override fun close() {}
}

/** Google's reader, with its model inside the app: nothing is downloaded, and the image does not leave the phone. */
class PhoneReader(private val context: Context) : ImageReader {
    private val loading = lazy { startOnce(context); TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val recognizer by loading

    override fun close() { if (loading.isInitialized()) recognizer.close() }

    private companion object {
        private var started = false
        /** By itself it would start together with the app, so with every SMS. The manifest prevents that. It does not allow a second time. */
        @Synchronized fun startOnce(context: Context) { if (!started) MlKit.initialize(context.applicationContext); started = true }
    }

    override suspend fun read(image: Uri): ImageText {
        val bitmap = withContext(Dispatchers.IO) { context.contentResolver.bitmap(image) }
        val lines = read(bitmap).upright().flatMap(::pieces)
        val text = withContext(Dispatchers.Default) { ImageText(bitmap.width, lines.map { if (COULD_BE_AMOUNT.containsMatchIn(it.text)) it.copy(shapes = bitmap.shapesOf(it)) else it }) }
        return lookCloser(bitmap, text)
    }

    /** The reader also reads text that is turned, and a 6 that stands alone can then be a 9. */
    private fun Text.upright() = textBlocks.flatMap { it.lines }.filter { abs(it.angle) < 45 }

    /** Shows the reader the digits of an amount it missed: without the ₹, small, and three times, so that it has to read them alike. */
    private suspend fun lookCloser(bitmap: Bitmap, text: ImageText): ImageText {
        val shapes = withContext(Dispatchers.Default) {
            val rows = missedAmount(text) ?: return@withContext emptyList()
            val top = rows.first.coerceIn(0, bitmap.height)
            amountIn(bitmap.colours(0, top, bitmap.width, rows.last + 1), bitmap.width, 0, top)
        }
        if (shapes.isEmpty()) return text
        for (high in HEIGHTS) {
            val digits = withContext(Dispatchers.Default) { bitmap.threeTimes(shapes.drop(1), high) }
            val read = read(digits).upright().flatMap { it.elements }.sortedBy { it.boundingBox?.left ?: 0 }.joinToString("") { it.text }
            val amount = amountLine(read, shapes) ?: continue
            return text.copy(lines = text.lines.filterNot { (it.top + it.bottom) / 2 in amount.top..amount.bottom } + amount)
        }
        return text
    }

    private suspend fun read(bitmap: Bitmap): Text = suspendCancellableCoroutine { next ->
        recognizer.process(InputImage.fromBitmap(bitmap, 0)).addOnSuccessListener { next.resume(it) }.addOnFailureListener { next.resumeWithException(it) }
    }

    /** The name and the amount stand on one line, far apart. Often that is read as one text. */
    private fun pieces(line: Text.Line): List<TextLine> {
        val pieces = mutableListOf<TextLine>()
        for (word in line.elements) {
            val box = word.boundingBox ?: continue
            val signs = word.symbols.mapNotNull { s -> s.boundingBox?.let { Sign(s.text, it.left, it.right, s.confidence) } }
            val last = pieces.lastOrNull()
            if (last != null && box.left - last.right < box.height())
                pieces[pieces.lastIndex] = TextLine("${last.text} ${word.text}", last.left, minOf(last.top, box.top), box.right, maxOf(last.bottom, box.bottom), last.signs + signs)
            else pieces += TextLine(word.text, box.left, box.top, box.right, box.bottom, signs)
        }
        return pieces
    }
}

private val COULD_BE_AMOUNT = Regex("""^\D{0,3}[0-9][0-9.,\s]{0,15}$""")

/** Looks further to the left than the line: when the reader leaves out the ₹, the line can start after it. */
private fun Bitmap.shapesOf(line: TextLine): List<Shape> {
    val high = line.bottom - line.top
    val left = (line.left - high).coerceIn(0, width)
    val top = (line.top - high / 10).coerceIn(0, height)
    val right = (line.right + high / 10).coerceIn(left, width)
    return shapesIn(colours(left, top, right, line.bottom + high / 10), right - left, left, top)
}

/** Row by row. */
private fun Bitmap.colours(left: Int, top: Int, right: Int, bottom: Int): IntArray {
    val wide = right - left
    val high = bottom.coerceIn(top, height) - top
    return IntArray(wide * high).also { if (it.isNotEmpty()) getPixels(it, 0, wide, left, top, wide, high) }
}

/** Of the digits that are shown again, in pixels. At the first, every digit was read right; the second is for what it still misses. */
private val HEIGHTS = listOf(56f, 42f)
private const val UPRIGHT = "Pay"

/** What is at these [shapes], three times beside each other, at most [small] pixels high. The word before each tells which way is up: 666 turned around is 999. */
private fun Bitmap.threeTimes(shapes: List<Shape>, small: Float): Bitmap {
    val from = Rect(shapes.first().left, shapes.minOf { it.top }, shapes.last().right, shapes.maxOf { it.bottom })
    val scale = minOf(1f, small / from.height())
    val high = from.height() * scale
    val wide = from.width() * scale
    val background = getPixel(maxOf(0, from.left - 1), from.top)
    val letters = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = high * 1.4f; color = if (Color.luminance(background) < 0.5f) Color.WHITE else Color.BLACK }
    val word = letters.measureText(UPRIGHT) + high / 2
    val step = word + wide + high / 2
    val copy = Bitmap.createBitmap((step * 3 + high * 2).toInt(), (high * 3).toInt(), Bitmap.Config.ARGB_8888)
    copy.eraseColor(background)
    // Halved first, or thin lines would get lost
    var cut = Bitmap.createBitmap(this, from.left, from.top, from.width(), from.height())
    while (cut.height > high * 2) cut = Bitmap.createScaledBitmap(cut, maxOf(1, cut.width / 2), cut.height / 2, true)
    val canvas = Canvas(copy)
    for (n in 0 until 3) {
        val x = high + n * step
        canvas.drawText(UPRIGHT, x, high * 2, letters)
        canvas.drawBitmap(cut, null, RectF(x + word, high, x + word + wide, high * 2), Paint(Paint.FILTER_BITMAP_FLAG))
    }
    return copy
}

private const val MAX_SIDE = 4000

/** Halved until it fits: another app chooses the image, and a huge one must not use up the memory. */
private fun ContentResolver.bitmap(image: Uri): Bitmap {
    fun decode(options: BitmapFactory.Options) = (openInputStream(image) ?: throw IOException("Nothing there")).use { BitmapFactory.decodeStream(it, null, options) }
    val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    decode(size)
    var smaller = 1
    while (maxOf(size.outWidth, size.outHeight) / smaller > MAX_SIDE) smaller *= 2
    return decode(BitmapFactory.Options().apply { inSampleSize = smaller }) ?: throw IOException("Not an image")
}
