package com.seojun.screentranslator

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.*
import org.junit.Test

class TranslationRequestTest {
    @Test fun translateGemmaAutoSourceLeavesNumbersAndSymbolsAlone() = withIsolatedSettings { ctx, prefs ->
        val model = ModelStore.models.first { ModelInput.isTranslateGemma(it.filename) }
        prefs.edit().putString("modelId", model.filename).apply()
        val engine = TranslationEngine(ctx) { _, _, _ -> "unexpected" }
        try {
            val completed = CountDownLatch(1)
            var output = ""
            engine.translate("123 !?","auto","ko",{output=it;completed.countDown()},{completed.countDown()})
            assertTrue(completed.await(5,TimeUnit.SECONDS))
            assertEquals("123 !?", output)
        } finally { engine.close() }
    }

    @Test fun overlappingLabelsUseHangulForKoreanOutputOnly() {
        val rect = android.graphics.Rect(0, 0, 440, 66)
        val labels = listOf("Al 2| EAP 999" to rect, "AI 문체 번역" to rect)
        assertEquals("AI 문체 번역",ocrCandidates(labels,true).single().first)
        assertEquals("Al 2| EAP 999",ocrCandidates(labels,false).single().first)
    }

    @Test fun instructionsAndCacheFollowEveryChange() = withIsolatedSettings { ctx, prefs ->
        val requests = ArrayList<String>()
        prefs.edit().putString("modelId","isolated").apply()
        val engine = TranslationEngine(ctx) { task, _, _ ->
            requests.add(task)
            "번역 " + requests.size
        }
        try {
            fun translate(): String {
                val done = CountDownLatch(1)
                var result = ""
                engine.translate("Can I see it?","en","ko",{result=it; done.countDown()},{done.countDown()})
                assertTrue(done.await(5,TimeUnit.SECONDS))
                return result
            }
            assertEquals("번역 1",translate())
            assertEquals("번역 1",translate())
            assertEquals(1,requests.size)
            assertTrue(requests.single().contains("반말"))
            prefs.edit().putInt("aiVoice",1).putInt("aiStyle",2).putBoolean("aiSpelling",false)
                .putBoolean("aiNatural",false).putBoolean("aiGrammar",false).putString("aiCustom","Preserve nicknames").apply()
            assertEquals("번역 2",translate())
            assertTrue("존댓말" in requests.last() && "business" in requests.last() && "Preserve nicknames" in requests.last())
            assertTrue(listOf("spelling","grammar","fluent","반말").none { it in requests.last() })
            prefs.edit().putString("modelRevision","updated").apply()
            assertEquals("번역 3",translate())
            val runner = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
            val failed = com.google.android.gms.tasks.TaskCompletionSource<Unit>()
            failed.task.trackPacks(prefs)
            failed.setException(IllegalStateException("unavailable"))
            runner.waitForIdleSync()
            assertEquals("번역 3",translate())
            val installed = com.google.android.gms.tasks.TaskCompletionSource<Unit>()
            installed.task.trackPacks(prefs)
            installed.setResult(Unit)
            runner.waitForIdleSync()
            assertEquals("번역 4",translate())
            languagePacksChanged(prefs)
            assertEquals("번역 5",translate())
        } finally { engine.close() }
    }

    @Test fun cancelledOrObsoleteRequestsNeverPublishOrPoisonCache() = withIsolatedSettings { ctx, prefs ->
        prefs.edit().putString("modelId","isolated").apply()
        for (cancel in listOf(true,false)) {
            val entered = CountDownLatch(1)
            val resume = CountDownLatch(1)
            val oldDelivered = AtomicBoolean()
            val next = CountDownLatch(1)
            val failed = CountDownLatch(1)
            var calls = 0
            val engine = TranslationEngine(ctx) { _,_,_ ->
                calls++
                entered.countDown()
                check(resume.await(5,TimeUnit.SECONDS))
                if(calls == 1) "old" else "new"
            }
            try {
                engine.translate("Message","en","ko",{oldDelivered.set(true)},{failed.countDown()})
                assertTrue(entered.await(5,TimeUnit.SECONDS))
                if(cancel) engine.cancelPending() else prefs.edit().putBoolean("aiGrammar",false).apply()
                resume.countDown()
                if(!cancel) assertTrue(failed.await(5,TimeUnit.SECONDS))
                prefs.edit().putBoolean("aiGrammar",true).apply()
                engine.translate("Message","en","ko",{if(it=="new")next.countDown()},{})
                assertTrue(next.await(5,TimeUnit.SECONDS))
                assertFalse(oldDelivered.get())
                assertEquals(2,calls)
            } finally { resume.countDown();engine.close() }
        }
    }
}
