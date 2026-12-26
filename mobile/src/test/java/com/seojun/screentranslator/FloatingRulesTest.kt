package com.seojun.screentranslator

import org.junit.Assert.*
import org.junit.Test

class FloatingRulesTest {
    @Test fun selectionInReadingOrder() {
        val s = CopySelection(listOf("one","two","three"))
        assertEquals("",s.text)
        s.toggle(2); s.toggle(0)
        assertEquals("one\nthree",s.text)
        s.toggle(0)
        assertEquals("three",s.text)
        s.all()
        assertEquals("one\ntwo\nthree",s.text)
        s.reset(); assertTrue(s.text.isEmpty())
    }

    @Test fun flipRequiresAFullCycle() {
        val g = MotionSequence()
        assertFalse(g.flip(9f, 100))
        assertFalse(g.flip(-9f, 200))
        assertFalse(g.flip(9f, 210))
        assertFalse(g.flip(-9f, 400))
        assertTrue(g.flip(9f, 1200))
        assertFalse(g.flip(9f, 1800))
    }

    @Test fun waveRejectsCoveredPocketAndNoise() {
        val g = MotionSequence()
        assertFalse(g.wave(false, 100))
        assertFalse(g.wave(true, 200))
        assertFalse(g.wave(false, 2400))
        assertFalse(g.wave(true, 2500))
        assertTrue(g.wave(false, 2820))
        assertFalse(g.wave(false, 2960))
    }

    @Test fun learningScheduleHandlesRetries() {
        val now = 200000000L
        assertTrue(ReviewTime.due(0,now))
        assertFalse(ReviewTime.due(ReviewTime.next(1,now),now+5000))
        assertTrue(ReviewTime.due(ReviewTime.next(1,now),now+86400000L))
        assertTrue(ReviewTime.next(6,now)>ReviewTime.next(1,now))
    }
}
