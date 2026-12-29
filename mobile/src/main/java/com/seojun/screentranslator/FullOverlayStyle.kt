package com.seojun.screentranslator

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.text.TextPaint
import android.util.TypedValue
import kotlin.math.pow

internal data class OverlayStyle(val background: Int, val text: Int, val size: Int, val bold: Boolean) {
    fun sharpen(): OverlayStyle {
        val bg = FullOverlayStyle.luminance(background)
        val fg = FullOverlayStyle.luminance(text)
        val ratio = (maxOf(bg, fg) + 0.05) / (minOf(bg, fg) + 0.05)
        return if (ratio >= 4.5) this else copy(text = FullOverlayStyle.smartColors(background).second)
    }

    fun adapt(sampled: Int?, smart: Boolean, transparent: Boolean): OverlayStyle {
        val (bg, fg) = if (smart && sampled != null) FullOverlayStyle.smartColors(sampled)
            else background to text
        return copy(background = if (transparent) bg and 0xffffff else bg, text = fg)
    }
}

/** Take one preferences snapshot per overlay. No bitmap or screen samples are persisted. */
internal class FullOverlayStyle(context: Context, fullScreen: Boolean = true) {
    private val metrics = context.resources.displayMetrics
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val smart = prefs.getBoolean("fullSmart", true)
    private val legacy = !fullScreen
    val cover = fullScreen && prefs.getBoolean("fullCover", !prefs.getBoolean("fullTransparent", false))
    val white = cover && prefs.getBoolean("fullWhite", true)
    val sharp = fullScreen && prefs.getBoolean("fullSharp", true)
    val padding = if (cover) prefs.getInt("fullPadding", 2).coerceIn(0, 8) * metrics.density else 0f
    private val transparent = if (fullScreen) !cover else prefs.getBoolean("fullTransparent", true)
    private val full = read("full", 0xff222222.toInt(), Color.WHITE, 14)
    private val area = read("area", Color.WHITE, Color.BLACK, 13)

    // The translation may extend beyond the OCR box. Mask only the source glyphs
    // with the sampled color and leave the rest of the label transparent.
    fun sourceMask(autoArea: Boolean, sampled: Int?): Int? =
        if (legacy && !autoArea && transparent && smart && sampled != null) sampled or Color.BLACK else null

    private fun read(prefix: String, background: Int, text: Int, size: Int) = OverlayStyle(
        prefs.getInt(prefix + "Background", background), prefs.getInt(prefix + "TextColor", text),
        prefs.getInt(prefix + "TextSize", size).coerceIn(8, 28), prefs.getBoolean(prefix + "Bold", false)
    )

    fun applyTo(textPaint: TextPaint, fill: Paint, autoArea: Boolean, sampled: Int?) {
        val base = when {
            autoArea -> area
            white -> full.copy(background = Color.WHITE, text = Color.BLACK)
            else -> full.adapt(sampled, smart, transparent)
        }
        val style = if (sharp && !autoArea && cover) base.sharpen() else base
        if (sharp && !autoArea) {
            textPaint.typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            textPaint.isSubpixelText = true
        }
        fill.color = style.background
        textPaint.color = style.text
        textPaint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, style.size.toFloat(), metrics)
        textPaint.isFakeBoldText = style.bold
        if (Color.alpha(style.background) < 128) {
            textPaint.setShadowLayer(1.3f * metrics.density, 0f, 0f, smartColors(style.text).second)
        } else textPaint.clearShadowLayer()
    }

    companion object {
        fun luminance(sample: Int): Double {
            fun linear(shift: Int): Double {
                val v = ((sample ushr shift) and 255) / 255.0
                return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
            }
            return 0.2126 * linear(16) + 0.7152 * linear(8) + 0.0722 * linear(0)
        }

        fun smartColors(sample: Int): Pair<Int, Int> {
            val fg = if (luminance(sample) > 0.17912878) Color.BLACK else Color.WHITE
            return (sample or 0xff000000.toInt()) to fg
        }
    }
}

/**
 * The live window stays touch-through at Android's allowed opacity. Use the captured
 * pixels under each label to flatten the old letters into a uniform background.
 * A * paint + (1-A) * source = background, constrained to representable RGB values.
 */
internal fun coverMatrix(color: Int, opacity: Float): FloatArray {
    require(opacity in 0.5f..1f)
    val slope = -(1f - opacity) / opacity
    fun bias(shift: Int): Float {
        val value = (color ushr shift and 255).toFloat()
        return (value / opacity).coerceIn(-255f * slope, 255f)
    }
    return floatArrayOf(
        slope, 0f, 0f, 0f, bias(16),
        0f, slope, 0f, 0f, bias(8),
        0f, 0f, slope, 0f, bias(0),
        0f, 0f, 0f, 1f, 0f
    )
}
