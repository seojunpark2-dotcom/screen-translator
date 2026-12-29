package com.seojun.screentranslator

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FullPageProgressTest {
    private fun page(): Bitmap {
        val bitmap = Bitmap.createBitmap(960, 1440, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 56f }
        // Deliberately different lengths so OCR candidate ranking is not reading order.
        listOf("Good morning", "Please close the door", "Wait here", "Where is the train station")
            .forEachIndexed { index, line -> canvas.drawText(line, 48f, 200f + index * 360, ink) }
        return bitmap
    }

    @Test fun publishesBeforeAllRowsFinishAndPreservesReadingOrder() = runPage(cancel = false)
    @Test fun cancelledPageNeverPublishesMoreRowsOrFinishes() = runPage(cancel = true)

    @Test fun laterFailureRetainsFirstRowAndNextScreenStillTranslates() = withIsolatedSettings { ctx,prefs ->
        prefs.edit().putString("modelId","isolated").putBoolean("modelConsent",false).apply()
        val failed=CountDownLatch(1)
        val next=CountDownLatch(1)
        var calls=0
        val image=page()
        var partial=emptyList<TranslationBlock>()
        var completed=false
        var nextResults=emptyList<TranslationBlock>()
        TranslationEngine(ctx) { _,_,_ ->
            if (++calls==2) error("second row failed")
            "번역 $calls"
        }.use { engine ->
            engine.recognizeFull(image,"latin","en","ko",{partial=it},
                {completed=true},{failed.countDown()})
            assertTrue(failed.await(45,TimeUnit.SECONDS))
            assertFalse(completed)
            assertEquals("번역 1",partial.single().translated)
            assertEquals(2,calls)

            fun sample(value:Byte):ScreenSample {
                val buffer=java.nio.ByteBuffer.wrap(ByteArray(120*240*4){value})
                return ScreenSample.read(buffer,120,240,480)
            }
            val original=sample(0)
            val visible=sample(90)
            val watch=ScreenWatch(original)
            watch.present(0,0,partial.size)
            assertFalse(watch.changed(visible,50,listOf(PixelRegion(0,0,120,240))))
            assertFalse(watch.changed(visible,900))
            assertTrue(watch.changed(sample(40),1000))
            val nextPage=page()
            Canvas(nextPage).drawText("Next story",48f,1340f,Paint().apply { textSize=54f })
            engine.recognizeFull(nextPage,"latin","en","ko",{},
                {nextResults=it;next.countDown()},{next.countDown()})
            assertTrue(next.await(45,TimeUnit.SECONDS))
            assertTrue(nextResults.size>=4)
            assertFalse(completed)
            image.recycle()
            nextPage.recycle()
        }
    }

    @Test fun filtersRowsOutsideScreenContentBeforeTranslation() = withIsolatedSettings { ctx, prefs ->
        prefs.edit().putString("modelId","isolated").putBoolean("modelConsent",false).apply()
        var calls=0
        val finished=CountDownLatch(1)
        val visible=mutableListOf<List<Int>>()
        var error:String?=null
        val bitmap=page()
        TranslationEngine(ctx) { _,_,_ -> "번역 ${++calls}" }.use { engine ->
            fun record(rows:List<TranslationBlock>){
                visible.add(rows.map { it.bounds.centerY()/360 })
            }
            engine.recognizeFull(bitmap,"latin","en","ko",::record,
                {record(it);finished.countDown()},{error=it;finished.countDown()},
                PixelRegion(0,360,960,1080))
            assertTrue(finished.await(45,TimeUnit.SECONDS))
            assertNull(error)
            assertEquals(2,calls)
            assertEquals(listOf(listOf(1),listOf(1,2)),visible)
            bitmap.recycle()
        }
    }

    private fun runPage(cancel: Boolean) = withIsolatedSettings { ctx, prefs ->
        prefs.edit().putString("modelId", "isolated").putBoolean("modelConsent", false).apply()
        val blocked = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val first = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val partials = CopyOnWriteArrayList<List<Int>>()
        val layout = CopyOnWriteArrayList<Int>()
        var knownAtFirstResult = 0
        var result = emptyList<Int>()
        var failure: String? = null
        var calls = 0
        val engine = TranslationEngine(ctx) { _, _, _ ->
            calls++
            if (calls == 2) {
                blocked.countDown()
                check(resume.await(30, TimeUnit.SECONDS))
            }
            "번역 $calls"
        }
        fun rows(blocks: List<TranslationBlock>) = blocks.filter { it.translated.startsWith("번역 ") }
            .map { it.bounds.centerY() / 360 }
        try {
            engine.recognizeFull(page(), "latin", "en", "ko", {
                if (partials.isEmpty()) knownAtFirstResult = layout.size
                partials.add(rows(it))
                first.countDown()
            }, {
                result = rows(it)
                finished.countDown()
            }, { failure = it; finished.countDown() }, onLayout = { boxes ->
                layout.addAll(boxes.map { it.centerY() / 360 })
            })
            assertTrue("Second row did not start", blocked.await(60, TimeUnit.SECONDS))
            assertTrue("First row was withheld", first.await(10, TimeUnit.SECONDS))
            assertEquals(1, partials.first().size)
            assertEquals(4, knownAtFirstResult)
            assertEquals(listOf(0, 1, 2, 3), layout.toList())
            assertEquals(1L, finished.count)
            if (cancel) {
                engine.cancelPending()
                resume.countDown()
                // A later callback on the same serial worker and main queue fences the old page.
                val barrier = CountDownLatch(1)
                engine.translate("Fresh request", "en", "ko", { barrier.countDown() }, {})
                assertTrue(barrier.await(15, TimeUnit.SECONDS))
                assertEquals(1L, finished.count)
                assertEquals(1, partials.size)
            } else {
                resume.countDown()
                assertTrue(finished.await(15, TimeUnit.SECONDS))
                assertNull(failure)
                assertEquals(listOf(0, 1, 2, 3), result)
                assertTrue(partials.all { it == it.sorted() && result.containsAll(it) })
            }
        } finally {
            resume.countDown()
            engine.close()
        }
    }
}
