package com.openleaf.reader.ui.screens

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor

/**
 * Trims uniform light or dark scanner borders from comic or PDF page bitmaps cleanly.
 */
internal fun trimScannerBorders(src: Bitmap): Bitmap {
    val w = src.width
    val h = src.height
    if (w < 64 || h < 64) return src

    val step = 4
    val corners = listOf(
        src.getPixel(4, 4),
        src.getPixel(w - 5, 4),
        src.getPixel(4, h - 5),
        src.getPixel(w - 5, h - 5),
    )
    val avgLuma = corners.map { luma(it) }.average()
    val trimWhite = avgLuma > 220.0
    val trimBlack = avgLuma < 28.0
    if (!trimWhite && !trimBlack) return src

    fun isBorderPixel(pixel: Int): Boolean {
        val l = luma(pixel)
        return if (trimWhite) l > 236 else l < 22
    }

    fun isRowBlank(y: Int): Boolean {
        var x = 4
        while (x < w - 4) {
            if (!isBorderPixel(src.getPixel(x, y))) return false
            x += step
        }
        return true
    }

    fun isColBlank(x: Int, topY: Int, bottomY: Int): Boolean {
        var y = topY
        while (y < bottomY) {
            if (!isBorderPixel(src.getPixel(x, y))) return false
            y += step
        }
        return true
    }

    val maxTrimX = (w * 0.18f).toInt()
    val maxTrimY = (h * 0.18f).toInt()

    var top = 0
    while (top < maxTrimY && isRowBlank(top)) top += 2
    var bottom = h - 1
    while (bottom > h - 1 - maxTrimY && bottom > top + 40 && isRowBlank(bottom)) bottom -= 2

    var left = 0
    while (left < maxTrimX && isColBlank(left, top, bottom)) left += 2
    var right = w - 1
    while (right > w - 1 - maxTrimX && right > left + 40 && isColBlank(right, top, bottom)) right -= 2

    // Leave a tiny 4px breath margin and skip cropping if negligible (<12px total)
    top = (top - 4).coerceAtLeast(0)
    left = (left - 4).coerceAtLeast(0)
    bottom = (bottom + 4).coerceAtMost(h - 1)
    right = (right + 4).coerceAtMost(w - 1)

    val newW = right - left + 1
    val newH = bottom - top + 1
    if (newW >= w - 12 && newH >= h - 12) return src
    if (newW < (w * 0.55f).toInt() || newH < (h * 0.55f).toInt()) return src

    return Bitmap.createBitmap(src, left, top, newW, newH)
}

private fun luma(pixel: Int): Int {
    val r = AndroidColor.red(pixel)
    val g = AndroidColor.green(pixel)
    val b = AndroidColor.blue(pixel)
    return (r * 299 + g * 587 + b * 114) / 1000
}
