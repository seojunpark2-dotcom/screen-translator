package com.seojun.screentranslator

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class OcrEvidenceTest {
    private val box = Rect(0, 0, 128, 80)
    private fun candidate(value: String, confidence: Float = 0f, script: String = "latin") =
        OcrObservation(value, box, script, confidence)

    private fun withPage(body: (Bitmap, Canvas) -> Unit) {
        val image = Bitmap.createBitmap(box.width(), box.height(), Bitmap.Config.ARGB_8888)
        image.eraseColor(Color.WHITE)
        try { body(image, Canvas(image)) } finally { image.recycle() }
    }

    @Test fun emptyPaperAndSinglePanelEdgeAreNotCaptionsEvenWithMultipleVotes() = withPage { image, canvas ->
        val guess = listOf(candidate("Hey", .9f), candidate("Hey", .9f, "ja"))
        assertTrue(trustedOcr(image, guess).isEmpty())
        canvas.drawRect(0f, 0f, 50f, 80f, Paint().apply { color = Color.BLACK })
        assertTrue(trustedOcr(image, guess).isEmpty())
        image.eraseColor(Color.WHITE)
        canvas.drawPoint(45f, 46f, Paint().apply { strokeWidth = 2f })
        assertTrue(trustedOcr(image, listOf(candidate("K", .98f))).isEmpty())
        assertTrue(trustedOcr(image, listOf(candidate("Hi!").copy(bounds=Rect(300,0,360,70)))).isEmpty())
    }

    @Test fun shortAndLowContrastRepliesAreNotDiscardedOnLengthOrMissingConfidence() = withPage { image, canvas ->
        for (line in listOf("え", "응", "No!", "好", "OK")) {
            canvas.drawColor(Color.WHITE)
            canvas.drawText(line, 8f, 59f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = 46f
                color = Color.rgb(235, 235, 235)
            })
            assertEquals(line, trustedOcr(image, listOf(candidate(line))).single().first)
        }
    }

    @Test fun repeatFromOneRecognizerIsNotIndependentEvidence() = withPage { image, canvas ->
        canvas.drawText("Hi", 8f, 59f, Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 54f })
        val guess = candidate("Hi", .12f)
        assertTrue(trustedOcr(image, listOf(guess, guess)).isEmpty())
        val elsewhere = guess.copy(script = "ja", bounds = Rect(0, 90, 128, 170))
        assertTrue(trustedOcr(image, listOf(guess, elsewhere)).isEmpty())
        val matching = guess.copy(script = "ja", text = "HI!")
        assertTrue(trustedOcr(image, listOf(guess, matching)).isNotEmpty())
    }

    @Test fun artNoiseCannotEnterContextOrDisplaceAnActualCaption() = withPage { image, canvas ->
        canvas.drawText("Go!", 8f, 59f, Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 54f })
        val mixed = candidate("ID १.", .6f, "hi")
        val guesses = listOf(candidate("Go!", .8f), mixed, candidate("८", .7f, "hi"), candidate("///"))
        assertEquals("Go!", trustedOcr(image, guesses).single().first)
    }

    @Test fun keepNumericFieldsButSkipReaderMetadata() = withPage { image, canvas ->
        canvas.drawText("12:50", 5f, 59f, Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 37f })
        val fields = listOf("12:50", "₩1,500", "49.90", "75%", "3/13 of us agreed.", "10/25. Meet me here.")
        val headers = listOf("3 / 13 · Gemma 4 E2B · © Publisher", "4/13 • Book",
            "2/13 - Gemma 4 E2B", "3 / 13 Gemma 4 E2B", "4/13 - Qwen3 4B")
        assertEquals(fields, trustedOcr(image, (headers + fields).map { candidate(it) }).map { it.first })
    }

    @Test fun sampleMangaKeepsAnnotatedEnglishAndJapaneseBalloons() {
        val assets = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.assets
        for (lang in listOf("en", "ja")) {
            val base = "sample_manga/$lang/"
            val page = assets.open(base + "ocr.json").bufferedReader().use {
                JSONObject(it.readText()).getJSONArray("pages").getJSONObject(1)
            }
            val image = assets.open(base + page.getString("image")).use {
                requireNotNull(BitmapFactory.decodeStream(it))
            }
            try {
                val regions = page.getJSONArray("regions")
                val captions = List(regions.length()) { index ->
                    val region = regions.getJSONObject(index)
                    val box = region.getJSONArray("bounds")
                    fun coord(i: Int, size: Int) = (box.getDouble(i) * size).toInt()
                    OcrObservation(region.getString("text"), Rect(
                        coord(0, image.width), coord(1, image.height),
                        coord(2, image.width), coord(3, image.height)
                    ), lang, 0f)
                }
                assertEquals(captions.map { it.text }, trustedOcr(image, captions).map { it.first })
            } finally { image.recycle() }
        }
    }

    @Test fun emptyScreenDoesNotReachModelAndFollowingPageStillTranslates() =
        withIsolatedSettings { ctx, prefs ->
            prefs.edit().putString("modelId", "isolated").apply()
            val calls = mutableListOf<String>()
            TranslationEngine(ctx) { _, body, _ -> calls.add(body); "안녕" }.use { engine ->
                val image = Bitmap.createBitmap(640, 320, Bitmap.Config.ARGB_8888)
                fun page(): List<TranslationBlock> {
                    var blocks: List<TranslationBlock>? = null
                    var failure: String? = null
                    val done = CountDownLatch(1)
                    engine.recognizeFull(image, "multi", "en", "ko", {},
                        { blocks = it; done.countDown() }, { failure = it; done.countDown() })
                    assertTrue(done.await(60, TimeUnit.SECONDS))
                    return checkNotNull(blocks) { failure.orEmpty() }
                }
                try {
                    image.eraseColor(Color.WHITE)
                    assertTrue(page().isEmpty())
                    assertTrue(calls.isEmpty())
                    Canvas(image).drawText("Hi!", 48f, 150f, Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 78f })
                    assertTrue(page().any { it.translated == "안녕" })
                    assertTrue(calls.any { it.contains("Hi", true) })
                } finally { image.recycle() }
            }
        }
}
