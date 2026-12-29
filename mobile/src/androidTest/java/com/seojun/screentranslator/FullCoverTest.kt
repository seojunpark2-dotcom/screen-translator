package com.seojun.screentranslator

import android.graphics.*
import android.text.TextPaint
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class FullCoverTest {
    @Test fun liveBackgroundFlattensBlackAndWhitePixelsAndLeavesSurroundings() =
        withIsolatedSettings { ctx, prefs ->
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                prefs.edit().putBoolean("fullCover",true).putBoolean("fullWhite",false).putBoolean("fullSmart",false)
                    .putInt("fullBackground",Color.WHITE).putInt("fullPadding",6).apply()
                val source = Bitmap.createBitmap(640,360,Bitmap.Config.ARGB_8888)
                source.eraseColor(Color.WHITE)
                Canvas(source).drawRect(0f,0f,130f,360f,Paint().apply { color=Color.BLACK })
                val layer = Bitmap.createBitmap(640,360,Bitmap.Config.ARGB_8888)
                val composed = source.copy(Bitmap.Config.ARGB_8888,true)
                try {
                    val overlay=ResultOverlayView(ctx,fullScreen=true).apply {
                        imageWidth=640
                        imageHeight=360
                        layout(0,0,640,360)
                        blocks=listOf(TranslationBlock("Hello","안녕",Rect(80,80,560,240)))
                        samples=listOf(Color.WHITE)
                        setCoverSource(source,0.8f)
                    }
                    overlay.draw(Canvas(layer))
                    Canvas(composed).drawBitmap(layer,0f,0f,Paint().apply { alpha=204 })
                    val left=Color.red(composed.getPixel(100,125))
                    val right=Color.red(composed.getPixel(165,125))
                    assertTrue(left in 200..208)
                    assertTrue(abs(left-right)<=2)
                    assertEquals(Color.BLACK,composed.getPixel(8,110))
                    assertTrue(Color.red(composed.getPixel(78,125))>190)
                } finally {
                    layer.recycle()
                    composed.recycle()
                    source.recycle()
                }
            }
        }

    @Test fun coverCanBeTurnedOffAndManualColorsSurvive() = withIsolatedSettings { ctx,prefs ->
        assertTrue(FullOverlayStyle(ctx).cover)
        val bgWhite=Paint()
        val black=TextPaint()
        FullOverlayStyle(ctx).applyTo(black,bgWhite,false,Color.DKGRAY)
        assertEquals(Color.WHITE,bgWhite.color)
        assertEquals(Color.BLACK,black.color)
        prefs.edit().putBoolean("fullTransparent",true).apply()
        assertFalse(FullOverlayStyle(ctx).cover)
        prefs.edit().putBoolean("fullCover",true).putBoolean("fullWhite",false).putBoolean("fullSmart",false)
            .putInt("fullTextColor",Color.YELLOW).putInt("fullBackground",Color.BLUE)
            .putBoolean("fullSharp",false).apply()
        val ink=TextPaint()
        val bg=Paint()
        FullOverlayStyle(ctx).applyTo(ink,bg,false,Color.WHITE)
        assertEquals(Color.YELLOW,ink.color)
        assertEquals(Color.BLUE,bg.color)
        prefs.edit().putBoolean("fullCover",false).putBoolean("fullSmart",true).apply()
        val off=FullOverlayStyle(ctx)
        off.applyTo(ink,bg,false,Color.WHITE)
        assertNull(off.sourceMask(false,Color.WHITE))
        assertEquals(0,Color.alpha(bg.color))
    }
}
