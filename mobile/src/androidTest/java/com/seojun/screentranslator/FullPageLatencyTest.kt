package com.seojun.screentranslator

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Run alone in a fresh instrumentation process with -e benchmark true. No screen sharing. */
@RunWith(AndroidJUnit4::class)
class FullPageLatencyTest {
    private val runner = InstrumentationRegistry.getInstrumentation()

    private fun page(vararg lines: String): Bitmap {
        val image = Bitmap.createBitmap(960, 1520, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        canvas.drawColor(Color.LTGRAY)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 48f }
        lines.forEachIndexed { index, text ->
            val y = index * 380f
            paint.color = Color.WHITE
            canvas.drawRoundRect(24f, y + 70, 936f, y + 310, 40f, 40f, paint)
            paint.color = Color.BLACK
            require(paint.measureText(text) < 830f)
            canvas.drawText(text, 64f, y + 205, paint)
        }
        return image
    }

    private fun measure(engine: TranslationEngine, label: String, image: Bitmap) {
        val latch = CountDownLatch(1)
        var first: Long? = null
        var finished = 0L
        var error: String? = null
        var rows = emptySet<Int>()
        val start = SystemClock.elapsedRealtime()
        fun observe(blocks: List<TranslationBlock>) {
            val elapsed = SystemClock.elapsedRealtime() - start
            rows = blocks.filter { it.translated != it.original && it.translated.any { c -> c in '가'..'힣' } }
                .map { it.bounds.centerY() / 380 }.toSet()
            if (rows.isNotEmpty() && first == null) first = elapsed
            finished = elapsed
        }
        engine.recognizeFull(image, "multi", "en", "ko", ::observe, {
            observe(it)
            latch.countDown()
        }, { error = it; latch.countDown() })
        assertTrue("Timeout in $label", latch.await(180, TimeUnit.SECONDS))
        assertNull(error)
        runner.sendStatus(2, Bundle().apply {
            putString("stream", "\n$label first=${first}ms complete=${finished}ms translatedRows=${rows.size}/4\n")
        })
        assertEquals(label, setOf(0, 1, 2, 3), rows)
    }

    @Test fun fullPageLatency() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("benchmark") == "true")
        val model = requireNotNull(ModelStore.selected(runner.targetContext)) { "Select an installed model first" }
        withIsolatedSettings { ctx, prefs ->
            prefs.edit().putString("modelId", model.name).putBoolean("modelConsent", false)
                .putString("source", "en").putString("target", "ko").putString("script", "multi").apply()
            val cold = page("Where is the train station?", "Please bring an umbrella.",
                "The train is coming!", "Can you open the window?")
            val warm = page("I am going home now.", "Did you finish your lunch?",
                "We will meet tomorrow.", "Please close the door.")
            TranslationEngine(ctx).use { engine ->
                measure(engine, "cold", cold)
                measure(engine, "warm", warm)
                measure(engine, "repeat", warm)
            }
            cold.recycle()
            warm.recycle()
        }
    }
}
