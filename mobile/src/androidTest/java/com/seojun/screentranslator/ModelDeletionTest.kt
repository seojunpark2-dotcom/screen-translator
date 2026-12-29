package com.seojun.screentranslator

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class ModelDeletionTest {
    private fun isolated(test: (Context, SharedPreferences) -> Unit) {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "model-store-" + UUID.randomUUID()
        val dir = Files.createTempDirectory(base.cacheDir.toPath(), name).toFile()
        val prefs = base.getSharedPreferences(name, 0)
        val ctx = object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = File(dir, "files").apply { mkdirs() }
            override fun getCacheDir(): File = File(dir, "cache").apply { mkdirs() }
            override fun getSharedPreferences(key: String, mode: Int): SharedPreferences =
                if (key == "settings") prefs else super.getSharedPreferences(key, mode)
        }
        try {
            test(ctx, prefs)
        } finally {
            dir.deleteRecursively()
            base.deleteSharedPreferences(name)
        }
    }

    private fun deleteAndWait(ctx: Context, model: ModelSpec) {
        val wasSelected = ModelStore.selected(ctx) == model.file(ctx)
        val previous = ModelStore.revision(ctx)
        ModelStore.delete(ctx, model)
        val deadline = SystemClock.elapsedRealtime() + 10000
        while (ModelStore.status?.busy == true && SystemClock.elapsedRealtime() < deadline) {
            SystemClock.sleep(20)
        }
        assertEquals(model, ModelStore.status?.model)
        assertEquals("삭제 완료", ModelStore.status?.stage)
        if (wasSelected) assertNotEquals(previous, ModelStore.revision(ctx))
        else assertEquals(previous, ModelStore.revision(ctx))
        assertFalse(model.hasFiles(ctx))
    }

    // Use small, complete .part files and a controlled queue. The real download
    // path can resume verification without a network request or model inference.
    private class Fixture {
        val models = ModelStore.models.map {
            it.copy(bytes = 3L, sha256 = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
        }
        private val queue = java.util.ArrayDeque<Runnable>()
        val store = ModelLibrary(models) { queue.addLast(it) }
        fun finish() = queue.removeFirst().run()
        fun install(ctx: Context, model: ModelSpec) {
            model.partial(ctx).writeText("abc")
            store.start(ctx, model)
            finish()
            assertNull(store.status)
            assertEquals("abc", model.file(ctx).readText())
            assertFalse(model.partial(ctx).exists())
        }
    }

    @Test fun onlyFirstVerifiedInstallSelectsAndLaterInstallsRespectMlKit() = isolated { ctx, _ ->
        val fixture = Fixture()
        val (a, b, c) = fixture.models
        val store = fixture.store
        fixture.install(ctx, a)
        assertEquals(a.file(ctx), store.selected(ctx))
        val active = store.revision(ctx)
        assertTrue(active.isNotEmpty())
        fixture.install(ctx, b)
        assertEquals(a.file(ctx), store.selected(ctx))
        assertEquals(active, store.revision(ctx))
        store.select(ctx, null)
        val basic = store.revision(ctx)
        assertNotEquals(active, basic)
        fixture.install(ctx, c)
        assertNull(store.selected(ctx))
        assertEquals(basic, store.revision(ctx))
    }

    @Test fun selectionDuringDownloadAndAfterRestartIsPreserved() = isolated { ctx, _ ->
        val fixture = Fixture()
        val first = fixture.models.first()
        first.partial(ctx).writeText("abc")
        fixture.store.start(ctx, first)
        fixture.store.select(ctx, null)
        fixture.finish()
        assertTrue(first.installed(ctx))
        assertNull(fixture.store.selected(ctx))
        assertTrue(first.file(ctx).delete())
        val restarted = Fixture()
        restarted.install(ctx, restarted.models[1])
        assertNull(restarted.store.selected(ctx))
    }

    @Test fun failedAndCancelledInstallsDoNotPublishOrOverwrite() = isolated { ctx, _ ->
        val fixture = Fixture()
        val (a, b) = fixture.models
        val store = fixture.store
        a.partial(ctx).writeText("bad")
        store.start(ctx, a)
        fixture.finish()
        assertFalse(a.partial(ctx).exists())
        assertFalse(a.file(ctx).exists())
        assertNull(store.selected(ctx))
        assertEquals("", store.revision(ctx))

        a.partial(ctx).writeText("abc")
        store.start(ctx, a)
        store.cancel(a)
        fixture.finish()
        assertEquals("abc", a.partial(ctx).readText())
        assertFalse(a.file(ctx).exists())
        assertNull(store.selected(ctx))
        assertEquals("", store.revision(ctx))

        store.start(ctx, a)
        fixture.finish()
        assertEquals(a.file(ctx), store.selected(ctx))
        val revision = store.revision(ctx)
        b.partial(ctx).writeText("abc")
        store.start(ctx, b)
        b.file(ctx).writeText("keep")
        fixture.finish()
        assertEquals("keep", b.file(ctx).readText())
        assertEquals("abc", b.partial(ctx).readText())
        assertEquals(a.file(ctx), store.selected(ctx))
        assertEquals(revision, store.revision(ctx))
    }

    @Test fun deletingActiveModelRemovesCacheAndPartialButNotSettingsOrOtherModels() = isolated { ctx, prefs ->
        val model = ModelStore.models.first()
        val other = ModelStore.models.last()
        // Sparse test file in the isolated directory. It is never passed to the runtime.
        RandomAccessFile(model.file(ctx), "rw").use { it.setLength(model.bytes) }
        other.partial(ctx).writeText("keep")
        File(other.cache(ctx).apply { mkdirs() }, "keep").writeText("cache")
        prefs.edit().putBoolean("aiGrammar", true).apply()
        ModelStore.select(ctx, model)
        assertEquals(model.file(ctx), ModelStore.selected(ctx))
        assertEquals(model.name, ModelStore.label(ctx))
        model.partial(ctx).writeText("temp")
        model.importing(ctx).writeText("import")
        File(File(model.cache(ctx), "compiled").apply { mkdirs() }, "weights").writeText("test")
        deleteAndWait(ctx, model)
        assertNull(ModelStore.selected(ctx))
        assertEquals("ML Kit", ModelStore.label(ctx))
        assertFalse(prefs.contains("modelId"))
        assertTrue(prefs.getBoolean("aiGrammar", false))
        assertEquals("keep", other.partial(ctx).readText())
        assertEquals("cache", File(other.cache(ctx), "keep").readText())
    }

    @Test fun orphanFilesCanBeDeletedWithoutChangingSelectedModel() = isolated { ctx, _ ->
        val model = ModelStore.models.first()
        val other = ModelStore.models.last()
        RandomAccessFile(model.file(ctx), "rw").use { it.setLength(model.bytes) }
        ModelStore.select(ctx, model)
        other.partial(ctx).writeText("incomplete")
        ModelStore.select(ctx, other)
        assertEquals(model.file(ctx), ModelStore.selected(ctx))
        deleteAndWait(ctx, other)
        assertEquals(model.file(ctx), ModelStore.selected(ctx))
        File(other.cache(ctx).apply { mkdirs() }, "orphan").writeText("cache")
        deleteAndWait(ctx, other)
        assertEquals(model.file(ctx), ModelStore.selected(ctx))
        ModelStore.select(ctx, null)
        assertNull(ModelStore.selected(ctx))
        assertTrue(model.file(ctx).exists())
    }
}
