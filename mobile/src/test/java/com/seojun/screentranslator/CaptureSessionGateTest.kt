package com.seojun.screentranslator

import org.junit.Assert.*
import org.junit.Test

class CaptureSessionGateTest {
    @Test fun resizeCanOnlyRetryAnUnselectedRequestBeforeRecognition() {
        val gate = CaptureSessionGate()
        assertTrue(gate.retryBeforeRecognition(true, false, false))
        assertFalse(gate.retryBeforeRecognition(true, true, false))
        assertFalse(gate.retryBeforeRecognition(true, false, true))
        assertFalse(gate.retryBeforeRecognition(false, false, false))
    }
    @Test fun resizeCannotExpandRegionalCapture(){
        val gate=CaptureSessionGate()
        assertFalse(gate.repeatAfterResize(true,true))
        assertFalse(gate.repeatAfterResize(false,true))
        assertFalse(gate.repeatAfterResize(false,false))
        assertTrue(gate.repeatAfterResize(true,false))
    }
    @Test fun pauseRejectsPendingFrameAndTranslation() {
        val gate=CaptureSessionGate()
        val pendingFrame=gate.current()
        val pendingTranslation=gate.current()
        gate.invalidate()
        assertFalse(gate.accepts(pendingFrame))
        assertFalse(gate.accepts(pendingTranslation))
        assertTrue(gate.accepts(gate.current()))
    }
    @Test fun subsequentResizeDoesNotReviveOldCallbacks() {
        val gate=CaptureSessionGate()
        val old=gate.current()
        gate.invalidate();val second=gate.current();gate.invalidate()
        assertFalse(gate.accepts(old));assertFalse(gate.accepts(second))
    }
}
