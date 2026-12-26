package com.seojun.screentranslator

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class EngineSmokeTest {
    @Test fun reviewIncludesOlderFavorites() {
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val name="review-limit-test.db"
        ctx.deleteDatabase(name)
        try {
            HistoryStore(ctx,name).use { store ->
                repeat(201){ store.add("test$it","테스트","en","ko") }
                store.writableDatabase.execSQL("UPDATE history SET favorite=1")
                assertEquals(200,store.list(true).size)
                assertEquals("test0",store.list(true,null).last().original)
            }
        } finally { ctx.deleteDatabase(name) }
    }
    @Test fun testHistoryRoundTripFavoritesAndSelectiveDeletion() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val name="instrumentation-history.db"
        context.deleteDatabase(name)
        HistoryStore(context,name).use { store ->
            store.add("hello","안녕","en","ko");store.add("world","세계","en","ko")
            assertEquals(2,store.list().size)
            val first=store.list().first();store.favorite(first.id,true)
            assertEquals(first.id,store.list(true).single().id)
            store.delete(first.id)
            assertEquals("hello",store.list().single().original)
        }
        HistoryStore(context,name).use { store ->
            assertEquals("안녕",store.list().single().translated)
            store.clear();assertTrue(store.list().isEmpty())
        }
        context.deleteDatabase(name)
    }
    @Test fun testBundledOcrRecognizesSyntheticImageWithoutDownload() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val bitmap=Bitmap.createBitmap(800,200,Bitmap.Config.ARGB_8888)
        val canvas=Canvas(bitmap);canvas.drawColor(Color.WHITE)
        canvas.drawText("Hello world",30f,120f,Paint(Paint.ANTI_ALIAS_FLAG).apply { color=Color.BLACK;textSize=72f })
        val engine=TranslationEngine(context);val done=CountDownLatch(1)
        var result: List<TranslationBlock>?=null;var error: String?=null
        engine.recognize(bitmap,"latin","en","en",{result=it;done.countDown()},{error=it;done.countDown()})
        assertTrue("OCR timed out",done.await(90,TimeUnit.SECONDS))
        engine.close()
        assertNull(error)
        assertTrue(result!!.joinToString(" ") { it.original }.contains("Hello"))
        assertTrue(result!!.all { it.bounds.width()>0 && it.bounds.height()>0 })
    }
    @Test fun testTranslationRequiresConsentBeforeDownloading() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val prefs=context.getSharedPreferences("settings",0)
        val previous=prefs.getBoolean("modelConsent",false)
        prefs.edit().putBoolean("modelConsent",false).commit()
        try {
            val engine=TranslationEngine(context);val done=CountDownLatch(1)
            var result: String?=null;var error: String?=null
            engine.translate("Hello world","en","ko",{result=it;done.countDown()},{error=it;done.countDown()})
            assertTrue(done.await(30,TimeUnit.SECONDS));engine.close()
            assertNull(result);assertTrue(error?.contains("동의")==true)
        } finally { prefs.edit().putBoolean("modelConsent",previous).commit() }
    }
    @Test fun testTallOcrKeepsPageCoordinatesAndRemovesOverlapDuplicates() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val bitmap=Bitmap.createBitmap(800,3200,Bitmap.Config.ARGB_8888)
        val canvas=Canvas(bitmap);canvas.drawColor(Color.WHITE)
        val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=Color.BLACK;textSize=72f }
        canvas.drawText("Overlap",30f,1880f,paint)
        canvas.drawText("Bottom",30f,2700f,paint)
        val engine=TranslationEngine(context);val done=CountDownLatch(1)
        var result: List<TranslationBlock>?=null;var error: String?=null
        try {
            engine.recognize(bitmap,"latin","en","en",{result=it;done.countDown()},{error=it;done.countDown()})
            assertTrue("Tall OCR timed out",done.await(150,TimeUnit.SECONDS))
            assertNull(error)
            val blocks=requireNotNull(result)
            assertEquals(1,blocks.count { it.original.contains("Overlap",true) })
            val bottom=blocks.single { it.original.contains("Bottom",true) }
            assertTrue(bottom.bounds.top>2400)
            assertTrue(bottom.bounds.bottom<=bitmap.height)
            assertEquals(bottom.original,bottom.translated)
        } finally { engine.close() }
    }
}

