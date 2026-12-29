package com.seojun.screentranslator

import android.content.Context
import android.os.Build
import android.os.Looper
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking

/** All model and conversation handles are owned by one thread, including eviction and deletion. */
internal object OnDeviceAi {
    private val worker = ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, "on-device-translator").apply { priority = Thread.NORM_PRIORITY - 1 }
    }.apply { removeOnCancelPolicy = true }
    private var idle: java.util.concurrent.ScheduledFuture<*>? = null
    private val epoch = AtomicInteger()
    private var engine: Engine? = null
    private var loaded: File? = null

    private fun unload() {
        idle?.cancel(false)
        idle = null
        val current = engine
        engine = null
        loaded = null
        current?.close()
    }

    fun release() {
        epoch.incrementAndGet()
        worker.execute { unload() }
    }

    private fun cacheDir(ctx: Context, file: File) = File(ctx.cacheDir, "litert/" + file.name)

    fun purge(context: Context, file: File) {
        check(Looper.myLooper() != Looper.getMainLooper())
        worker.submit {
            if (loaded == file) unload()
            val cache = cacheDir(context, file)
            check(file.name.endsWith(".litertlm") && cache.canonicalFile.parentFile == File(context.cacheDir, "litert").canonicalFile)
            if (cache.exists()) check(cache.deleteRecursively() && !cache.exists()) {
                "AI 실행 캐시를 지우지 못했습니다. 다시 시도해 주세요."
            }
        }.get()
    }

    private fun load(ctx: Context, file: File): Engine {
        engine?.takeIf { loaded == file }?.let { return it }
        unload()
        check(Build.SUPPORTED_64_BIT_ABIS.isNotEmpty()) { "AI 모델은 64비트 기기가 필요합니다." }
        val dir = cacheDir(ctx, file)
        check(dir.isDirectory || dir.mkdirs()) { "AI 모델 캐시 폴더를 만들 수 없습니다." }
        val config = EngineConfig(
            modelPath = file.absolutePath, backend = Backend.CPU(),
            cacheDir = dir.absolutePath, maxNumTokens = 2048
        )
        return Engine(config).also {
            it.initialize()
            loaded = file
            engine = it
        }
    }

    /** Overlap cold initialization with OCR on the existing, single model owner. */
    fun preload(context: Context, cancelled: () -> Boolean) {
        val ctx = context.applicationContext
        val generation = epoch.get()
        worker.execute {
            if (cancelled() || generation != epoch.get()) return@execute
            val file = ModelStore.selected(ctx) ?: return@execute
            if (loaded == file || !file.isFile) return@execute
            try {
                load(ctx, file)
                idle = worker.schedule({ unload() }, 2, TimeUnit.MINUTES)
            } catch (_: Exception) {
                // generate() owns error reporting. A page with no translatable text needs no AI.
                unload()
            }
        }
    }

    fun generate(context: Context, task: String, text: String, cancelled: () -> Boolean = { false },
                 languages: TranslationPair? = null): String {
        check(Looper.myLooper() != Looper.getMainLooper())
        val ctx = context.applicationContext
        val generation = epoch.get()
        val file = ModelStore.selected(ctx) ?: error("AI 모델을 먼저 내려받아 선택해 주세요.")
        val input = ModelInput.format(file.name,task,text,languages)
        val stopped = java.util.concurrent.atomic.AtomicBoolean()
        fun ensureActive() {
            check(!stopped.get() && generation == epoch.get() && !cancelled()) { "AI 요청이 취소되었습니다." }
        }
        val result = worker.submit(Callable {
            ensureActive()
            check(ModelStore.selected(ctx) == file && file.isFile) { "AI 모델이 변경되었습니다. 다시 시도하세요." }
            idle?.cancel(false)
            try {
                val active = load(ctx, file)
                ensureActive()
                val config = ConversationConfig(
                    systemInstruction = input.system?.let { Contents.of(it) },
                    samplerConfig = SamplerConfig(topK = 1, topP = 0.95, temperature = 0.1, seed = 42),
                    extraContext = if(input.system == null) emptyMap() else mapOf("enable_thinking" to false),
                    maxOutputToken = 768
                )
                active.createConversation(config).use { conversation ->
                    val response = StringBuilder()
                    runBlocking {
                        var abort = false
                        conversation.sendMessageAsync(input.user).collect { part ->
                            if (!abort && (stopped.get() || generation != epoch.get() || cancelled())) {
                                abort = true
                                conversation.cancelProcess()
                            }
                            if (!abort) response.append(part.toString())
                        }
                    }
                    ensureActive()
                    AiText.clean(response.toString())
                }
            } finally {
                idle = worker.schedule({ unload() }, 2, TimeUnit.MINUTES)
            }
        })
        return try {
            result.get(150, TimeUnit.SECONDS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            error("AI 요청이 중지되었습니다.")
        } catch (e: java.util.concurrent.TimeoutException) {
            error("AI 응답 시간이 초과되었습니다. 더 작은 영역이나 모델로 시도하세요.")
        } catch (e: ExecutionException) {
            val cause = e.cause
            if (cause is IllegalStateException && cause.message?.startsWith("AI") == true) throw cause
            android.util.Log.w("LocalTranslator", "Inference failed: " + cause?.javaClass?.simpleName)
            throw IllegalStateException("AI 번역을 완료하지 못했습니다. 글을 나누거나 모델을 변경하세요.", cause)
        } finally {
            stopped.set(true)
        }
    }
}
