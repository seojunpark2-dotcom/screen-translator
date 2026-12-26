package com.seojun.screentranslator

import java.util.concurrent.atomic.AtomicInteger

/** A request belongs to exactly one capture generation. Pause, resize and stop invalidate it. */
class CaptureSessionGate {
    private val generation=AtomicInteger()
    fun repeatAfterResize(wasRepeating:Boolean,hadSelection:Boolean):Boolean = wasRepeating && !hadSelection
    fun current(): Int = generation.get()
    fun invalidate() { generation.incrementAndGet() }
    fun accepts(token: Int): Boolean = generation.get()==token
}
