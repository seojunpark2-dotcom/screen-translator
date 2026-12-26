package com.seojun.screentranslator

import org.junit.Assert.*
import org.junit.Test

class PageGeometryTest {
    @Test fun tallPagesRetainReadableWidthWithinPixelBudget() {
        val (w, h) = PageGeometry.decodeSize(1200, 10000)
        assertEquals(1200, w); assertEquals(10000, h)
        val (largeW, largeH) = PageGeometry.decodeSize(100000, 100000)
        assertTrue(largeW.toLong() * largeH <= 12_000_000)
        assertTrue(largeW <= 2400); assertTrue(largeH <= 16000)
    }
    @Test fun stripsCoverWholePageWithOverlapAndNoEmptyTail() {
        assertEquals(listOf(0..499), PageGeometry.strips(500))
        val strips = PageGeometry.strips(10000)
        assertEquals(0, strips.first().first); assertEquals(9999, strips.last().last)
        strips.zipWithNext().forEach { (a, b) -> assertEquals(240, a.last - b.first + 1) }
        assertTrue(strips.all { it.last - it.first + 1 <= 2000 })
    }
    @Test fun archivePagesUseNaturalOrderIncludingHugeNumbers() {
        assertEquals(listOf("page1.png", "page2.png", "page10.png", "page999999999999999999999.png"),
            listOf("page10.png", "page999999999999999999999.png", "page2.png", "page1.png").sortedWith(PageGeometry.pageOrder))
    }
    @Test(expected = IllegalArgumentException::class) fun rejectInvalidDimensions() { PageGeometry.decodeSize(0, 200) }
}
