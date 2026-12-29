package com.seojun.screentranslator

import org.junit.Assert.*
import org.junit.Test

class ReviewQuotaTest {
    @Test fun capsOnlyNewWordsAndSkipsFutureReviews() {
        val quota = ReviewQuota(2, 1)
        assertFalse(quota.take(false, 501, 500))
        assertTrue(quota.take(false, 0, 500))
        assertFalse(quota.take(false, 0, 500))
        assertTrue(quota.take(true, 500, 500))
        assertTrue(quota.take(true, 0, 500))
        assertFalse(quota.take(true, 501, 500))
    }

    @Test fun loweringTheLimitNeverBlocksWordsAlreadyStarted() {
        val quota = ReviewQuota(1, 5)
        assertFalse(quota.take(false, 0, 100))
        assertTrue(quota.take(true, 0, 100))
    }
}
