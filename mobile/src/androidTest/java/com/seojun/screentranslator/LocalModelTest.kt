package com.seojun.screentranslator

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Runs only after a model is installed through the product UI. Never downloads or changes user data. */
class LocalModelTest {
    @Test fun translateOnDeviceAndChangeRegisterWithoutNetworkOrLanguagePacks() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val model = ModelStore.selected(instrumentation.targetContext)
        assumeTrue("Install and select an AI model first", model != null)
        val supportsStyle = !ModelInput.isTranslateGemma(model?.name)
        withIsolatedSettings { ctx, prefs ->
            prefs.edit().putString("modelId",requireNotNull(model).name)
                .putBoolean("modelConsent",false).putBoolean("mangaMode",true).apply()
            val engine = TranslationEngine(ctx)
            fun measure(label: String, run: ((String)->Unit, (String)->Unit) -> Unit): String {
                val done = CountDownLatch(1)
                var output = ""
                var error: String? = null
                val start = SystemClock.elapsedRealtime()
                run({ output=it;done.countDown() }, { error=it;done.countDown() })
                assertTrue("Timeout in $label", done.await(170,TimeUnit.SECONDS))
                assertNull(error)
                val duration = SystemClock.elapsedRealtime()-start
                instrumentation.sendStatus(2, android.os.Bundle().apply{
                    putString("stream","\n$label ${duration}ms  $output\n")
                })
                assertTrue("Expected Korean translation, got $output",output.any { it in '가'..'힣' })
                assertFalse(output.contains("<think>"))
                return output
            }
            val message = "Please send me the file when you get home."
            try {
                val initial = engine.signature()
                val casual = measure("chat") { ok, fail -> engine.translate(message,"en","ko",ok,fail) }
                assertEquals(casual,measure("repeat") { ok, fail -> engine.translate(message,"en","ko",ok,fail) })
                prefs.edit().putInt("aiStyle",2).putInt("aiVoice",1).apply()
                assertNotEquals(initial,engine.signature())
                val formal = measure("business") { ok, fail -> engine.translate(message,"en","ko",ok,fail) }
                if (supportsStyle) assertNotEquals("Changing register must affect the translation",casual,formal)
                assertTrue("Lost the file in: $formal","파일" in formal)
                prefs.edit().putInt("aiStyle",0).putInt("aiVoice",0).apply()
                val corrected = measure("correction") { ok, fail -> engine.translate("I forgto my umbrela at the ofice.", "en","ko",ok,fail) }
                val grammar = measure("grammar") { ok, fail -> engine.translate("Yesterday to school I go with my friend.", "en","ko",ok,fail) }
                assertTrue("Lost time, destination or companion: $grammar", listOf("어제","학교","친구").all { it in grammar })
                val comic = measure("comic") { ok, fail -> engine.translate("早く！電車が来るよ！", "ja","ko",ok,fail) }
                assertTrue("Lost the train: $comic",listOf("기차","전철","열차","전동차").any { it in comic })
                val warningText = "I told you not to open the door!"
                val negative = measure("negation") { ok, fail -> engine.translate(warningText, "en","ko",ok,fail) }
                val number = measure("number") { ok, fail -> engine.translate("The last train leaves at 10:25, not 10:15.", "en","ko",ok,fail) }
                val pudding = measure("manga") { ok, fail -> engine.translate("そのプリン、晩ご飯のあとに食べるつもりだったのに！","ja","ko",ok,fail) }
                measure("idiom") { ok, fail -> engine.translate("I was just pulling your leg.", "en","ko",ok,fail) }
                prefs.edit().putBoolean("aiHonorifics",true).putInt("aiStyle",3).apply()
                val senior = measure("honorific") { ok, fail -> engine.translate("田中先輩、ちょっと待ってください！", "ja", "ko",ok,fail) }
                prefs.edit().putString("aiCustom","Translate the name Luna as 루나님.").apply()
                val custom = measure("custom") { ok, fail -> engine.translate("Luna, where are you going?", "en","ko",ok,fail) }
                prefs.edit().putBoolean("aiHonorifics",false).putInt("aiStyle",0).remove("aiCustom").apply()
                assertTrue("Lost the negation: $negative", "문" in negative && listOf("말","않","안","마").any { it in negative })
                assertTrue("Lost a train time: $number", "25" in number && "15" in number)
                assertTrue("Lost the dessert: $pudding", "푸딩" in pudding)
                if (supportsStyle) {
                    assertTrue("Lost the honorific: $senior", "선배" in senior)
                    assertTrue("Did not apply name preference: $custom", "루나님" in custom)
                }
                val bitmap=Bitmap.createBitmap(1200,220,Bitmap.Config.ARGB_8888)
                try {
                    Canvas(bitmap).apply {
                        drawColor(Color.WHITE)
                        drawText("Where is the train station?",36f,128f,Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color=Color.BLACK; textSize=72f
                        })
                    }
                    val station = measure("OCR") { ok, fail ->
                        engine.recognize(bitmap,"latin","en","ko",{ list ->
                            ok(list.joinToString(" ") { it.translated })
                        }, fail)
                    }
                    assertTrue("Lost the station in: $station", "역" in station && "어디" in station)
                    if (supportsStyle) assertTrue("Lost the umbrella in: $corrected", "우산" in corrected)
                    assertTrue("Lost the file in: $casual", "파일" in casual)
                } finally { bitmap.recycle() }
            } finally { engine.close() }
        }
    }
}
