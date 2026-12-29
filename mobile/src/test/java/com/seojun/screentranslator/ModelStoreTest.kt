package com.seojun.screentranslator

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.net.URL

class ModelStoreTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun modelSourcesArePinnedAndDistinct() {
        val models = ModelStore.models
        assertEquals(listOf("Gemma 4 E2B", "Qwen3 4B", "TranslateGemma 4B", "Hy-MT3 1.8B"), models.map { it.name })
        assertEquals(setOf("TranslateGemma 4B", "Hy-MT3 1.8B"), models.filter { it.translationOnly }.map { it.name }.toSet())
        assertTrue(ModelStore.retired.none { legacy -> models.any { it.filename == legacy.filename } })
        assertEquals(models.size, models.distinctBy { it.filename }.size)
        for (model in models) {
            assertTrue(model.url.matches(Regex("https://huggingface[.]co/[A-Za-z0-9_-]+/[A-Za-z0-9_.-]+/resolve/[0-9a-f]{40}/([A-Za-z0-9_-]+/)*[A-Za-z0-9_.-]+[.]litertlm")))
            assertEquals(model.filename, model.remotePath.substringAfterLast('/'))
            assertFalse(model.filename.contains('/'))
            assertTrue(model.sha256.matches(Regex("[0-9a-f]{64}")))
            assertTrue(model.bytes > 0)
        }
        val translateGemma = models.single { it.name == "TranslateGemma 4B" }
        assertTrue(translateGemma.url.startsWith("https://huggingface.co/barakplasma/"))
        assertTrue(translateGemma.url.endsWith("/artifacts/int4-generic/" + translateGemma.filename))
        assertTrue(ModelFiles.trusted(URL("https://us.aws.cdn.hf.co/x")))
        assertFalse(ModelFiles.trusted(URL("https://fakehf.co/x")))
        assertFalse(ModelFiles.trusted(URL("https://hf.co.hacker.invalid/x")))
        assertFalse(ModelFiles.trusted(URL("http://huggingface.co/x")))
    }

    @Test fun resumeSupportsFilesLargerThanTwoGiB() {
        val size = ModelStore.models.single { it.name == "Qwen3 4B" }.bytes
        assertTrue(size > Int.MAX_VALUE)
        assertTrue(ModelFiles.validRange("bytes 2200000000-2272935935/2272935936", 2200000000L, size))
    }

    @Test fun resumeRequiresMatchingRangeAndTotal() {
        assertTrue(ModelFiles.validRange("bytes 20-99/100", 20, 100))
        assertFalse(ModelFiles.validRange("bytes 0-99/100", 20, 100))
        assertFalse(ModelFiles.validRange("bytes 20-119/120", 20, 100))
        assertFalse(ModelFiles.validRange(null, 20, 100))
        assertFalse(ModelFiles.validRange("bytes 20-98/100", 20, 100))
    }

    @Test fun onlyCompleteIdenticalBytesCanBeInstalled() {
        val file = temp.newFile()
        val hash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        file.writeText("a")
        assertFalse(ModelFiles.verified(file, 3L, hash) {})
        ModelFiles.copy(ByteArrayInputStream("bc".toByteArray()), file, 1L, 3L) {}
        assertTrue(ModelFiles.verified(file, 3L, hash) {})
        file.writeText("abd")
        assertFalse(ModelFiles.verified(file, 3L, hash) {})
        assertThrows(IllegalStateException::class.java) {
            ModelFiles.copy(ByteArrayInputStream("abcd".toByteArray()), file, 0L, 3L) {}
        }
        assertTrue(file.length() <= 3)
    }

    @Test fun cancellationLeavesOnlyWrittenBytesForResume() {
        val file = temp.newFile()
        val input = ByteArrayInputStream(ByteArray(1_000_000) { 42 })
        assertThrows(InterruptedException::class.java) {
            ModelFiles.copy(input, file, 0L, 1_000_000L) { if (it > 0) throw InterruptedException() }
        }
        assertTrue(file.length() in 1L until 1_000_000L)
    }
}
