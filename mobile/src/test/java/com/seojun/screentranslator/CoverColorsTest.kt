package com.seojun.screentranslator

import org.junit.Assert.*
import org.junit.Test

class CoverColorsTest {
    @Test fun lightAndDarkCompositesHideTheOriginalInk() {
        for (opacity in listOf(0.6f, 0.75f, 0.8f, 1f)) {
            for (value in listOf(0, 80, 120, 220, 255)) {
                val matrix = coverMatrix(0xff000000.toInt() or (value * 0x10101), opacity)
                val reference = matrix[4] * opacity
                for (source in listOf(0f, 55f, 185f, 255f)) {
                    val painted = matrix[0] * source + matrix[4]
                    assertTrue(painted in -0.001f..255.001f)
                    assertEquals(reference, painted * opacity + source * (1-opacity), 0.01f)
                }
            }
        }
    }
    @Test fun tintedBackgroundKeepsItsColorAndDoesNotLeakChannels(){
        val m=coverMatrix(0xff578b95.toInt(),0.8f)
        assertEquals(87f,m[4]*0.8f,0.01f)
        assertEquals(139f,m[9]*0.8f,0.01f)
        assertEquals(149f,m[14]*0.8f,0.01f)
        assertEquals(1f,m[18],0f)
        assertEquals(0f,m[1],0f)
    }
    @Test fun readableContrastKeepsGoodManualChoices() {
        val custom=OverlayStyle(0xff112233.toInt(),0xffeeeeee.toInt(),16,true)
        assertEquals(custom,custom.sharpen())
        assertEquals(-1,custom.copy(text=0xff121212.toInt()).sharpen().text)
        assertEquals(0xff000000.toInt(),custom.copy(background=-1).sharpen().text)
    }
}
