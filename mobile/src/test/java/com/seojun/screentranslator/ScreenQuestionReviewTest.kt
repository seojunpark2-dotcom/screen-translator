package com.seojun.screentranslator

import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenQuestionReviewTest {
    @Test fun previewAndCancelNeverSend() {
        val calls = mutableListOf<String>()
        val review = ScreenQuestionReview { calls.add(it) }
        review.press("private OCR","initial prompt",100)
        review.cancel()
        review.press("private OCR","initial prompt",1000)
        assertEquals(emptyList<String>(),calls)
    }

    @Test fun editRequiresFreshReviewAndOnlySendsReviewedSnapshotOnce() {
        val calls = mutableListOf<String>()
        val review = ScreenQuestionReview { calls.add(it) }
        review.press("private OCR","old prompt",0)
        review.press("private OCR","old prompt",90)
        review.edit()
        review.press("edited OCR","edited prompt",600)
        review.press("edited OCR","edited prompt",1099)
        assertEquals(emptyList<String>(),calls)
        review.press("edited OCR","edited prompt",1100)
        review.press("edited OCR","edited prompt",1700)
        assertEquals(listOf("Question:\nedited prompt\n\nQuoted screen text:\nedited OCR"),calls)
    }

    @Test fun changedInputCannotBypassConfirmation() {
        val calls = mutableListOf<String>()
        val review = ScreenQuestionReview { calls.add(it) }
        review.press("first","question",0)
        review.press("changed","question",800)
        assertEquals(emptyList<String>(),calls)
        review.press("changed","question",1400)
        assertEquals(1,calls.size)
    }
}
