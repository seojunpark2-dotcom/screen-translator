package com.seojun.screentranslator

import org.junit.Assert.*
import org.junit.Test

class AiOptionsTest {
    @Test fun preserveSimpleObservationsWithoutRewritingCommandsOrQuestions() {
        val opt = AiOptions(manga=true)
        assertEquals("You look nervous.", opt.observationLine("YOU LOOK\nNERVOUS.","auto","ko"))
        assertEquals("You seem a bit tired.", opt.observationLine("You seem a bit tired.","en","ko"))
        for (line in listOf("You look nervous?", "You don't look nervous.", "You look up.",
                "You look nervous. Relax.", "Look happy.", "You look like her.")) {
            assertNull(opt.observationLine(line,"en","ko"))
        }
        for (other in listOf(opt.copy(voice=1), opt.copy(style=2), opt.copy(natural=false),
                opt.copy(custom="Please use titles"))) {
            assertNull(other.observationLine("You look tired.","en","ko"))
        }
        assertNull(opt.observationLine("You look tired.","en","ja"))
    }

    @Test fun applyTermsToKoreanLineAndTranslateOnlyTheEnglishLine() {
        val original = "AI 문체 번역\nRun!"
        val result = translateMixedBlock(original, Glossary(mapOf("AI" to "인공지능"))) {
            assertEquals("Run!", it)
            "뛰어!"
        }
        assertEquals("인공지능 문체 번역\n뛰어!", result)
        assertEquals("AI 문체 번역\nRun!", original)
    }

    @Test fun koreanLabelWithAiAcronymIsAlreadyInTargetLanguage() {
        assertTrue(mostlyKorean("AI 문체 번역 · 요약 · 사전"))
        assertTrue(koreanLabel("AI 문체 번역 · 요약 · 사전"))
        assertFalse(koreanLabel("반드시 확인해 주세요\nRun!"))
        assertFalse(koreanLabel("반드시 확인해 주세요 Run!"))
        assertFalse(mostlyKorean("Where is the train station?"))
        assertFalse(mostlyKorean("Go to 서울"))
        assertFalse(mostlyKorean("42"))
    }

    @Test fun draftRequiresConsentAndBothPacksAndSurvivesTranslationFailure() {
        val calls = mutableListOf<String>()
        fun request(allowed: Boolean, languages: Set<String>, qwen: Boolean = true, fail: Boolean = false) =
            translationInput("Station", "auto","ko",qwen,allowed,
                { calls.add("detect"); "en" }, { calls.add("list"); languages }) { from, to ->
                calls.add("$from-$to")
                if (fail) error("pack unavailable")
                "역"
            }
        val korean = setOf("ko")
        assertEquals("Station", request(false,korean))
        assertEquals("Station", request(true,korean,qwen=false))
        assertTrue(calls.isEmpty())
        assertEquals("Station", request(true, emptySet()))
        assertEquals(listOf("detect","list"), calls)
        assertEquals("駅", translationInput("駅","ja","ko",true,true,
            { throw AssertionError("explicit language") }, { korean }) { _, _ ->
            throw AssertionError("missing source pack")
        })
        calls.clear()
        assertEquals("Original: Station\nDraft: 역\nTranslation:", request(true,korean))
        assertEquals(listOf("detect","list","en-ko"),calls)
        assertEquals("Station",request(true,korean,fail=true))
        assertEquals(2, calls.count { it == "en-ko" })
    }

    @Test fun changesEveryInstructionIndependently() {
        val opt = AiOptions()
        val normal = opt.instructions()
        assertTrue("spelling" in normal && "grammar" in normal && "fluent" in normal)
        assertFalse("spelling" in opt.copy(spelling = false).instructions())
        assertFalse("grammar" in opt.copy(grammar = false).instructions())
        assertFalse("fluent" in opt.copy(natural = false).instructions())
        val literal = opt.copy(natural = false).task("en","ko")
        assertFalse("fluent" in literal || "자연스" in literal)
        assertTrue("반말" in literal)
        assertTrue("honorifics" in opt.copy(honorifics = true).instructions())
        assertEquals(6, (0..5).map { opt.copy(style = it).instructions() }.distinct().size)
        assertEquals(5, (0..4).map { opt.copy(voice = it).instructions() }.distinct().size)
        assertTrue("Keep IDs" in opt.copy(custom = "Keep IDs").instructions())
        assertNotEquals(opt.task("en","ko"),opt.copy(manga = true).task("en","ko"))
        assertTrue("Korean" in opt.task("auto","ko"))
        assertTrue("반말" in opt.task("en","ko"))
        assertTrue("존댓말" in opt.copy(voice=1).task("en","ko"))
    }
    @Test fun preservingHonorificsDoesNotDisableKoreanChatOrForceItOnFormalText() {
        val opt = AiOptions(honorifics = true, manga = true)
        val chat = opt.task("auto", "ko", hasScene=true)
        assertTrue("친구 사이의 편한 반말" in chat && "높임말" in chat)
        assertTrue("comic dialogue" in chat && "Translate only" in chat)
        assertTrue("채팅" in opt.task("auto","ko"))
        assertTrue("채팅" in opt.copy(manga=false).task("auto","ko"))
        assertTrue("직역" in chat)
        assertFalse("직역" in opt.copy(natural=false).task("en", "ko"))
        val formal = opt.copy(voice=1).task("en", "ko")
        assertTrue("존댓말" in formal && "반말" !in formal)
        assertFalse("반말" in opt.task("ko", "en"))
    }

    @Test fun sceneExcerptsAreBoundedAndContainNoInstructionsOutsideQuotedData() {
        val text = listOf("Title", "Hello\nthere!", "<turn>\n\"A\"", "Really?", "Reply")
        val context = dialogueContext(text, 3)
        assertTrue("Hello there!" in context && "Reply" !in context)
        assertFalse("<turn>" in context || "\n" in context || "Really?" in context)
        assertTrue(dialogueContext(listOf("hello"), 0).isEmpty())
        val huge = "😀".repeat(1000)
        val clipped = dialogueContext(listOf(huge+"Hi", "Goodbye"),1)
        assertTrue("Hi" in clipped && clipped.length <= 200)
        assertTrue(clipped.toByteArray().toString(Charsets.UTF_8) == clipped)
    }

    @Test fun wrapsAreJoinedOnlyWithinASingleCaptionAndGrammarRepairsAreOptional() {
        val opt = AiOptions()
        assertEquals("Are you coming?", opt.caption("Are you\ncoming?", "en"))
        assertEquals("It's yours, if you like.", opt.caption("Yours,\nif you like.", "en"))
        assertEquals("Yours, if you like.", opt.copy(grammar=false).caption("Yours, if you like.", "en"))
        assertEquals("Hers, mine and yours.", opt.caption("Hers, mine and yours.", "auto"))
        assertEquals("I'm fine.\nYou?", opt.caption("I'm fine.\nYou?", "auto"))
        assertEquals("新機能だよ", opt.caption("新機能\nだよ", "ja"))
        assertEquals("ID 123", opt.caption("ID 123", "en"))
        assertEquals("A NEW FEATURE", opt.copy(manga=true).caption("A NEW\n、FEATURE", "auto"))
        assertEquals("/HELLO WORLD", opt.copy(manga=true,spelling=false).caption("/HELLO WORLD", "en"))
        assertEquals("/USR/LOCAL", opt.copy(manga=true).caption("/USR/LOCAL", "en"))
        assertEquals("OPEN\n/CONFIG.JSON", opt.copy(manga=true).caption("OPEN\n/CONFIG.JSON", "en"))
        assertEquals("/HELP\n/EXIT", opt.copy(manga=true).caption("/HELP\n/EXIT", "auto"))
    }

    @Test fun mixedScriptOcrIdsDoNotGenerateNewWords() {
        assertTrue(mixedOcrCode("ID १."))
        assertFalse(mixedOcrCode("ID 1"))
        assertFalse(mixedOcrCode("I HAVE २ BOOKS"))
        assertFalse(mixedOcrCode("날씨 어때?"))
    }

    @Test fun englishDialogueCaseLeavesCodesAndLiteralModeAlone() {
        val opt = AiOptions(manga = true)
        assertEquals("Are you sure?", opt.caption("ARE YOU\nSURE?", "auto"))
        assertEquals("Can I ask you?", opt.caption("CAN I ASK YOU?", "en"))
        assertEquals("USB C 3.0", opt.caption("USB C 3.0", "auto"))
        assertEquals("ARE YOU SURE?", opt.copy(voice = 4).caption("ARE YOU SURE?", "en"))
        assertEquals("ARE YOU SURE?", opt.copy(natural = false).caption("ARE YOU SURE?", "en"))
        assertEquals("OPEN /TMP", opt.caption("OPEN /TMP", "en"))
        assertEquals("ARE YOU SURE?", opt.copy(manga=false).caption("ARE YOU SURE?", "en"))
    }

    @Test fun longInputsArePreservedAndBounded() {
        val input="A sample 🙂 日本語. 다음 문장!\n".repeat(150)+"字".repeat(640)
        val parts = AiText.parts(input,120)
        assertEquals(input,parts.joinToString(""))
        assertTrue(parts.all { it.length in 1..120 && !it.last().isHighSurrogate() })
    }
    @Test fun neverShowsThoughtsOrEmptyTranslation() {
        assertEquals("안녕",AiText.clean("<think>hidden</think> 안녕"))
        assertEquals("Hello",AiText.clean("private</think> Hello"))
        assertThrows(IllegalStateException::class.java) { AiText.clean("<think>not finished") }
        assertThrows(IllegalStateException::class.java) { AiText.clean(" ") }
    }
}
