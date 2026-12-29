package com.seojun.screentranslator

import org.junit.Assert.*
import org.junit.Test

class TranslatorHomeTest {
    @Test fun oldWordModeSurvivesAndDisablingReturnsToNormal() {
        assertEquals(2, HomeRules.mode(null, true))
        assertEquals(1, HomeRules.mode(1, false))
        assertEquals(0, HomeRules.mode(2, false))
        assertEquals(0, HomeRules.mode(-1, false))
    }

    @Test fun fourTabsAndSixSeparateCards() {
        assertEquals(listOf("홈","라이브러리","탐색","설정"), HomeRules.tabs)
        assertEquals(listOf("전체 번역","영역 번역","자동 글로벌 번역","자동 지역 번역","사진 번역","텍스트 복사"), HomeRules.cards)
    }

    @Test fun reuseOnlyKnownInAppRoutes() {
        assertEquals("홈",HomeRules.parent("설정","탐색"))
        assertEquals("설정",HomeRules.parent("이름 및 용어","설정"))
        assertEquals("홈",HomeRules.parent("이름 및 용어","unknown"))
    }
}
