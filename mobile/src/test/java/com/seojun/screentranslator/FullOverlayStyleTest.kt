package com.seojun.screentranslator

import org.junit.Assert.assertEquals
import org.junit.Test

class FullOverlayStyleTest {
    @Test fun darkAndLightSamplesUseContrastingText() {
        assertEquals(0xff222222.toInt() to -1, FullOverlayStyle.smartColors(0x44222222))
        assertEquals(0xffffff00.toInt() to 0xff000000.toInt(), FullOverlayStyle.smartColors(0x00ffff00))
        assertEquals(0xff0000ff.toInt() to -1, FullOverlayStyle.smartColors(0x000000ff))
    }

    @Test fun automaticSelectionRespectsManualFallback() {
        val custom = OverlayStyle(0xff445566.toInt(), 0xffeeeeee.toInt(), 16, true)
        assertEquals(custom, custom.adapt(null, smart = true, transparent = false))
        assertEquals(custom, custom.adapt(0xffffff, smart = false, transparent = false))
        assertEquals(custom.copy(background = 0xff000000.toInt(), text = -1),
            custom.adapt(0, smart = true, transparent = false))
    }

    @Test fun transparencyPreservesReadableText() {
        val custom = OverlayStyle(0xff114455.toInt(), -1, 13, false)
        val smart = custom.adapt(0xffffff, smart = true, transparent = true)
        assertEquals(0xff000000.toInt(), smart.text)
        assertEquals(0, smart.background ushr 24)
        assertEquals(custom.copy(background = 0x114455), custom.adapt(null, false, true))
    }
}
