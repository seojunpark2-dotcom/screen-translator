package com.seojun.screentranslator

import org.junit.Assert.*
import org.junit.Test

class PendingCaptureTest {
    @Test fun onlyOneGrantForOneLiveRequest(){
        val gate=PendingCapture()
        assertFalse(gate.accept(null))
        val first=gate.begin()!!
        assertNull(gate.begin())
        gate.cancel()
        assertFalse(gate.accept(first))
        val second=gate.begin()!!
        assertFalse(gate.accept(first))
        assertTrue(gate.waiting)
        assertTrue(gate.accept(second))
        assertFalse(gate.accept(second))
        assertFalse(PendingCapture().accept(second))
    }
    @Test fun subtitleTimerIgnoresBackgroundMotion(){
        val timer=SubtitleTimer()
        assertFalse(timer.hide("hello",1_000,5))
        assertFalse(timer.hide("hello",5_999,5))
        assertTrue(timer.hide("hello",6_000,5))
        assertFalse(timer.hide("world",6_100,5))
        assertFalse(timer.hide("world",60_000,0))
    }
    @Test fun rotationCannotRestartFullTimer(){
        assertEquals(60_000L,autoRemaining(10_000,850_000,15))
        assertEquals(0L,autoRemaining(10_000,920_000,15))
    }
}
