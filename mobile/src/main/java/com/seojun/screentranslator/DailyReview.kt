package com.seojun.screentranslator

import android.content.SharedPreferences
import java.time.Instant
import java.time.ZoneId

internal class ReviewQuota(limit: Int, studied: Int) {
    private var remaining = (limit.coerceIn(1, 100) - studied).coerceAtLeast(0)

    fun take(started: Boolean, dueAt: Long, now: Long): Boolean {
        if (!ReviewTime.due(dueAt, now)) return false
        if (started) return true
        if (remaining == 0) return false
        remaining--
        return true
    }
}

/** One pass over saved words. Presence of count_<id> means started, even with a zero streak. */
internal class DailyReview(
    private val review: SharedPreferences,
    limit: Int,
    private val now: Long = System.currentTimeMillis()
) {
    private val quota = ReviewQuota(limit, studied(review, date(now)))

    // Practice is allowed before the next review. Only new questions consume a slot.
    fun takeQuiz(id: Long): Boolean = review.contains("count_$id") || take(id)

    fun take(id: Long): Boolean = quota.take(
        review.contains("count_$id"), review.getLong("due_$id", 0L), now
    )

    companion object {
        private fun date(now: Long) = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate().toString()
        private fun studied(review: SharedPreferences, day: String): Int =
            if (review.getString("day", "") == day) review.getInt("studied", 0) else 0

        fun grade(review: SharedPreferences, id: Long, correct: Boolean, now: Long = System.currentTimeMillis()) {
            val edit = review.edit()
            if (!review.contains("count_$id")) {
                val day = date(now)
                edit.putString("day", day).putInt("studied", studied(review, day) + 1)
            }
            val streak = if (correct) review.getInt("count_$id", 0) + 1 else 0
            edit.putInt("count_$id", streak)
                .putLong("due_$id", if (correct) ReviewTime.next(streak, now) else 0L)
                .apply()
        }
    }
}
