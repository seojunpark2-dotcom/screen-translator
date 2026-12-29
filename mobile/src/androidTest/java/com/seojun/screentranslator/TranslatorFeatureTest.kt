package com.seojun.screentranslator

import android.graphics.*
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.Assume.assumeTrue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class TranslatorFeatureTest {
    private val ctx=InstrumentationRegistry.getInstrumentation().targetContext
    @Test fun wordExportSearchAndAtomicRestore(){
        val name="transfer-check.db"
        ctx.deleteDatabase(name)
        try{
            HistoryStore(ctx,name).use{db->
                db.add("John's cap","존의 모자","en","ko",true)
                db.add("Not included","제외","en","ko")
                val data=db.exportWords()
                db.clear()
                assertEquals(1,db.importWords(data))
                assertEquals(0,db.importWords(data))
                assertEquals(1,db.list(true,200,"CAP").size)
                assertEquals(1,db.list(true,200,"모자").size)
                assertEquals(0,db.list(true,200,"%").size)
                assertTrue(runCatching{db.importWords("""[{"word":"a","meaning":"b"},{}]""")}.isFailure)
                assertEquals(1,db.list().size)
            }
        }finally{ctx.deleteDatabase(name)}
    }

    @Test fun allBundledPagesAndRegions(){
        for(lang in listOf("en","ja")){
            val pages=org.json.JSONObject(ctx.assets.open("sample_manga/$lang/ocr.json").bufferedReader().use{it.readText()}).getJSONArray("pages")
            MangaDocument.open(ctx,listOf(Uri.parse("sample://$lang"))).use{book->
                assertEquals(13,book.count)
                assertEquals(book.count,pages.length())
                for(i in 0 until book.count){
                    val bitmap=book.page(i)
                    val ref=pages.getJSONObject(i)
                    assertEquals(ref.getInt("width"),bitmap.width)
                    assertEquals(ref.getInt("height"),bitmap.height)
                    bitmap.recycle()
                    val regions=ref.getJSONArray("regions")
                    if(i==0)assertEquals(1,regions.length())
                    if(lang=="en" && i==1)assertEquals(7,regions.length())
                    for(r in 0 until regions.length()){
                        val b=regions.getJSONObject(r).getJSONArray("bounds")
                        for(coordinate in 0..3)assertTrue(b.getDouble(coordinate) in 0.0..1.0)
                        assertTrue(b.getDouble(0)<b.getDouble(2) && b.getDouble(1)<b.getDouble(3))
                    }
                }
            }
        }
    }

    @Test fun overlayCoordinatesExcludeNavigationBarScaling(){
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            // The emulator captures 720x1280, but permits overlays only in 720x1232.
            val block=TranslationBlock("station","역",Rect(30,1040,230,1080))
            val overlay=ResultOverlayView(ctx,720,1280).apply {
                blocks=listOf(block)
                imageWidth=720
                imageHeight=1280
            }
            val bitmap=Bitmap.createBitmap(720,1232,Bitmap.Config.ARGB_8888)
            try {
                overlay.layout(0,0,720,1232)
                overlay.draw(Canvas(bitmap))
                assertEquals(block,overlay.blockAt(100f,1078f))
                assertNull(overlay.blockAt(100f,1010f))
            } finally { bitmap.recycle() }
        }
    }

    @Test fun realOcrToKorean() = withIsolatedSettings { isolated, local ->
        val prefs=ctx.getSharedPreferences("settings",0)
        assumeTrue(prefs.getBoolean("modelConsent",false))
        local.edit().putBoolean("modelConsent",true).putBoolean("wifiOnly",true).apply()
        val bitmap=Bitmap.createBitmap(1100,240,Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply{
            drawColor(Color.WHITE)
            drawText("Where is the train station?",40f,140f,Paint(Paint.ANTI_ALIAS_FLAG).apply{color=Color.BLACK;textSize=66f})
        }
        val done=CountDownLatch(1)
        var result:List<TranslationBlock>?=null
        var error:String?=null
        val engine=TranslationEngine(isolated)
        try{
            engine.recognize(bitmap,"latin","en","ko",{result=it;done.countDown()},{error=it;done.countDown()})
            assertTrue(done.await(200,TimeUnit.SECONDS))
            assertNull(error)
            val block=requireNotNull(result).first()
            android.util.Log.i("TranslatorQA",block.original+" => "+block.translated)
            assertTrue(block.original.contains("train"))
            assertTrue(block.translated.contains("역") && block.translated.contains("어디"))
        }finally{engine.close()}
    }
}
