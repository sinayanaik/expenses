package io.github.sinayanaik.expenses

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import io.github.sinayanaik.expenses.core.ImageText
import io.github.sinayanaik.expenses.core.Shape
import io.github.sinayanaik.expenses.core.Sign
import io.github.sinayanaik.expenses.core.TextLine
import io.github.sinayanaik.expenses.core.shapesIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Image -> the text in it. The real one only works on a phone, so the desktop tests put another one in [App.reader]. */
fun interface ImageReader {
    /** @throws Exception when the image cannot be opened or read */
    suspend fun read(image: Uri): ImageText
}

/** Google's reader, with its model inside the app: nothing is downloaded, and the image does not leave the phone. */
class PhoneReader(private val context: Context) : ImageReader {
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    override suspend fun read(image: Uri): ImageText {
        val bitmap = withContext(Dispatchers.IO) { context.contentResolver.bitmap(image) }
        val lines = read(bitmap).textBlocks.flatMap { it.lines }.flatMap(::pieces)
        return withContext(Dispatchers.Default) { ImageText(bitmap.width, lines.map { if (COULD_BE_AMOUNT.containsMatchIn(it.text)) it.copy(shapes = bitmap.shapesOf(it)) else it }) }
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
    val height = line.bottom - line.top
    val left = (line.left - height).coerceIn(0, width)
    val top = (line.top - height / 10).coerceIn(0, this.height)
    val wide = (line.right + height / 10).coerceIn(left, width) - left
    val high = (line.bottom + height / 10).coerceIn(top, this.height) - top
    if (wide == 0 || high == 0) return emptyList()
    return shapesIn(IntArray(wide * high).also { getPixels(it, 0, wide, left, top, wide, high) }, wide, left, top)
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
