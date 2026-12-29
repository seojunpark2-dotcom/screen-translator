package com.seojun.screentranslator

import android.graphics.Rect
import org.junit.Assert.*
import org.junit.Test

class MangaContextTest {
    @Test fun ellipticalReplyKeepsItsObjectAndSkipsTheNextSpeakersEntrance() {
        val options = AiOptions(manga=true)
        val lines = listOf("THE LAST PUDDING","A RAINY AFTERNOON","LAST ONE IN STOCK!",
            "MINE, AFTER DINNER.","I'M HOME...","YOU LOOK NERVOUS.")
        val task = options.task("en","ko")
        fun request(index:Int) = MangaContext.dialogueRequest(
            MangaContext.Request("Neighboring lines",lines[index]),task,lines,index,options,"en","ko")
        val reply = request(3)
        assertEquals("It's mine, AFTER DINNER.",reply.user)
        assertTrue(reply.system.contains("THE LAST PUDDING"))
        assertFalse(reply.system.contains("I'M HOME"))
        assertEquals("Neighboring lines",request(4).system)
        assertEquals(OBSERVATION_TASK,request(5).system)
        assertEquals("You look nervous.",request(5).user)
    }

    private val bubbles = listOf(
        TranslationBlock("Look!", "기존1", Rect(260, 10, 340, 60)),
        TranslationBlock("What?", "기존2", Rect(40, 20, 190, 70)),
        TranslationBlock("A bird.", "기존3", Rect(85, 90, 210, 120))
    )

    @Test fun onlyCurrentLineChangesAndKeepsItsBox() {
        val requests = mutableListOf<MangaContext.Request>()
        val translated = listOf("봐!", "뭐?", "새야.")
        val page = MangaContext.translate(bubbles, "Translate to Korean.") { i, request ->
            requests.add(request)
            translated[i]
        }
        assertNull(page.error)
        assertEquals(0, page.kept)
        assertEquals(listOf("Look!", "What?", "A bird."), requests.map { it.user })
        assertTrue(requests.all { it.system.startsWith("Translate to Korean.") })
        assertTrue(requests[0].system.contains("What?"))
        assertFalse(requests[0].system.contains("A bird."))
        assertTrue(requests[1].system.contains("Look!"))
        assertTrue(requests[1].system.contains("A bird."))
        assertTrue(requests[2].system.contains("What?"))
        assertFalse(requests[2].system.contains("Look!"))
        assertEquals(translated, page.blocks.map { it.translated })
        assertEquals(bubbles.map { it.original }, page.blocks.map { it.original })
        assertEquals(listOf(Rect(260,10,340,60), Rect(40,20,190,70), Rect(85,90,210,120)),
            page.blocks.map { it.bounds })
    }

    @Test fun failureOnSecondLinePreservesEntirePreviousPage() {
        val calls = mutableListOf<Int>()
        val page = MangaContext.translate(bubbles, "Translate to Korean.") { i, _ ->
            calls.add(i)
            if (i == 1) error("inference failed")
            "새 번역"
        }
        assertEquals("inference failed", page.error)
        assertEquals(listOf(0,1), calls)
        assertSame(bubbles, page.blocks)
        assertEquals(listOf("기존1","기존2","기존3"), page.blocks.map { it.translated })
    }

    @Test fun adjacentRainyCaptionAndMultipleBubblesNeverReplaceTheCurrentLine() {
        val source = listOf("THE LAST PUDDING", "A RAINY AFTERNOON", "LAST ONE IN STOCK!",
            "MINE, AFTER DINNER.", "I'M HOME...", "YOU LOOK NERVOUS.", "GOT A MINUTE?")
        val before = listOf("마지막 푸딩", "비 오는 오후", "마지막 재고야!", "나, 저녁 먹고.",
            "나 집에 왔어...", "너 긴장했어.", "잠깐 시간 있어?")
        val generated = listOf("비오는 오후!", "비 오는 오후야", "마지막 재고야!", "나, 저녁 먹고.",
            "나, 저녁 먹고.\n너 긴장했어.\n나 집에 왔어...", "너 긴장했나?", "시간 좀 있어?")
        val page = source.mapIndexed { i, text ->
            TranslationBlock(text, before[i], Rect(0, i*20, 120, i*20+19))
        }
        val result = MangaContext.translate(page, "Translate into Korean.") { i, request ->
            assertEquals(source[i], request.user)
            generated[i]
        }
        assertNull(result.error)
        assertEquals(2, result.kept)
        assertEquals(page[0], result.blocks[0])
        assertEquals(page[4], result.blocks[4])
        for (i in listOf(1,2,3,5,6)) assertEquals(page[i].copy(translated=generated[i]), result.blocks[i])
    }

    @Test fun identicalNewAnswersForDifferentNeighborsAreSuspectButRepeatedSpeechIsValid() {
        val result = MangaContext.translate(bubbles, "Translate.") { i, _ ->
            if (i == 0) "저기!" else "저 새야!"
        }
        assertNull(result.error)
        assertEquals(listOf("저기!", "기존2", "기존3"), result.blocks.map { it.translated })
        val repeated = listOf(bubbles[0], bubbles[1].copy(original="Look!"))
        val valid = MangaContext.translate(repeated, "Translate.") { _, _ -> "봐!" }
        assertEquals(0, valid.kept)
        assertEquals(listOf("봐!", "봐!"), valid.blocks.map { it.translated })
    }
}
