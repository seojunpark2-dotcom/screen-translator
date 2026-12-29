package com.seojun.screentranslator

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class ShelfReviewTest {
    @Test fun folderPageOrderUsesDisplayNamesEvenWhenFileNamesDiffer() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val folder = java.nio.file.Files.createTempDirectory(ctx.cacheDir.toPath(), "pages").toFile()
        val first = File(folder, "a.png")
        val second = File(folder, "b.png")
        fun save(file: File, color: Int) {
            val image = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
            try {
                image.eraseColor(color)
                file.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally { image.recycle() }
        }
        try {
            save(first, Color.RED)
            save(second, Color.BLUE)
            val names = linkedMapOf(Uri.fromFile(first) to "page10.png", Uri.fromFile(second) to "page2.png")
            MangaDocument.open(ctx, names.keys.toList(), names).use { book ->
                listOf(Color.BLUE, Color.RED).forEachIndexed { index, color ->
                    val page = book.page(index)
                    try { assertEquals(color, page.getPixel(0, 0)) } finally { page.recycle() }
                }
            }
        } finally {
            first.delete()
            second.delete()
            folder.delete()
        }
    }

    @Test fun folderMetadataSkipsIndividualProviderQueries() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val names = linkedMapOf(
            android.net.Uri.parse("content://unregistered.books/a") to "page10.jpg",
            android.net.Uri.parse("content://unregistered.books/b") to "page2.jpg"
        )
        MangaDocument.open(ctx, names.keys.toList(), names).use { book ->
            assertEquals(2, book.count)
        }
    }

    @Test fun restoresLegacyMultiPageBooksAndKeepsMostRecentVersion() {
        val legacy = JSONArray("""[{"uris":["content://books/a-1.jpg","content://books/a-2.jpg"],"page":1,"count":2},
            {"uris":["content://books/b.pdf"],"page":2,"count":5}]""")
        val old = LibraryShelf.read(legacy)
        assertEquals(listOf("a-1.jpg", "b.pdf"), old.map { it.title })
        assertEquals(listOf("content://books/a-1.jpg", "content://books/a-2.jpg"), old.first().uris)
        assertEquals(1, old.first().page)
        val revised = old.last().copy(page = 3, title = "Book B")
        val saved = LibraryShelf.save(legacy, revised)
        val restored = LibraryShelf.read(JSONArray(saved.toString()))
        assertEquals(listOf(revised, old.first()), restored)
        assertEquals(80, LibraryRules.progress(restored.first().page, restored.first().count))
        assertEquals(listOf(revised), LibraryShelf.search(restored, " BOOK b ") { it.title })
        assertTrue(LibraryShelf.search(restored, "absent") { it.title }.isEmpty())
        assertEquals(restored, LibraryShelf.search(restored, "") { it.title })
    }

    @Test fun failedReviewDoesNotConsumeANewSlotAndDailyQuotaResets() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "daily-review-test"
        val review = ctx.getSharedPreferences(name, 0)
        review.edit().clear().commit()
        try {
            val now = 1_800_000_000_000L
            review.edit().putInt("count_1", 4).putLong("due_1", now).apply()
            DailyReview.grade(review, 2, true, now)
            assertEquals(1, review.getInt("studied", 0))
            val queue = DailyReview(review, 1, now)
            assertFalse(queue.take(3))
            assertTrue(queue.take(1))
            assertFalse(queue.take(2))
            assertTrue(queue.takeQuiz(2))
            assertFalse(queue.takeQuiz(3))
            val quiz = DailyReview(review, 2, now)
            assertTrue(quiz.takeQuiz(2))
            assertTrue(quiz.takeQuiz(3))
            assertFalse(quiz.takeQuiz(4))
            DailyReview.grade(review, 1, false, now)
            assertTrue(DailyReview(review, 1, now).take(1))
            DailyReview.grade(review, 1, true, now)
            assertEquals(1, review.getInt("studied", 0))
            assertEquals(1, review.getInt("count_1", 0))
            val tomorrow = DailyReview(review, 1, now + 86_400_000)
            assertTrue(tomorrow.take(3))
            assertFalse(tomorrow.take(4))
            assertTrue(tomorrow.take(1))
        } finally {
            ctx.deleteSharedPreferences(name)
        }
    }
}
