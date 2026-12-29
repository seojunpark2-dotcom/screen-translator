package com.seojun.screentranslator

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.text.TextPaint
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class CommonStyleTest {
    @Test fun normalDragStartsWithTheOriginalAndSimpleDragCanRevealIt() = withIsolatedSettings { ctx,prefs ->
        val row = TranslationBlock("Hello", "안녕", Rect(10,20,140,80))
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            for (mode in 0..1) {
                prefs.edit().putInt("displayMode", mode).apply()
                val panel = FloatingTools(ctx, listOf(row), 360,640,360,640,
                    FloatingTools.Mode.PHRASE, {}, {}, {}, {}, { _, _ -> })
                fun labels(view: android.view.View): List<android.widget.TextView> = when (view) {
                    is android.widget.TextView -> listOf(view)
                    is android.view.ViewGroup -> (0 until view.childCount).flatMap { labels(view.getChildAt(it)) }
                    else -> emptyList()
                }
                fun find(label:String) = labels(panel).single { it.text.toString() == label }
                assertEquals(android.view.View.VISIBLE,find("안녕").visibility)
                val source = find("Hello")
                assertEquals(mode == 1, source.visibility == android.view.View.VISIBLE)
                find("원문").performClick()
                assertEquals(mode == 0, source.visibility == android.view.View.VISIBLE)
            }
        }
    }

    @Test fun oldFullPreferencesFeedEveryModeAndCanBeRelinked() = withIsolatedSettings { ctx,prefs ->
        prefs.edit().putBoolean("fullWhite",false).putBoolean("fullSmart",false)
            .putBoolean("fullSharp",false).putInt("fullBackground", Color.BLUE)
            .putInt("fullTextColor", Color.YELLOW).putInt("fullTextSize",19)
            .putInt("fullOpacity",60).putBoolean("fullBold",true)
            .putInt("simpleSize",33).putInt("areaTextSize",22).apply()
        fun paint(scope:StyleScope): Pair<TextPaint,Paint> {
            val ink=TextPaint()
            val bg=Paint()
            FullOverlayStyle(ctx,scope).applyTo(ink,bg,Color.MAGENTA)
            return ink to bg
        }
        for (scope in StyleScope.values()) {
            val (ink,bg)=paint(scope)
            assertEquals(Color.YELLOW,ink.color)
            assertEquals(0x990000ff.toInt(), bg.color)
            assertTrue(ink.isFakeBoldText)
            assertEquals(paint(StyleScope.COMMON).first.textSize,ink.textSize,0f)
        }
        val mode=StyleScope.MANGA
        StylePrefs.initialize(prefs,mode)
        prefs.edit().putBoolean(mode.commonKey,false).putBoolean("mangaWhite",true).apply()
        assertEquals(Color.WHITE,paint(mode).second.color)
        assertEquals(Color.BLACK,paint(mode).first.color)
        prefs.edit().putInt("fullBackground",Color.RED).apply()
        assertEquals(Color.WHITE,paint(mode).second.color)
        assertEquals(0x99ff0000.toInt(),paint(StyleScope.SCREEN).second.color)
        prefs.edit().putBoolean(mode.commonKey,true).apply()
        assertEquals(0x99ff0000.toInt(),paint(mode).second.color)
        StylePrefs.initialize(prefs,mode)
        prefs.edit().putBoolean(mode.commonKey,false).apply()
        assertEquals(Color.WHITE,paint(mode).second.color)
    }

    @Test fun legacyOverridesAreAvailableWhenOptingOut() = withIsolatedSettings { _,prefs ->
        prefs.edit().putInt("simpleBackground",0x6600ff00).putInt("simpleSize",33)
            .putInt("areaTextSize",19).putInt("areaBackground",Color.BLUE).apply()
        StylePrefs.initialize(prefs,StyleScope.DRAG)
        StylePrefs.initialize(prefs,StyleScope.AREA)
        assertEquals(40,prefs.getInt("dragOpacity",0))
        assertEquals(33,prefs.getInt("dragTextSize",0))
        assertEquals(19,prefs.getInt("areaTextSize",0))
        assertEquals(Color.BLUE,prefs.getInt("areaBackground",0))
        assertTrue(prefs.getBoolean(StyleScope.DRAG.commonKey,true))
        assertFalse(prefs.getBoolean("areaWhite",true))
        assertTrue(StylePrefs.affects(prefs,StyleScope.SCREEN,"fullWhite"))
        assertFalse(StylePrefs.affects(prefs,StyleScope.SCREEN,"mangaWhite"))
    }

    @Test fun stillImagesUseTheirOwnStylesWithoutShowingEmptyOrUnchangedCaptions() =
        withIsolatedSettings { ctx,prefs ->
            prefs.edit().putBoolean(StyleScope.MANGA.commonKey,false)
                .putBoolean("mangaSmart",false).putBoolean("mangaWhite",false)
                .putInt("mangaBackground",Color.BLUE).apply()
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                val original=Bitmap.createBitmap(640,480,Bitmap.Config.ARGB_8888)
                val output=Bitmap.createBitmap(640,480,Bitmap.Config.ARGB_8888)
                try {
                    original.eraseColor(Color.RED)
                    val rows=listOf(TranslationBlock("Hello","안녕",Rect(50,50,570,160)),
                        TranslationBlock("","잘못된 번역",Rect(50,180,570,290)),
                        TranslationBlock("123","123",Rect(50,320,570,415)))
                    for ((scope,color) in listOf(StyleScope.MANGA to Color.BLUE,StyleScope.PHOTO to Color.WHITE)) {
                        val view=ImageTranslationView(ctx,original,rows,scope)
                        view.measure(android.view.View.MeasureSpec.makeMeasureSpec(640,android.view.View.MeasureSpec.EXACTLY),android.view.View.MeasureSpec.makeMeasureSpec(480,android.view.View.MeasureSpec.EXACTLY))
                        view.layout(0,0,640,480)
                        view.draw(Canvas(output))
                        assertEquals(color,output.getPixel(75,100))
                        assertEquals(Color.RED,output.getPixel(75,225))
                        assertEquals(Color.RED,output.getPixel(75,360))
                    }
                } finally { original.recycle(); output.recycle() }
            }
        }
}
