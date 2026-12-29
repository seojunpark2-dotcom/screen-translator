package com.seojun.screentranslator

import android.graphics.Bitmap
import android.graphics.Rect
import kotlin.math.abs

/** Zero confidence is also returned by recognizers that do not report a score. */
internal data class OcrObservation(
    val text: String,
    val bounds: Rect,
    val script: String,
    val confidence: Float
)

// Keep numeric fields for copy and export, without asking the translator to rewrite them.
private val numericField = Regex("""[\p{Sc}+−-]?\s*[0-9０-９]+(?:[ ,.:/\-][0-9０-９]+)*\s*[%％\p{Sc}]?""")

// A page counter followed by reader metadata is not a date or part of a conversation.
// The separator is often lost or read as a dash. Only accept a dash with a model-size label.
private val readerHeader = Regex(
    """\d+\s*[/／]\s*\d+\s*(?:[·•⋅|].*|[^\n]*©.*|[-–—.\s]*(?:TranslateGemma|Gemma|Qwen|Hy[- ]?MT)[\d A-Z.-]{0,15}\d\s*B)""",
    RegexOption.IGNORE_CASE
)

/** Run before language detection, context construction and duplicate selection. */
internal fun trustedOcr(bitmap: Bitmap, readings: List<OcrObservation>): List<Pair<String, Rect>> {
    val usable = readings.filter { item ->
        val text = item.text.trim()
        if (text.any(Char::isLetter)) !mixedOcrCode(text) && !readerHeader.matches(text)
        else numericField.matches(text)
    }
    val groups = usable.groupBy { it.text.filter(Char::isLetterOrDigit).lowercase() }
    val evidence = StrokeSamples(bitmap)
    return usable.mapNotNull { item ->
        val box = item.bounds
        if (box.isEmpty || !Rect.intersects(box, evidence.page)) return@mapNotNull null
        // Distinct script clients must agree at the same location. Duplicate reads
        // of the same text in overlapping page strips are not independent votes.
        if (item.confidence > 0f && item.confidence < .45f) {
            val key = item.text.filter(Char::isLetterOrDigit).lowercase()
            if ((key.length <= 3 || item.confidence < .25f) && groups.getValue(key).none { other ->
                    other.script != item.script && sameLocation(box, other.bounds)
                }) return@mapNotNull null
        }
        if (evidence.hasInk(box)) item.text to box else null
    }
}

private fun sameLocation(a: Rect, b: Rect): Boolean {
    val overlap = Rect(a)
    return overlap.intersect(b) && overlap.width().toLong() * overlap.height() * 2 >=
        minOf(a.width().toLong() * a.height(), b.width().toLong() * b.height())
}

/** A bounded RGB grid is enough to reject uniform paper and a single panel edge.
 * Work on the original bitmap because enhance mode and tall strips change coordinates.
 * Reuse the buffers across all blocks; no full-size bitmap copy or pixels retained. */
private class StrokeSamples(private val bitmap: Bitmap) {
    val page = Rect(0, 0, bitmap.width, bitmap.height)
    private val row = IntArray(bitmap.width)
    private val previous = IntArray(128)
    private val vertical = IntArray(128)
    private val checked = mutableMapOf<Rect, Boolean>()

    fun hasInk(box: Rect): Boolean {
        // Hardware images cannot be read using Bitmap.getPixels. Preserve the OCR
        // result instead of crashing or making an expensive copy on this path.
        if (bitmap.config == Bitmap.Config.HARDWARE) return true
        return checked.getOrPut(box) { measure(box) }
    }

    private fun measure(box: Rect): Boolean {
        val region = Rect(box)
        if (!region.intersect(page)) return false
        val w = region.width()
        val h = region.height()
        val cols = minOf(previous.size, w)
        val rows = minOf(20, h)
        vertical.fill(0, 0, cols)
        var inkRows = 0
        var inkColumns = 0
        for (y in 0 until rows) {
            val sourceY = region.top + ((2 * y + 1) * h) / (2 * rows)
            bitmap.getPixels(row, 0, w, region.left, sourceY, w, 1)
            var horizontal = 0
            var last = 0
            for (x in 0 until cols) {
                val color = row[((2 * x + 1) * w) / (2 * cols)]
                if (x > 0 && differs(color, last)) horizontal++
                if (y > 0 && differs(color, previous[x]) && ++vertical[x] == 2) inkColumns++
                if (inkColumns >= minOf(3, cols)) return true
                last = color
                previous[x] = color
            }
            // Require repeated crossings, not just an isolated high-contrast speck.
            if (horizontal >= 2 && ++inkRows >= minOf(3, rows)) return true
        }
        return false
    }

    private fun differs(a: Int, b: Int) =
        abs((a shr 16 and 255) - (b shr 16 and 255)) >= 6 ||
        abs((a shr 8 and 255) - (b shr 8 and 255)) >= 6 ||
        abs((a and 255) - (b and 255)) >= 6
}
