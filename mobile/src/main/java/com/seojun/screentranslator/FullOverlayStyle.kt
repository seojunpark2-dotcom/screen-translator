package com.seojun.screentranslator

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.text.TextPaint
import android.util.TypedValue
import kotlin.math.pow

internal data class OverlayStyle(val background: Int, val text: Int, val size: Int, val bold: Boolean) {
    fun adapt(sampled: Int?, smart: Boolean, transparent: Boolean): OverlayStyle {
        val (bg, fg) = if (smart && sampled != null) FullOverlayStyle.smartColors(sampled)
            else background to text
        return copy(background = if (transparent) bg and 0xffffff else bg, text = fg)
    }
}

/** Take one preferences snapshot per overlay. No bitmap or screen samples are persisted. */
internal class FullOverlayStyle(context: Context) {
    private val metrics = context.resources.displayMetrics
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val smart = prefs.getBoolean("fullSmart", true)
    private val transparent = prefs.getBoolean("fullTransparent", true)
    private val full = read("full", 0xff222222.toInt(), Color.WHITE, 14)
    private val area = read("area", Color.WHITE, Color.BLACK, 13)

    // The translation may extend beyond the OCR box. Mask only the source glyphs
    // with the sampled color and leave the rest of the label transparent.
    fun sourceMask(autoArea: Boolean, sampled: Int?): Int? =
        if (!autoArea && transparent && smart && sampled != null) sampled or Color.BLACK else null

    private fun read(prefix: String, background: Int, text: Int, size: Int) = OverlayStyle(
        prefs.getInt(prefix + "Background", background), prefs.getInt(prefix + "TextColor", text),
        prefs.getInt(prefix + "TextSize", size).coerceIn(8, 28), prefs.getBoolean(prefix + "Bold", false)
    )

    fun applyTo(textPaint: TextPaint, fill: Paint, autoArea: Boolean, sampled: Int?) {
        val style = if (autoArea) area else full.adapt(sampled, smart, transparent)
        fill.color = style.background
        textPaint.color = style.text
        textPaint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, style.size.toFloat(), metrics)
        textPaint.isFakeBoldText = style.bold
        if (Color.alpha(style.background) < 128) {
            textPaint.setShadowLayer(1.3f * metrics.density, 0f, 0f, smartColors(style.text).second)
        } else textPaint.clearShadowLayer()
    }

    companion object {
        /** Pick the higher WCAG contrast ratio between white and black for the sampled background. */
        fun smartColors(sample: Int): Pair<Int, Int> {
            fun linear(shift: Int): Double {
                val v = ((sample ushr shift) and 255) / 255.0
                return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
            }
            val luminance = 0.2126 * linear(16) + 0.7152 * linear(8) + 0.0722 * linear(0)
            val fg = if (luminance > 0.17912878) Color.BLACK else Color.WHITE
            return (sample or 0xff000000.toInt()) to fg
        }
    }
}
