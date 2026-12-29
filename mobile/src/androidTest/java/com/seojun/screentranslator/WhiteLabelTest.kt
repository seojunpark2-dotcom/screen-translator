package com.seojun.screentranslator

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ceil

class WhiteLabelTest {
    private val runner = InstrumentationRegistry.getInstrumentation()

    @Test fun opaqueLabelCoversOnlyThePaddedTextBox() = withIsolatedSettings { ctx, prefs ->
        prefs.edit().putBoolean("fullWhite", true).putBoolean("fullCover", true)
            .putBoolean("fullSmart", false).putInt("fullTextColor", Color.YELLOW)
            .putInt("fullBackground", Color.BLUE).putInt("fullPadding", 3).commit()
        runner.runOnMainSync {
            val style = FullOverlayStyle(ctx)
            val block = TranslationBlock("Original words", "안녕하세요", Rect(40, 45, 280, 135))
            val view = WhiteLabel(ctx, block, 320, 180, 640, 360, style)
            val p = ceil(style.padding).toInt()
            val box = view.bounds
            assertEquals(PixelRegion(80 - p, 90 - p, 560 + p, 270 + p), box)
            assertEquals(block.translated, view.contentDescription)
            view.layout(0, 0, box.width, box.height)
            val page = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888)
            try {
                val pixels = IntArray(640 * 360)
                for (color in listOf(Color.MAGENTA, Color.GREEN)) {
                    page.eraseColor(color)
                    val canvas = Canvas(page)
                    canvas.translate(box.left.toFloat(), box.top.toFloat())
                    view.draw(canvas)
                    page.getPixels(pixels, 0, 640, 0, 0, 640, 360)
                    var blackPixels = 0
                    for (y in 0 until 360) for (x in 0 until 640) {
                        val pixel = pixels[y * 640 + x]
                        when {
                            x !in box.left until box.right || y !in box.top until box.bottom ->
                                assertEquals(color, pixel)
                            x == box.left || x == box.right - 1 || y == box.top || y == box.bottom - 1 ->
                                assertEquals(Color.WHITE, pixel)
                            else -> {
                                // Only opaque grays from black glyphs on white may remain.
                                assertEquals(255, Color.alpha(pixel))
                                assertEquals(Color.red(pixel), Color.green(pixel))
                                assertEquals(Color.red(pixel), Color.blue(pixel))
                                if (pixel == Color.BLACK) blackPixels++
                            }
                        }
                    }
                    assertTrue(blackPixels > 0)
                }
            } finally { page.recycle() }
        }
    }

    @Test fun fractionalCoordinatesRoundOutwardAndClampToScreen() = withIsolatedSettings { ctx, prefs ->
        prefs.edit().putBoolean("fullWhite", true).putBoolean("fullCover", true)
            .putInt("fullPadding", 0).commit()
        runner.runOnMainSync {
            val style = FullOverlayStyle(ctx)
            fun label(rect: Rect) = WhiteLabel(ctx, TranslationBlock("Text", "문장", rect),
                200, 100, 1201, 1201, style)
            assertEquals(PixelRegion(6, 12, 601, 601), label(Rect(1, 1, 100, 50)).bounds)
            assertEquals(PixelRegion(0, 960, 1201, 1201), label(Rect(-1, 80, 204, 110)).bounds)
        }
    }

    @Test fun longerTranslationExpandsInwardAtScreenEdge() = withIsolatedSettings { ctx, prefs ->
        prefs.edit().putBoolean("fullWhite", true).putBoolean("fullCover", true)
            .putInt("fullPadding", 0).commit()
        runner.runOnMainSync {
            val source = Rect(540, 350, 640, 360)
            val view = WhiteLabel(ctx, TranslationBlock("Hi", "반갑습니다.\n안녕하세요!", source),
                640, 360, 640, 360, FullOverlayStyle(ctx))
            val box = view.bounds
            assertEquals(640, box.right)
            assertEquals(360, box.bottom)
            assertTrue(box.left in 0..source.left)
            assertTrue(box.top in 0 until source.top)
            assertTrue(box.width <= source.width() + ceil(24 * ctx.resources.displayMetrics.density))
        }
    }

    @Test fun denseRowsAndColumnsShareOnlyTheGapBetweenSourceBoxes() = withIsolatedSettings { ctx, prefs ->
        prefs.edit().putBoolean("fullWhite", true).putBoolean("fullCover", true)
            .putInt("fullPadding", 8).commit()
        runner.runOnMainSync {
            val style = FullOverlayStyle(ctx)
            val center = Rect(60, 40, 100, 60)
            val boxes = listOf(center, Rect(62, 62, 100, 90), Rect(102, 43, 135, 58),
                Rect(30, 40, 58, 55), Rect(55, 15, 99, 38), Rect(center))
            fun bounds(rect: Rect) = WhiteLabel(ctx,
                TranslationBlock("Short", "여러 줄에 걸친 긴 번역문입니다.\n다음 문장입니다.", rect),
                160, 100, 320, 300, style, boxes).bounds
            val block = bounds(center)
            assertEquals(PixelRegion(118, 117, 202, 183), block)
            assertEquals(block.bottom, bounds(boxes[1]).top)
            assertEquals(block.right, bounds(boxes[2]).left)
            assertEquals(block.left, bounds(boxes[3]).right)
            assertEquals(block.top, bounds(boxes[4]).bottom)
        }
    }

    @Test fun expansionCannotCoverTheNextLineEvenWithoutPadding() = withIsolatedSettings { ctx, prefs ->
        prefs.edit().putBoolean("fullWhite", true).putBoolean("fullCover", true)
            .putInt("fullPadding", 0).commit()
        runner.runOnMainSync {
            val first = Rect(52, 120, 102, 128)
            val second = Rect(50, 131, 110, 139)
            val style = FullOverlayStyle(ctx)
            fun bounds(source: Rect) = WhiteLabel(ctx,
                TranslationBlock("Hi", "첫 줄\n다음 줄\n마지막 줄", source),
                200, 200, 300, 300, style, listOf(first, second)).bounds
            val top = bounds(first)
            val bottom = bounds(second)
            assertTrue(top.top <= 180 && top.bottom >= 192)
            assertTrue(bottom.top <= 196 && bottom.bottom >= 209)
            assertTrue(top.bottom <= bottom.top)
            assertTrue(top.top < 180 && bottom.bottom > 209)
        }
    }
}
