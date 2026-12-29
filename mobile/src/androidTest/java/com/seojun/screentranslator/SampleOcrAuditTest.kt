package com.seojun.screentranslator

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.roundToInt

/** Opt-in, offline audit. Only bundled sample pages are read. A hit checks location, not wording. */
@RunWith(AndroidJUnit4::class)
class SampleOcrAuditTest {
    private val runner = InstrumentationRegistry.getInstrumentation()

    private fun report(line: String) {
        runner.sendStatus(2, Bundle().apply { putString("stream", "\n$line\n") })
    }

    private fun scan(engine: TranslationEngine, image: Bitmap, trusted: Boolean): List<TranslationBlock> {
        val done = CountDownLatch(1)
        var results: List<TranslationBlock>? = null
        var error: String? = null
        engine.scan(image, "multi", false, { results = it; done.countDown() },
            { error = it; done.countDown() }, trustedOnly = trusted)
        assertTrue("Sample scan timed out", done.await(120, TimeUnit.SECONDS))
        return checkNotNull(results) { error ?: "Missing OCR result" }
    }

    private data class Caption(val id: String, val box: Rect)
    private data class Totals(var possible: Int = 0, var matched: Int = 0, var extra: Int = 0) {
        override fun toString() = "matched=$matched/$possible spurious=$extra"
    }

    private fun captions(page: JSONObject, image: Bitmap): List<Caption> {
        val regions = page.getJSONArray("regions")
        // About 8 pixels on a 1024-wide page, allowing for split lines and rounded edges.
        val pad = (minOf(image.width, image.height) * .008).roundToInt()
        return List(regions.length()) { index ->
            val region = regions.getJSONObject(index)
            val bounds = region.getJSONArray("bounds")
            fun coord(i: Int, size: Int) = (bounds.getDouble(i) * size).roundToInt()
            val rect = Rect(coord(0, image.width), coord(1, image.height),
                coord(2, image.width), coord(3, image.height))
            rect.inset(-pad, -pad)
            Caption(region.getString("id"), rect)
        }
    }

    // Several recognized lines can cover one caption. Count that annotation once.
    private fun overlaps(block: Rect, caption: Rect): Boolean {
        val intersection = Rect(block)
        if (!intersection.intersect(caption)) return false
        fun area(box: Rect) = box.width().toLong() * box.height()
        return 2 * area(intersection) >= minOf(area(block), area(caption))
    }

    private fun measure(label: String, expected: List<Caption>, blocks: List<TranslationBlock>,
                        language: Totals, overall: Totals) {
        val letters = blocks.filter { it.original.any(Char::isLetter) }
        val missed = expected.filter { cap -> letters.none { overlaps(it.bounds, cap.box) } }
        val spurious = letters.filter { block -> expected.none { overlaps(block.bounds, it.box) } }
        val page = Totals(expected.size, expected.size - missed.size, spurious.size)
        for (sum in listOf(language, overall)) {
            sum.possible += page.possible
            sum.matched += page.matched
            sum.extra += page.extra
        }
        val details = spurious.take(8).joinToString(" | ") {
            val text = it.original.replace(Regex("""\s+"""), " ").take(36).dropLastWhile(Char::isHighSurrogate)
            text + " " + it.bounds.toShortString()
        }
        val ids = missed.joinToString { it.id }
        report("$label $page missed=[$ids] extras=[$details]")
    }

    @Test fun compareBundledPages() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("ocrAudit") == "true")
        val assets = runner.targetContext.assets
        val overallRaw = Totals()
        val overallTrusted = Totals()
        withIsolatedSettings { context, _ ->
            TranslationEngine(context).use { engine ->
                for (lang in listOf("en", "ja")) {
                    val languageRaw = Totals()
                    val languageTrusted = Totals()
                    val base = "sample_manga/$lang/"
                    val pages = assets.open(base + "ocr.json").bufferedReader().use {
                        JSONObject(it.readText()).getJSONArray("pages")
                    }
                    for (number in 2..6) {
                        val page = pages.getJSONObject(number - 1)
                        val image = assets.open(base + page.getString("image")).use {
                            requireNotNull(BitmapFactory.decodeStream(it))
                        }
                        val expected = captions(page, image)
                        measure("$lang/$number raw", expected, scan(engine, image, false), languageRaw, overallRaw)
                        measure("$lang/$number trusted", expected, scan(engine, image, true), languageTrusted, overallTrusted)
                        // On timeout, a native task may still hold the image.
                        image.recycle()
                    }
                    report("$lang total raw $languageRaw / trusted $languageTrusted")
                    assertTrue("$lang lost captions", languageTrusted.matched >= languageRaw.matched)
                    assertTrue("$lang added false positives", languageTrusted.extra <= languageRaw.extra)
                }
            }
        }
        report("ALL raw $overallRaw / trusted $overallTrusted")
        assertTrue("No sample annotations", overallRaw.possible > 0)
        assertTrue("No recognized sample text", overallRaw.matched > 0 && overallTrusted.matched > 0)
    }
}
