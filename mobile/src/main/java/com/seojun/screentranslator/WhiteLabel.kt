package com.seojun.screentranslator

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.View
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** One opaque window, tightly anchored to the recognized source text. */
internal class WhiteLabel(
    context: Context, block: TranslationBlock, imageWidth: Int, imageHeight: Int,
    screenWidth: Int, screenHeight: Int, style: FullOverlayStyle, neighbors: List<Rect> = emptyList()
) : View(context) {
    val bounds: PixelRegion
    private val translation: StaticLayout

    init {
        val sx = screenWidth.toDouble() / imageWidth
        val sy = screenHeight.toDouble() / imageHeight
        val source = block.bounds
        // Both labels round the same gap midpoint to the same screen pixel.
        // Reserve space for neighbors even when they have not finished translating.
        val room = Rect(0, 0, screenWidth, screenHeight)
        for (other in neighbors) {
            if (other.isEmpty || other == source) continue
            if (other.top < source.bottom && other.bottom > source.top) {
                if (other.right <= source.left)
                    room.left = maxOf(room.left, ((other.right + source.left) * sx / 2).roundToInt())
                if (other.left >= source.right)
                    room.right = minOf(room.right, ((source.right + other.left) * sx / 2).roundToInt())
            }
            if (other.left < source.right && other.right > source.left) {
                if (other.bottom <= source.top)
                    room.top = maxOf(room.top, ((other.bottom + source.top) * sy / 2).roundToInt())
                if (other.top >= source.bottom)
                    room.bottom = minOf(room.bottom, ((source.bottom + other.top) * sy / 2).roundToInt())
            }
        }
        room.left = room.left.coerceIn(0, screenWidth - 1)
        room.top = room.top.coerceIn(0, screenHeight - 1)
        room.right = room.right.coerceIn(room.left + 1, screenWidth)
        room.bottom = room.bottom.coerceIn(room.top + 1, screenHeight)
        val left = floor(source.left * sx - style.padding).toInt().coerceIn(room.left, room.right - 1)
        val top = floor(source.top * sy - style.padding).toInt().coerceIn(room.top, room.bottom - 1)
        val right = ceil(source.right * sx + style.padding).toInt().coerceIn(left + 1, room.right)
        val bottom = ceil(source.bottom * sy + style.padding).toInt().coerceIn(top + 1, room.bottom)

        val text = block.translated
        contentDescription = text
        setBackgroundColor(Color.WHITE)
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
        style.applyTo(paint, Paint(), false, Color.WHITE)
        val metrics = resources.displayMetrics
        val inset = ceil(metrics.density).toInt()
        val preferred = paint.textSize
        val minimum = minOf(preferred, TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 9f, metrics))
        var w = right - left
        var h = bottom - top
        fun wrap(size: Float, lines: Int = Int.MAX_VALUE): StaticLayout {
            paint.textSize = size
            val builder = StaticLayout.Builder.obtain(text, 0, text.length, paint, maxOf(1, w - 2 * inset))
                .setAlignment(Layout.Alignment.ALIGN_CENTER).setIncludePad(false)
            if (lines < Int.MAX_VALUE) builder.setMaxLines(lines).setEllipsize(TextUtils.TruncateAt.END)
            return builder.build()
        }

        // Lay out once per label. Repaints never repeat line breaking or font fitting.
        var fitted = wrap(preferred)
        if (fitted.height + 2 * inset > h) {
            fitted = wrap(minimum)
            if (fitted.height + 2 * inset <= h) {
                var low = minimum
                var high = preferred
                repeat(3) {
                    val size = (low + high) / 2
                    val candidate = wrap(size)
                    if (candidate.height + 2 * inset <= h) {
                        low = size
                        fitted = candidate
                    } else high = size
                }
                paint.textSize = low
            } else {
                // A short source can translate into several words. Keep the original
                // box covered, with at most 24dp more width and two extra text lines.
                val line = ceil(paint.fontSpacing).toInt()
                val limit = minOf(room.height(), maxOf(h, line) + 2 * line + 2 * inset)
                if (fitted.height + 2 * inset > limit || w < line + 2 * inset) {
                    w = minOf(room.width(), w + ceil(24 * metrics.density).toInt())
                    fitted = wrap(minimum)
                }
                h = (fitted.height + 2 * inset).coerceIn(h, limit)
                if (fitted.height + 2 * inset > h) {
                    val count = fitted.getLineForVertical(maxOf(0, h - 2 * inset))
                    fitted = wrap(minimum, maxOf(1, count))
                }
            }
        }
        val x = (left - (w - (right - left)) / 2).coerceIn(room.left, room.right - w)
        val y = (top - (h - (bottom - top)) / 2).coerceIn(room.top, room.bottom - h)
        bounds = PixelRegion(x, y, x + w, y + h)
        translation = fitted
    }

    override fun onDraw(canvas: Canvas) {
        val save = canvas.save()
        canvas.clipRect(0, 0, width, height)
        canvas.translate((width - translation.width) / 2f, (height - translation.height) / 2f)
        translation.draw(canvas)
        canvas.restoreToCount(save)
    }
}
