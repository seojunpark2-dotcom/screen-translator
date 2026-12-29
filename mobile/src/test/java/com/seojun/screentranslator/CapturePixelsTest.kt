package com.seojun.screentranslator

import org.junit.Assert.*
import org.junit.Test

class CapturePixelsTest {
    private val profile = CaptureProfile("ja", "ko", "ja", false, false, true, false, "model-a/chat")
    private val region = PixelRegion(30, 40, 32, 42)
    private fun frame(
        settings: CaptureProfile = profile, bounds: PixelRegion = region,
        pixels: IntArray = intArrayOf(1, 2, 3, 4)
    ) = CapturePixels(settings, bounds, pixels)

    @Test fun unchangedRegionIsReusableOnlyWithTheSameTranslationSettings() {
        val previous = frame()
        assertTrue(previous.matches(frame()))
        assertFalse(previous.matches(frame(profile.copy(engine = "model-b/chat"))))
        assertFalse(previous.matches(frame(profile.copy(engine = "model-a/formal"))))
        assertFalse(previous.matches(frame(profile.copy(manga = false))))
        assertFalse(previous.matches(frame(profile.copy(target = "en"))))
        assertFalse(previous.matches(frame(bounds = PixelRegion(31, 40, 33, 42))))
        assertFalse(previous.matches(frame(pixels = intArrayOf(1, 2, 3, 5))))
    }

    @Test fun samplesAreIndexedFromAbsoluteOcrCoordinatesOnlyWithinTheSelection() {
        val cached = frame()
        assertEquals(1, cached.sample(30, 40))
        assertEquals(4, cached.sample(31, 41))
        assertNull(cached.sample(29, 41))
        assertNull(cached.sample(32, 40))
        assertNull(cached.sample(31, 42))
    }
}
