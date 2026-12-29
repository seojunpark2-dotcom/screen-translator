package com.seojun.screentranslator

import android.graphics.Rect
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class DialogueTranslationTest {
    @Test fun sharedOcrLineIsSpokenOnceButAdjacentOrRepeatedCaptionsRemainSeparate() {
        val first = "/IT COMES\nWITH" to Rect(33, 1309, 166, 1363)
        val second = "WITH\nEARS?" to Rect(72, 1344, 140, 1396)
        val merged = mergeCaptionRows(listOf(first, second), true).single()
        assertTrue(mergeCaptionRows(listOf(first, second), false).single().first.startsWith("/"))
        assertEquals(Rect(33, 1309, 166, 1396), merged.second)
        assertEquals("It comes with ears?", AiOptions(manga=true).caption(merged.first, "en"))
        assertEquals(Rect(33, 1309, 166, 1363), first.second)
        val below = second.first to Rect(72, 1367, 140, 1419)
        val beside = second.first to Rect(180, 1344, 248, 1396)
        for (other in listOf(below, beside, "MORE\nEARS?" to second.second)) {
            assertEquals(listOf(first, other), mergeCaptionRows(listOf(first, other), true))
        }
    }

    @Test fun installedGemmaUsesTheSceneWhenChatAndHonorificsAreBothEnabled() {
        val runner = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val model = ModelStore.selected(runner.targetContext)
        org.junit.Assume.assumeTrue(model?.name?.startsWith("gemma-4-") == true)
        withIsolatedSettings { ctx, prefs ->
            prefs.edit().putString("modelId", requireNotNull(model).name)
                .putBoolean("modelConsent", false).putBoolean("aiHonorifics", true)
                .putBoolean("aiNatural", true).putInt("aiStyle", 0).putInt("aiVoice", 0).apply()
            TranslationEngine(ctx).use { engine ->
                fun translate(vararg lines: String): String {
                    val result = engine.page(*lines).last()
                    runner.sendStatus(2, android.os.Bundle().apply {
                        putString("stream", "\n" + lines.joinToString(" / ") + " => " + result + "\n")
                    })
                    assertTrue(result.any { it in '가'..'힣' })
                    assertFalse(result.contains("Untrusted context") || result.contains(" | "))
                    return result
                }
                val yes = translate("Do you want to grab coffee?", "I'm down.")
                val mood = translate("Do you feel depressed?", "I'm down.")
                assertNotEquals(yes, mood)
                assertFalse("우울" in yes)
                assertTrue(listOf("우울","기분","울적","가라앉","침울","다운").any { it in mood })
                translate("THE LAST PUDDING","A RAINY AFTERNOON","LAST ONE IN STOCK!","MINE,\nAFTER\nDINNER.")
                translate("You believed me?", "I was just pulling your leg.")
                val observed = translate("LAST ONE IN STOCK!", "MINE, AFTER DINNER.", "I'M HOME...", "YOU LOOK\nNERVOUS.")
                assertTrue(observed, "긴장" in observed && "보" in observed && "풀" !in observed && '?' !in observed)
                val tired = translate("Long day?", "You seem tired.")
                assertTrue(tired, "피곤" in tired && "보" in tired && '?' !in tired)
            }
        }
    }

    private val coffee = "How is your coffee?"
    private val weather = "How is the weather?"
    private val reply = "It's cold."

    private fun <T : Any> await(start: ((T) -> Unit, (String) -> Unit) -> Unit): T {
        val done = CountDownLatch(1)
        var result: T? = null
        var failure: String? = null
        start({ result = it; done.countDown() }, { failure = it; done.countDown() })
        assertTrue("Translation timed out", done.await(120, TimeUnit.SECONDS))
        assertNull(failure)
        return checkNotNull(result)
    }

    private fun TranslationEngine.page(vararg lines: String): List<String> {
        val rows = lines.mapIndexed { index, text ->
            val y = 100 + index * 80
            TranslationBlock(text, "", Rect(40, y, 640, y + 60))
        }
        val result = await<List<TranslationBlock>> { done, failed ->
            translateRegions(rows, "en", "ko", done, failed)
        }
        assertEquals(rows.map { it.original to it.bounds }, result.map { it.original to it.bounds })
        return result.map { it.translated }
    }

    @Test fun sameReplyUsesItsOwnPageAndVoiceWithoutLeakingIntoStandaloneTranslation() =
        withIsolatedSettings { ctx, prefs ->
            prefs.edit().putString("modelId", "gemma-4-E2B-it.litertlm")
                .putInt("aiStyle", 0).putInt("aiVoice", 0).putBoolean("mangaMode", false).apply()
            val calls = mutableListOf<Pair<String, String>>()
            TranslationEngine(ctx) { task, body, _ ->
                calls.add(task to body)
                when (body) {
                    coffee -> "커피 어때?"
                    weather -> "날씨 어때?"
                    reply -> when {
                        coffee in task -> "식었어."
                        weather in task -> if ("존댓말" in task) "추워요." else "추워."
                        else -> "차가워."
                    }
                    else -> error("Unexpected translation input: $body")
                }
            }.use { engine ->
                val first = engine.page(coffee, reply)
                assertEquals(listOf("커피 어때?", "식었어."), first)
                assertEquals(listOf(coffee, reply), calls.map { it.second })
                assertTrue(coffee in calls.last().first)
                assertEquals(first, engine.page(coffee, reply))
                assertEquals(2, calls.size)

                assertEquals(listOf("날씨 어때?", "추워."), engine.page(weather, reply))
                assertEquals(listOf(coffee, reply, weather, reply), calls.map { it.second })
                assertTrue(weather in calls.last().first)
                assertFalse(coffee in calls.last().first)

                prefs.edit().putInt("aiVoice", 1).apply()
                assertEquals("추워요.", engine.page(weather, reply).last())
                assertEquals(3, calls.count { it.second == reply })
                assertTrue("존댓말" in calls.last().first && weather in calls.last().first)

                val single = await<String> { done, failed ->
                    engine.translate(reply, "en", "ko", done, failed)
                }
                assertEquals("차가워.", single)
                assertEquals(4, calls.count { it.second == reply })
                assertFalse(coffee in calls.last().first || weather in calls.last().first)
            }
        }

    @Test fun skippedTextKeepsLineBreaksAndPointTranslationCanUseNearbyText() =
        withIsolatedSettings { ctx, prefs ->
            prefs.edit().putString("modelId", "gemma-4-E2B-it.litertlm").apply()
            val calls = mutableListOf<String>()
            TranslationEngine(ctx) { task, _, _ -> calls.add(task); "식었어." }.use { engine ->
                val numbers = "123\n456"
                assertEquals(numbers, engine.page(numbers).single())
                val first = TranslationBlock(coffee, "", Rect(0, 0, 100, 20))
                val line = TranslationBlock("It's\ncold.", "", Rect(0, 40, 100, 60))
                fun point(target: String) = await<String> { done, failed ->
                    engine.translatePoint(line, listOf(line, first), "en", target, done, failed)
                }
                assertEquals(line.original, point("en"))
                assertTrue(calls.isEmpty())
                assertEquals("식었어.", point("ko"))
                assertTrue(coffee in calls.single())
                await<String> { done, failed ->
                    engine.translatePoint(line, emptyList(), "en", "ko", done, failed)
                }
                assertEquals(2, calls.size)
                assertFalse(coffee in calls.last())
            }
        }

    @Test fun translateGemmaKeepsOnlyTheCurrentSentence() = withIsolatedSettings { ctx, prefs ->
        val model = ModelStore.models.first { ModelInput.isTranslateGemma(it.filename) }
        prefs.edit().putString("modelId", model.filename).apply()
        val calls = mutableListOf<Pair<String, String>>()
        TranslationEngine(ctx) { task, body, _ ->
            calls.add(task to body)
            if (body == reply) "차가워." else "질문"
        }.use { engine ->
            assertEquals("차가워.", engine.page(coffee, reply).last())
            assertEquals("차가워.", engine.page(weather, reply).last())
            assertEquals(listOf(coffee, reply, weather), calls.map { it.second })
            assertTrue(calls.none { (task, _) -> coffee in task || weather in task || reply in task })
        }
    }

    @Test fun dialoguePreservesUserTermsAndInvalidatesAnEditedGlossary() = withIsolatedSettings { ctx, prefs ->
        prefs.edit().putString("modelId", "gemma-4-E2B-it.litertlm")
            .putString("glossary", """{"Mina":"미나"}""").apply()
        val inputs = mutableListOf<String>()
        TranslationEngine(ctx) { _, body, _ ->
            inputs.add(body)
            if (body == "wait for me!") "기다려!" else "누구야?"
        }.use { engine ->
            fun page() = engine.page("Who is there?", "Mina wait for me!")
            assertEquals(listOf("누구야?", "미나 기다려!"), page())
            prefs.edit().putString("glossary", """{"Mina":"민아"}""").apply()
            assertEquals(listOf("누구야?", "민아 기다려!"), page())
            assertEquals(listOf("Who is there?", "wait for me!", "Who is there?", "wait for me!"), inputs)
        }
    }
}
