package com.seojun.screentranslator

import org.junit.Assert.*
import org.junit.Test

class LibraryRulesTest {
    @Test fun limitsViewportBitmapsToScreenSizedInputs() {
        assertNull(LibraryRules.viewport(0, 900))
        assertNull(LibraryRules.viewport(700, -2))
        assertEquals(720 to 1280, LibraryRules.viewport(720, 1280))
        assertEquals(1024 to 2048, LibraryRules.viewport(2048, 4096))
        assertEquals(2048 to 1024, LibraryRules.viewport(4096, 2048))
    }
    @Test fun readingBadgesUseOneBasedPageCounts() {
        assertEquals(8, LibraryRules.progress(0, 13))
        assertEquals(100, LibraryRules.progress(12, 13))
        assertEquals(100, LibraryRules.progress(99, 13))
        assertEquals(0, LibraryRules.progress(0, 0))
    }

    @Test fun acceptsOnlyHttpsOrBareDomainsForShortcuts() {
        assertEquals("https://reader.example.org/a?b=1", LibraryRules.site(" reader.example.org/a?b=1 "))
        assertEquals("https://reader.example.org", LibraryRules.site("https://reader.example.org"))
        for (address in listOf("", "words", "http://example.org", "file:///data/local", "javascript:alert(1)",
            "https://trusted.example@bad.example/", "https://a.example\\@evil.example", "https://")) {
            assertNull(address, LibraryRules.site(address))
        }
    }

    @Test fun addressFieldDistinguishesSearchTermsFromSchemes() {
        assertEquals("https://example.org/path", LibraryRules.destination("example.org/path"))
        assertEquals("https://www.google.com/search?q=one+%26+two", LibraryRules.destination("one & two"))
        assertTrue(LibraryRules.destination("한국어")!!.startsWith("https://www.google.com/search?q=%"))
        assertNull(LibraryRules.destination("  "))
        assertNull(LibraryRules.destination("intent://something"))
        assertNull(LibraryRules.destination("javascript:alert(1)"))
    }
}
