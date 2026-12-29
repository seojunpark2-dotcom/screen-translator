package com.seojun.screentranslator

import org.junit.Assert.assertEquals
import org.junit.Test

class GlossaryTest {
    @Test fun longestMatchWinsWithoutRecursivelyReplacingValues() {
        val terms = Glossary(mapOf("New" to "새", "New York" to "뉴욕", "뉴욕" to "NY"))
        assertEquals("뉴욕 및 뉴욕!", terms.translate("New York and New York!") {
            assertEquals("and", it)
            "및"
        })
    }

    @Test fun respectsWordBoundariesAndLiteralPunctuation() {
        val terms = Glossary(mapOf("cat" to "고양이", "C++" to "언어"))
        assertEquals("catapult 고양이 C++17 언어", terms.translate("catapult cat C++17 C++") { it })
    }

    @Test fun preservesWhitespaceAndCjkSuffixes() {
        val terms = Glossary(mapOf("花子" to "하나코"))
        assertEquals("하나코는\n  하나코", terms.translate("花子は\n  花子") {
            assertEquals("は", it)
            "는"
        })
    }

    @Test fun emptyRulesAreIgnoredAndUnmatchedTextUsesOneTranslation() {
        val terms = Glossary(mapOf("" to "ignored", "a" to " "))
        var calls = 0
        assertEquals("A TRAIN", terms.translate("a train") { calls++; it.uppercase() })
        assertEquals(1, calls)
    }

    @Test fun aWholeTermDoesNotNeedATranslationModel() {
        assertEquals("기차역", Glossary(mapOf("station" to "기차역")).translate("station") { error(it) })
    }
}
