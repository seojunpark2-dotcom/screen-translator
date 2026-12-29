package com.seojun.screentranslator

import org.junit.Assert.*
import org.junit.Test

class AiOptionsTest {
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
