package com.seojun.screentranslator

import org.junit.Assert.*
import org.junit.Test

class AssistantInputTest {
    @Test fun translationChunksPreserveAllTextAndUnicode() {
        val input = "One long line.\n만화 속 말풍선! 🍮東京? ".repeat(50)
        val chunks = AssistantInput.split(input, 90)
        assertTrue(chunks.size > 1)
        assertEquals(input, chunks.joinToString(""))
        assertTrue(chunks.all { it.toByteArray().size <= 90 && it.isNotEmpty() })
        assertFalse(chunks.any { it.last().isHighSurrogate() || it.first().isLowSurrogate() })
        assertEquals(listOf("Hello"), AssistantInput.split("Hello", 60))
    }

    @Test fun contextDropsOlderTurnsBeforeCurrentQuestion() {
        val recent = listOf("a".repeat(900) to "old", "new" to "answer")
        val text = AssistantInput.chat("현재 질문", recent, 140)
        assertTrue(text.endsWith("현재 질문"))
        assertTrue(text.contains("answer"))
        assertFalse(text.contains("old"))
        assertTrue(text.toByteArray().size <= 140)
        assertEquals("현재 질문", AssistantInput.chat("현재 질문", recent, 15))
    }

    @Test(expected = IllegalArgumentException::class)
    fun refusesToSilentlyTruncateQuestion() {
        AssistantInput.chat("질문".repeat(100), emptyList(), 32)
    }
}
