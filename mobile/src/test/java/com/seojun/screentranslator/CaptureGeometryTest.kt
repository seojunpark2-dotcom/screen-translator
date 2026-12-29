package com.seojun.screentranslator

import org.junit.Assert.*
import org.junit.Test

class CaptureGeometryTest {
    @Test fun droppingOnEmptySpaceDoesNotPickAnUnrelatedCaption() {
        val boxes = listOf(PixelRegion(10,20,60,45), PixelRegion(10,300,100,315))
        assertNull(CaptureGeometry.nearest(boxes, 40f, 199f, 8f))
        assertNull(CaptureGeometry.nearest(emptyList(), 40f, 32f, 8f))
        assertEquals(0,CaptureGeometry.nearest(boxes, 40f, 42f, 8f))
        assertEquals(1,CaptureGeometry.nearest(boxes, 106f, 313f, 8f))
    }
    @Test fun reversedDragIsNormalizedAndClamped() {
        assertEquals(PixelRegion(0, 20, 100, 80), CaptureGeometry.region(120f, 80f, -5f, 20f, 100, 200))
    }
    @Test fun emptySelectionIsRejected() {
        assertNull(CaptureGeometry.region(20f, 20f, 20f, 90f, 100, 200))
    }
    @Test fun coordinatesScaleToCapturedImage() {
        assertEquals(PixelRegion(100, 200, 300, 400), CaptureGeometry.scale(PixelRegion(50,100,150,200), 500,1000,1000,2000))
    }
    @Test fun cacheSeparatesLanguagesAndEvictsOldEntries() {
        val cache = TranslationCache(2)
        cache.put("hello", "en", "ko", "안녕")
        assertNull(cache.get("hello", "en", "ja"))
        assertEquals("안녕", cache.get("hello", "en", "ko"))
        cache.put("one", "en", "ko", "하나")
        cache.put("two", "en", "ko", "둘")
        assertNull(cache.get("hello", "en", "ko"))
    }
}
