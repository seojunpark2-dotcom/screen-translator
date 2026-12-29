package com.seojun.screentranslator

import java.nio.ByteBuffer
import kotlin.math.abs

/** RGBA_8888 may have padding between rows but no padding after the last pixel. */
internal fun packedRgba(data: ByteBuffer, width: Int, height: Int, stride: Int): ByteBuffer {
    val bytes = width * 4
    require(width > 0 && height > 0 && stride >= bytes)
    require((height - 1L) * stride + bytes <= data.remaining())
    val source = data.slice()
    if (stride == bytes) return source
    val packed = ByteBuffer.allocateDirect(bytes * height)
    repeat(height) { y ->
        source.limit(y * stride + bytes)
        source.position(y * stride)
        packed.put(source)
    }
    packed.flip()
    return packed
}

/** A sparse RGB grid, excluding the clock, navigation bar and display edges. */
internal class ScreenSample private constructor(
    private val width: Int, private val height: Int, private val step: Int,
    private val columns: Int, private val colors: IntArray
) {
    companion object {
        fun read(data: ByteBuffer, width: Int, height: Int, stride: Int): ScreenSample {
            val buffer = data.slice() // big endian RGBA, independent of the source byte order
            val step = maxOf(2, maxOf(width, height) / 320)
            val columns = (width - 2 * step).coerceAtLeast(0) / step
            val rows = (height - height / 25 - height / 40) / step
            val colors = IntArray(columns * rows)
            var i = 0
            repeat(rows) { row ->
                val start = (height / 25 + row * step) * stride
                for (x in 1..columns) colors[i++] = buffer.getInt(start + x * step * 4)
            }
            return ScreenSample(width, height, step, columns, colors)
        }
    }

    fun changed(next: ScreenSample, ignore: List<PixelRegion> = emptyList(),
                onHit: ((Int) -> Unit)? = null): Boolean {
        if (width != next.width || height != next.height) return true
        var count = 0
        for (i in colors.indices) {
            val a = colors[i]
            val b = next.colors[i]
            if (a == b) continue
            if (abs((a ushr 24) - (b ushr 24)) < 14 &&
                abs((a ushr 16 and 255) - (b ushr 16 and 255)) < 14 &&
                abs((a ushr 8 and 255) - (b ushr 8 and 255)) < 14) continue
            if (ignore.isNotEmpty()) {
                val x = (i % columns + 1) * step
                val y = height / 25 + i / columns * step
                val index = ignore.indexOfFirst { x in it.left until it.right && y in it.top until it.bottom }
                if (index >= 0) {
                    // A shared edge cannot tell us which of two pending surfaces was drawn.
                    if (onHit != null) {
                        val shared = (index + 1 until ignore.size).any { other ->
                            val box = ignore[other]
                            x in box.left until box.right && y in box.top until box.bottom
                        }
                        if (!shared) onHit(index)
                    }
                    continue
                }
            }
            if (++count >= 10) return true
        }
        return false
    }
}

/** Main thread. Compare against the composite only after our own window appears. */
internal class ScreenWatch(private var reference: ScreenSample) {
    private var bubbleUntil = -1L
    private var resultUntil = -1L
    private val pendingRows = mutableSetOf<Int>()

    fun presenting(now: Long) = now <= maxOf(bubbleUntil, resultUntil)
    fun presentBubble(now: Long) { bubbleUntil = now + 300 }
    fun present(now: Long, previousCount: Int = 0, total: Int = 1) {
        if (now > resultUntil) pendingRows.clear()
        for (row in previousCount until total) pendingRows.add(row)
        resultUntil = now + 300
    }

    fun changed(next: ScreenSample, now: Long, overlays: List<PixelRegion> = emptyList(),
                bubble: PixelRegion? = null): Boolean {
        val before = reference
        if (!before.changed(next)) return false
        reference = next
        if (!presenting(now)) return true
        val rows = if (now <= resultUntil) pendingRows.filter { it < overlays.size } else emptyList()
        val results = rows.map { overlays[it] }
        val button = if (now <= bubbleUntil) listOfNotNull(bubble) else emptyList()
        // Cumulative results may reach the display in one composite or several.
        // Retire only rows whose first draw was observed. Keep watching older rows.
        // Separate label windows can be composited in either order.
        val seen = BooleanArray(results.size)
        val external = before.changed(next, results + button) { index ->
            if (index < results.size) seen[index] = true else bubbleUntil = -1
        }
        for (index in rows.indices) if (seen[index]) pendingRows.remove(rows[index])
        if (pendingRows.isEmpty()) resultUntil = -1
        return external
    }
}

/** Coalesce a scroll burst without letting an animation postpone the next capture forever. */
internal class RefreshDelay {
    private var first: Long? = null
    fun next(now: Long): Long {
        val start = first ?: now.also { first = it }
        return (1200 - (now - start)).coerceIn(0L, 320L)
    }
    fun reset() { first = null }
}

/** Main-thread ownership of one clean-frame request and its bounded retries. */
internal class FrameRecovery {
    enum class Outcome { RETRY, WAIT_FOR_SCREEN, FAIL }
    class Attempt(val timeoutMs: Long)

    private var remaining = 0
    private var current: Attempt? = null

    fun begin() {
        current = null
        remaining = 3
    }

    fun arm(): Attempt? {
        if (remaining == 0 || current != null) return null
        val attempt = Attempt(if (remaining == 3) 1100L else 1800L)
        remaining--
        current = attempt
        return attempt
    }

    fun accept(attempt: Attempt): Boolean {
        if (attempt !== current) return false
        cancel()
        return true
    }

    fun missed(continuous: Boolean): Outcome {
        current = null
        return when {
            remaining > 0 -> Outcome.RETRY
            continuous -> Outcome.WAIT_FOR_SCREEN
            else -> Outcome.FAIL
        }
    }

    fun cancel() {
        current = null
        remaining = 0
    }
}
