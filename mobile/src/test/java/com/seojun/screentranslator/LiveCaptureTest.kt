package com.seojun.screentranslator

import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class LiveCaptureTest {
    private fun sample(shade:Int = 0, shifted:Int = 0, bars:Boolean = false, extra:Boolean = false): ScreenSample {
        val w=720
        val h=1280
        val data=ByteBuffer.allocate((w+8)*4*h)
        for(y in 0 until h){
            if(extra && y in 600..640)for(x in 200..400)data.putInt((y*(w+8)+x)*4,-1)
            if(bars && (y < 30 || y >= 1260)){
                for(x in 0 until w)data.putInt((y*(w+8)+x)*4,-1)
            }
            if(y in 600..640)for(x in 200+shifted..400+shifted)
                data.putInt((y*(w+8)+x)*4,shade)
        }
        return ScreenSample.read(data,w,h,(w+8)*4)
    }

    @Test fun sameContentAndSystemClockDoNotRunOcrAgain() {
        val clean=sample()
        assertFalse(clean.changed(sample()))
        assertFalse(clean.changed(sample(bars=true)))
        assertFalse(clean.changed(sample(0x03030300)))
    }
    @Test fun textMovementAndContentBehindTranslucentOverlayAreVisible(){
        val text=sample(-1)
        assertTrue(text.changed(sample(-1,24)))
        assertTrue(sample().changed(sample(0x20202000)))
        assertTrue(text.changed(sample()))
    }
    @Test fun ownResultsDoNotStartAnOcrLoop(){
        val clean=sample()
        val watch=ScreenWatch(clean)
        val drawn=sample(-1)
        assertFalse(watch.changed(clean,100))
        watch.present(200)
        assertFalse(watch.changed(clean,207))
        assertFalse(watch.changed(drawn,235,listOf(PixelRegion(198,596,405,645))))
        assertFalse(watch.changed(drawn,1500))
        assertTrue(watch.changed(sample(-1,52),1900))
    }
    @Test fun separateBubbleAndResultDrawsAreBothIgnored(){
        val watch=ScreenWatch(sample())
        val button=PixelRegion(195,590,405,653)
        val rectangles=listOf(PixelRegion(405,590,615,653))
        watch.presentBubble(0)
        watch.present(120)
        assertFalse(watch.changed(sample(-1),140,rectangles,button))
        assertFalse(watch.changed(sample(-1,210,extra=true),280,rectangles,button))
        assertTrue(watch.changed(sample(-1),290,rectangles,button))
    }
    @Test fun adjacentPartialAndFinalDrawsAreNotPageChanges(){
        val watch=ScreenWatch(sample())
        val rows=listOf(PixelRegion(195,590,405,653),PixelRegion(405,590,615,653))
        watch.present(100,0,1)
        watch.present(140,1,2)
        assertFalse(watch.changed(sample(-1),170,rows))
        assertFalse(watch.changed(sample(-1,210,extra=true),240,rows))
        assertTrue(watch.changed(sample(-1,210),275,rows))
    }

    @Test fun whiteLabelsCanAppearInReverseOrder(){
        val watch=ScreenWatch(sample())
        val boxes=listOf(PixelRegion(195,590,405,653),PixelRegion(405,590,615,653))
        watch.present(100,0,2)
        assertFalse(watch.changed(sample(-1,210),140,boxes))
        assertFalse(watch.changed(sample(-1,210,extra=true),195,boxes))
        assertTrue(watch.changed(sample(-1),230,boxes))
    }

    @Test fun sharedPaddingDoesNotCountAsBothLabelsAppearing(){
        val watch=ScreenWatch(sample())
        val boxes=listOf(PixelRegion(195,590,438,653),PixelRegion(398,590,615,653))
        watch.present(100,0,2)
        assertFalse(watch.changed(sample(-1,210),140,boxes))
        assertFalse(watch.changed(sample(-1,210,extra=true),195,boxes))
        assertTrue(watch.changed(sample(-1),230,boxes))
    }

    @Test fun aNewRowDoesNotHideAChangeInAnEarlierTranslation(){
        val watch=ScreenWatch(sample())
        val rows=listOf(PixelRegion(195,590,405,653),PixelRegion(405,590,615,653))
        watch.present(100,0,1)
        assertFalse(watch.changed(sample(-1),170,rows.take(1)))
        watch.present(250,1,2)
        assertTrue(watch.changed(sample(-1,210),270,rows))
    }

    @Test fun secondChangeInsideSameResultIsNotHidden(){
        val watch=ScreenWatch(sample())
        val box=listOf(PixelRegion(190,580,430,660))
        watch.present(100)
        assertFalse(watch.changed(sample(-1),125,box))
        assertTrue(watch.changed(sample(0x50505000),270,box))
    }
    @Test fun lateFirstFrameCannotConsumeTheRetry(){
        val retry=FrameRecovery()
        retry.begin()
        val old=checkNotNull(retry.arm())
        assertEquals(1100L,old.timeoutMs)
        assertEquals(FrameRecovery.Outcome.RETRY,retry.missed(true))
        val fresh=checkNotNull(retry.arm())
        assertFalse(retry.accept(old))
        assertTrue(retry.accept(fresh))
        assertFalse(retry.accept(fresh))
        assertNull(retry.arm())
    }
    @Test fun retryBudgetWaitsOnlyInContinuousMode(){
        for(live in listOf(true,false)){
            val retry=FrameRecovery()
            retry.begin()
            repeat(2){
                assertNotNull(retry.arm())
                assertEquals(FrameRecovery.Outcome.RETRY,retry.missed(live))
            }
            assertNotNull(retry.arm())
            val expected=if(live)FrameRecovery.Outcome.WAIT_FOR_SCREEN else FrameRecovery.Outcome.FAIL
            assertEquals(expected,retry.missed(live))
            assertNull(retry.arm())
        }
    }
    @Test fun pauseCancelsPendingAndScheduledRetries(){
        val retry=FrameRecovery()
        retry.begin()
        val frame=checkNotNull(retry.arm())
        retry.cancel()
        assertFalse(retry.accept(frame))
        retry.begin()
        assertNotNull(retry.arm())
        assertEquals(FrameRecovery.Outcome.RETRY,retry.missed(true))
        retry.cancel()
        assertNull(retry.arm())
    }
    @Test fun realChangeDuringOverlayDrawIsNotSwallowed(){
        val watch=ScreenWatch(sample())
        watch.present(50)
        assertTrue(watch.changed(sample(-1),95,listOf(PixelRegion(0,0,100,100))))
    }
    @Test fun noOverlayFrameDoesNotSwallowNextPage(){
        val watch=ScreenWatch(sample())
        watch.present(100)
        assertTrue(watch.changed(sample(-1),1200))
    }
    @Test fun changeDuringRecognitionIsNotIgnored(){
        val watch=ScreenWatch(sample())
        assertTrue(watch.changed(sample(-1),10))
    }
    @Test fun shortLastRowPaddingIsNotRequired(){
        val data=ByteBuffer.wrap(byteArrayOf(1,2,3,4,5,6,7,8,0,0,0,0,9,10,11,12,13,14,15,16))
        val packed=packedRgba(data,2,2,12)
        val bytes=ByteArray(packed.remaining())
        packed.get(bytes)
        assertArrayEquals(ByteArray(16){(it+1).toByte()},bytes)
        assertEquals(0,data.position())
    }
    @Test(expected=IllegalArgumentException::class)
    fun truncatedPixelDataIsRejected(){packedRgba(ByteBuffer.allocate(19),2,2,12)}

    @Test fun coalesceScrollAndBoundDelay(){
        val refresh=RefreshDelay()
        assertEquals(320L,refresh.next(1000))
        assertEquals(320L,refresh.next(1250))
        assertEquals(100L,refresh.next(2100))
        assertEquals(0L,refresh.next(2300))
        refresh.reset()
        assertEquals(320L,refresh.next(2400))
    }
}
