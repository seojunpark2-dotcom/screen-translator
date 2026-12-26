package com.seojun.screentranslator

import android.graphics.*
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class OverlayScanTest {
    @Test fun chosenCopyAndAllCopyUseDifferentText() {
        val runner=InstrumentationRegistry.getInstrumentation()
        runner.runOnMainSync {
            val results=mutableListOf<String>()
            val tools=FloatingTools(runner.targetContext,listOf(
                TranslationBlock("first","",Rect(20,50,200,110)),
                TranslationBlock("second","",Rect(20,150,240,205))
            ),720,1280,720,1280,FloatingTools.Mode.COPY,{},{results.add(it)},{},{},{_,_->})
            val spec=android.view.View.MeasureSpec.EXACTLY
            tools.measure(android.view.View.MeasureSpec.makeMeasureSpec(720,spec),android.view.View.MeasureSpec.makeMeasureSpec(1232,spec))
            tools.layout(0,0,720,1232)
            val canvas=Bitmap.createBitmap(720,1232,Bitmap.Config.ARGB_8888)
            tools.draw(Canvas(canvas));canvas.recycle()
            fun click(label:String){
                val hits=ArrayList<android.view.View>()
                tools.findViewsWithText(hits,label,android.view.View.FIND_VIEWS_WITH_TEXT)
                val button=hits.filterIsInstance<android.widget.TextView>().single{it.text.toString()==label}
                assertTrue(button.performClick())
            }
            val event=android.view.MotionEvent.obtain(0,5,android.view.MotionEvent.ACTION_UP,80f,170f,0)
            tools.getChildAt(0).dispatchTouchEvent(event);event.recycle()
            click("복사");click("전체 복사")
            assertEquals(listOf("second","first\nsecond"),results)
        }
    }
    @Test fun copyKeepsSameLanguageAndWordPositions() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val bitmap=Bitmap.createBitmap(930,210,Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            drawColor(Color.WHITE)
            drawText("Take the train today",50f,120f,Paint(Paint.ANTI_ALIAS_FLAG).apply{color=Color.BLACK;textSize=70f})
        }
        val engine=TranslationEngine(context)
        try {
            for(wordMode in listOf(false,true)){
                val latch=CountDownLatch(1)
                var blocks=listOf<TranslationBlock>()
                var error:String?=null
                engine.scan(bitmap,"latin",wordMode,{ blocks=it;latch.countDown() },{error=it;latch.countDown()})
                assertTrue(latch.await(60,TimeUnit.SECONDS))
                assertNull(error)
                assertTrue(blocks.all{it.translated.isEmpty() && it.bounds.width()>0})
                if(wordMode) assertTrue(blocks.any{it.original=="train" && it.bounds.left>220})
                else assertTrue(blocks.any{it.original.contains("the train")})
            }
        }finally{engine.close()}
    }
}
