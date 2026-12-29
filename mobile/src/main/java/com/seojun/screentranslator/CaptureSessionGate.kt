package com.seojun.screentranslator

import java.util.concurrent.atomic.AtomicInteger

/** A request belongs to exactly one capture generation. Pause, resize and stop invalidate it. */
class CaptureSessionGate {
    private val generation=AtomicInteger()
    fun retryBeforeRecognition(busy:Boolean, processingFrame:Boolean, hadSelection:Boolean):Boolean =
        busy && !processingFrame && !hadSelection
    fun repeatAfterResize(wasRepeating:Boolean,hadSelection:Boolean):Boolean = wasRepeating && !hadSelection
    fun current(): Int = generation.get()
    fun invalidate() { generation.incrementAndGet() }
    fun accepts(token: Int): Boolean = generation.get()==token
}
