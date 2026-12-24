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

/** Which of the [pixels], the colours of a part of an image row by row, are printed on it. Null when nothing is. */
private fun inkIn(pixels: IntArray): BooleanArray? {
    val light = IntArray(pixels.size) { i -> pixels[i].let { ((it shr 16 and 255) * 299 + (it shr 8 and 255) * 587 + (it and 255) * 114) / 1000 } }
    val background = light.sortedArray()[light.size / 2]
    val contrast = light.maxOf { abs(it - background) }
    return if (contrast < 32) null else BooleanArray(light.size) { abs(light[it] - background) > contrast * INK }
}

/** The shapes in a part of an image, from left to right. The part is [width] wide and starts at [left] and [top]. */
fun shapesIn(pixels: IntArray, width: Int, left: Int = 0, top: Int = 0): List<Shape> {
    if (width <= 0 || pixels.size < width) return emptyList()
    val height = pixels.size / width
    val ink = inkIn(pixels) ?: return emptyList()
    val shapes = mutableListOf<Shape>()
    var open: Shape? = null
    for (x in 0 until width) {
        val first = (0 until height).firstOrNull { ink[it * width + x] }
        val last = open
        if (first == null) { last?.let(shapes::add); open = null }
        else {
            val end = (height - 1 downTo first).first { ink[it * width + x] } + 1
            open = Shape(last?.left ?: (left + x), left + x + 1, minOf(last?.top ?: Int.MAX_VALUE, top + first), maxOf(last?.bottom ?: 0, top + end))
        }
    }
    open?.let(shapes::add)
    return shapes
}

/**
 * The shapes of an amount like Google Pay's, where nothing else is printed so high: a lower ₹, then the digits, commas and
 * points. Empty when that is not what is there. What stands above or below it does not matter.
 */
fun amountIn(pixels: IntArray, width: Int, left: Int = 0, top: Int = 0): List<Shape> {
    if (width <= 0 || pixels.size < width) return emptyList()
    val ink = inkIn(pixels) ?: return emptyList()
    val height = pixels.size / width
    var start = 0
    var highest = 0 until 0
    for (y in 0..height) if (y == height || (0 until width).none { ink[y * width + it] }) {
        if (y - start > highest.count()) highest = start until y
        start = y + 1
    }
    if (highest.isEmpty()) return emptyList()
    val shapes = shapesIn(pixels.copyOfRange(highest.first * width, (highest.last + 1) * width), width, left, top + highest.first)
    return shapes.takeIf { digitsAmong(it)?.size == shapes.count { s -> s.height > highest.count() * HIGH } - 1 && it.first().height < highest.count() * LOWER }.orEmpty()
}

/** The line of an amount with these [shapes], when the reader made [read] of its digits three times in a row. Null unless it read the same each time. */
fun amountLine(read: String, shapes: List<Shape>): TextLine? {
    val digits = digitsAmong(shapes) ?: return null
    val number = read.filter { it in '0'..'9' }.takeIf { it.length == digits.size * 3 }?.chunked(digits.size)?.distinct()?.singleOrNull() ?: return null
    val signs = number.mapIndexed { i, c -> Sign(c.toString(), digits[i].left, digits[i].right, 1f) }
    return TextLine(number, shapes.first().left, shapes.minOf { it.top }, shapes.last().right, shapes.maxOf { it.bottom }, signs, shapes)
}

private const val HIGH = 0.45                // of the highest. A ₹ is at least 0.6, a comma or point 0.3 at most
private const val LOWER = 0.8                // Google Pay's ₹ is 0.63 times as high as the digits, PhonePe's is as high as they are
private const val TOUCHING = 0.8             // times as wide as high: no digit is, so these are two

/** What belongs to the amount that ends where the [shapes] end: something further to the left does not. */
private fun ownOf(shapes: List<Shape>): List<Shape> {
    val far = shapes.maxOf { it.height } / 2
    return shapes.drop(shapes.zipWithNext().indexOfLast { (a, b) -> b.left - a.right > far } + 1)
}

/** The digits after the ₹, without commas and points. Null when some touch each other, so that they cannot be counted. */
private fun digitsAmong(shapes: List<Shape>): List<Shape>? {
    if (shapes.isEmpty()) return null
    val highest = shapes.maxOf { it.height }
    val own = ownOf(shapes)
    val high = own.filter { it.height > highest * HIGH }
    return if (high.size < 2 || own.first() != high.first() || high.any { it.width > highest * TOUCHING }) null else high.drop(1)
}

/**
 * The number that was read as [signs], put right with the [shapes] that end where it ends. Null when they do not fit each
 * other. The last comma or point is a point when one or two digits follow it, also when only one of them has seen it.
 */
internal fun numberFrom(signs: List<Sign>, shapes: List<Shape>): String? {
    val printed = digitsAmong(shapes) ?: return null
    val highest = shapes.maxOf { it.height }
    val own = ownOf(shapes)
    val sign = own.first()
    val digits = signs.filter { s -> s.text.length == 1 && s.text[0] in '0'..'9' }
    val first = digits.firstOrNull() ?: return null
    // Read as one with the first digit, it reaches further
    val isFirst = first.right < (printed[0].left + printed[0].right) / 2 && (first.left + first.right) / 2 < sign.right
    // Counting alone would take the 1 off "120" if the ₹ were not among the shapes
    val isSign = isFirst && (sign.height < highest * LOWER || first.sure < NOT_THAT_DIGIT)
    if (isFirst && !isSign) return null
    val number = (if (isSign) digits.drop(1) else digits).joinToString("") { it.text }
    if (number.length != printed.size) return null
    fun <T> List<T>.after(isPoint: (T) -> Boolean) = indexOfLast(isPoint).let { if (it < 0) 0 else size - 1 - it }.takeIf { it in 1..2 }
    val cents = own.after { it.height <= highest * HIGH } ?: signs.after { it.text == "." || it.text == "," } ?: return number
    return number.dropLast(cents) + "." + number.takeLast(cents)
}
