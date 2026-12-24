package io.github.sinayanaik.expenses.core

import kotlin.math.abs

// The reader does not know the ₹, but a receipt always prints it. So the separate shapes in the image of an amount tell
// what the reader made of it: three shapes for "727" are ₹, 2 and 7, and four shapes for "120" are ₹, 1, 2 and 0.

/** Something printed with nothing above, below or through the columns beside it: a digit, a ₹, a comma. In pixels of the image. */
data class Shape(val left: Int, val right: Int, val top: Int, val bottom: Int) {
    internal val width get() = right - left
    internal val height get() = bottom - top
}

/** Of the way from the background to the strongest colour. Less is the blur around a shape. */
private const val INK = 0.4

/** The shapes in a part of an image, from left to right. [pixels] are its colours, row by row; it starts at [left] and [top]. */
fun shapesIn(pixels: IntArray, width: Int, left: Int = 0, top: Int = 0): List<Shape> {
    if (width <= 0 || pixels.size < width) return emptyList()
    val height = pixels.size / width
    val light = IntArray(width * height) { i -> pixels[i].let { ((it shr 16 and 255) * 299 + (it shr 8 and 255) * 587 + (it and 255) * 114) / 1000 } }
    val background = light.sortedArray()[light.size / 2]
    val contrast = light.maxOf { abs(it - background) }
    if (contrast < 32) return emptyList()
    val shapes = mutableListOf<Shape>()
    var open: Shape? = null
    for (x in 0 until width) {
        val ink = (0 until height).filter { y -> abs(light[y * width + x] - background) > contrast * INK }
        val last = open
        if (ink.isEmpty()) { last?.let(shapes::add); open = null }
        else open = Shape(last?.left ?: (left + x), left + x + 1, minOf(last?.top ?: Int.MAX_VALUE, top + ink.first()), maxOf(last?.bottom ?: 0, top + ink.last() + 1))
    }
    open?.let(shapes::add)
    return shapes
}

private const val HIGH = 0.45                // of the highest. A ₹ is at least 0.6, a comma or point 0.3 at most
private const val LOWER = 0.8                // Google Pay's ₹ is 0.63 times as high as the digits, PhonePe's is as high as they are
private const val TOUCHING = 0.8             // times as wide as high: no digit is, so these are two

/**
 * The number that was read as [signs], put right with the [shapes] that end where it ends. Null when they do not fit each
 * other. The last comma or point is a point when one or two digits follow it, also when only one of them has seen it.
 */
internal fun numberFrom(signs: List<Sign>, shapes: List<Shape>): String? {
    val highest = shapes.maxOfOrNull { it.height } ?: return null
    // What stands further to the left does not belong to it
    val own = shapes.zipWithNext().indexOfLast { (a, b) -> b.left - a.right > highest / 2 }.let { shapes.drop(it + 1) }
    val (high, _) = own.partition { it.height > highest * HIGH }
    if (high.size < 2 || own.first() != high.first() || high.any { it.width > highest * TOUCHING }) return null
    val digits = signs.filter { s -> s.text.length == 1 && s.text[0] in '0'..'9' }
    val first = digits.firstOrNull() ?: return null
    // Read as one with the first digit, it reaches further
    val isFirst = first.right < (high[1].left + high[1].right) / 2 && (first.left + first.right) / 2 < high[0].right
    // Counting alone would take the 1 off "120" if the ₹ were not among the shapes
    val isSign = isFirst && (high[0].height < highest * LOWER || first.sure < NOT_THAT_DIGIT)
    if (isFirst && !isSign) return null
    val number = (if (isSign) digits.drop(1) else digits).joinToString("") { it.text }
    if (number.length != high.size - 1) return null
    fun <T> List<T>.after(isPoint: (T) -> Boolean) = indexOfLast(isPoint).let { if (it < 0) 0 else size - 1 - it }.takeIf { it in 1..2 }
    val cents = own.after { it.height <= highest * HIGH } ?: signs.after { it.text == "." || it.text == "," } ?: return number
    return number.dropLast(cents) + "." + number.takeLast(cents)
}
