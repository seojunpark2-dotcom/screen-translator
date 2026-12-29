package com.seojun.screentranslator

import android.content.Context
import android.net.ConnectivityManager
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection

internal sealed interface ModelArtifact {
    val name: String
    val filename: String
    fun file(context: Context) = File(context.filesDir, filename)
    fun partial(context: Context) = File(context.filesDir, "$filename.part")
    fun importing(context: Context) = File(context.filesDir, "$filename.import")
    fun cache(context: Context) = File(context.cacheDir, "litert/$filename")
    fun related(context: Context) = listOf(file(context), partial(context), importing(context), cache(context))
    fun hasFiles(context: Context) = related(context).any { it.exists() }
}

// Retired models have no download URL and cannot be passed to start() or select().
private data class RetiredModel(override val name: String, override val filename: String) : ModelArtifact

internal data class ModelSpec(
    override val name: String,
    val description: String,
    val repository: String,
    val commit: String,
    override val filename: String,
    val bytes: Long,
    val sha256: String,
    val translationOnly: Boolean = false,
    val license: String = "Apache 2.0",
    val remotePath: String = filename
) : ModelArtifact {
    val url get() = "https://huggingface.co/$repository/resolve/$commit/$remotePath"
    fun installed(context: Context) = file(context).let { it.isFile && it.length() == bytes }
}

internal data class ModelSelection(val model: ModelSpec?, val file: File?, val revision: String) {
    val translationOnly get() = model?.translationOnly == true
    val label get() = model?.name ?: "ML Kit"
}

internal object ModelFiles {
    fun trusted(url: URL): Boolean {
        val host = url.host.lowercase()
        return url.protocol == "https" && url.userInfo == null && url.port in listOf(-1, 443) &&
            (host == "huggingface.co" || host.endsWith(".huggingface.co") || host == "hf.co" || host.endsWith(".hf.co"))
    }

    fun validRange(header: String?, offset: Long, total: Long) =
        header == "bytes $offset-${total - 1}/$total"

    fun copy(input: InputStream, file: File, offset: Long, size: Long, progress: (Long) -> Unit) {
        check(offset in 0..size && (offset == 0L || offset == file.length())) { "이어받을 위치가 잘못되었습니다." }
        val bytes = ByteArray(128 * 1024)
        var written = offset
        FileOutputStream(file, offset != 0L).use { out ->
            while (true) {
                progress(written)
                val n = input.read(bytes)
                if (n < 0) break
                check(n <= size - written) { "모델 파일이 예상 크기보다 큽니다." }
                out.write(bytes, 0, n)
                written += n
            }
            out.fd.sync()
        }
        if (written != size) throw IOException("Incomplete model")
    }

    fun verified(file: File, size: Long, sha256: String, progress: (Long) -> Unit): Boolean {
        if (file.length() != size) return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(128 * 1024)
            var count = 0L
            while (true) {
                progress(count)
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
                count += n
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) } == sha256
    }
}

internal object ModelStore : ModelLibrary(
    listOf(
        ModelSpec("Gemma 4 E2B", "추천 · 한국어와 만화 번역 · AI 질문과 요약", "litert-community/gemma-4-E2B-it-litert-lm",
            "c6a1202a829ddd234650c1adaebfa7215c935c8b", "gemma-4-E2B-it.litertlm",
            2481831936L, "3bbd6af6e175fec302cf1a0ebbbf13a0dd15a446215e20abec980042d9f27415"),
        ModelSpec("Qwen3 4B", "문체 번역 · AI 질문과 요약", "litert-community/Qwen3-4B",
            "69b011704fdc6859cee4413087e4b6487537afbc", "qwen3_4b_mixed_int4.litertlm",
            2272935936L, "4877b236f09c0b519958612afeb3c6fc6575c7ce56080d0d3a5406150e0ff9ce"),
        ModelSpec("TranslateGemma 4B", "번역 전용 · 원문 언어 지정 권장 · AI 문체 미지원",
            "barakplasma/translategemma-4b-it-android-task-quantized",
            "a45b06a66177e5cbc6d95babe2f89c1df75c0219", "translategemma-4b-it-int4-generic.litertlm",
            2011201536L, "94d2edceddeefe94aeb81fa3446f0b392c91e62f187392e049d4f74b2bb2315b",
            translationOnly = true, license = "Google Gemma Terms of Use",
            remotePath = "artifacts/int4-generic/translategemma-4b-it-int4-generic.litertlm"),
        ModelSpec("Hy-MT3 1.8B", "번역 전용 · 문체 설정 지원", "litert-community/Hy-MT3-1.8B",
            "8d7f0b21b453264482d1a44798fc4c44777f04d5", "Hy-MT3-1.8B_int8.litertlm",
            1827115008L, "3f85ee21ad6b1b86991a5510ec4669098cea54763a9c46b6aad4d8936d265963",
            translationOnly = true)
    ),
    Executors.newSingleThreadExecutor { Thread(it, "model-transfer") }
)

/** One app-owned transfer. Activities can safely detach and reattach during a download. */
internal open class ModelLibrary(val models: List<ModelSpec>, private val executor: Executor) {
    val retired: List<ModelArtifact> = listOf(
        RetiredModel("Qwen3 0.6B", "qwen3_0.6b_nothink_q4_block32_ekv1280.litertlm"),
        RetiredModel("Qwen3 1.7B", "Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm")
    )
    private fun prefs(context: Context) = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Migrate only known retired IDs. Files remain available for explicit cleanup. */
    @Synchronized fun selection(context: Context): ModelSelection {
        val settings = prefs(context)
        val id = settings.getString("modelId", null)
        if (id != null && retired.any { it.filename == id }) select(context, null)
        val model = models.firstOrNull { it.filename == id && it.installed(context) }
        return ModelSelection(model, model?.file(context), settings.getString("modelRevision", "").orEmpty())
    }

    fun selected(context: Context) = selection(context).file
    fun label(context: Context) = selection(context).label
    fun revision(context: Context) = selection(context).revision

    @Synchronized fun select(context: Context, model: ModelSpec?) {
        if (model != null && (model !in models || !model.installed(context) || deleting == model)) return
        val settings = prefs(context)
        val edit = settings.edit().putBoolean("modelChoiceMade", true)
        if (settings.getString("modelId", null) == model?.filename) {
            edit.apply()
            return
        }
        if (model == null) edit.remove("modelId") else edit.putString("modelId", model.filename)
        edit.putString("modelRevision", UUID.randomUUID().toString()).apply()
        OnDeviceAi.release()
    }

    // A missing modelId can also mean the user deliberately chose ML Kit.
    // Older settings predate modelChoiceMade, so retain their selection as well.
    private fun firstInstall(context: Context): Boolean {
        val settings = prefs(context)
        return !settings.getBoolean("modelChoiceMade", false) &&
            !settings.contains("modelRevision") && !settings.contains("modelId") &&
            models.none { it.installed(context) }
    }

    /** Cache enumeration never blocks the UI or depends on a retained Activity. */
    fun measure(context: Context) {
        val app = context.applicationContext
        executor.execute {
            cacheSizes = (models + retired).associateWith { model ->
                model.cache(app).walkTopDown().filter { it.isFile }.sumOf { it.length() }
            }
        }
    }

    @Volatile var cacheSizes: Map<ModelArtifact, Long> = emptyMap()
        private set
    private var deleting: ModelArtifact? = null

    @Synchronized fun delete(context: Context, model: ModelArtifact) {
        if (active != null || deleting != null || model !in (models + retired)) return
        val app = context.applicationContext
        deleting = model
        if (prefs(app).getString("modelId", null) == model.filename) select(app, null)
        status = Status(model, "모델과 캐시 삭제 중", 0, true)
        executor.execute {
            val result = runCatching {
                OnDeviceAi.purge(app, model.file(app))
                listOf(model.file(app), model.partial(app), model.importing(app)).forEach { it.delete() }
                check(!model.hasFiles(app))
            }
            synchronized(this@ModelLibrary) {
                deleting = null
                cacheSizes = cacheSizes - model
                status = Status(model, if (result.isSuccess) "삭제 완료" else "삭제 실패 · 다시 시도하세요.", 0, false)
            }
        }
    }

    data class Status(val model: ModelArtifact, val stage: String, val bytes: Long, val busy: Boolean)
    @Volatile var status: Status? = null
        private set
    private var active: Transfer? = null

    @Synchronized fun start(context: Context, model: ModelSpec, metered: Boolean = false, uri: Uri? = null) {
        if (model !in models || active != null || deleting != null || model.installed(context)) return
        val transfer = Transfer(context.applicationContext, model, metered, uri)
        active = transfer
        status = Status(model, "준비 중", 0, true)
        executor.execute(transfer)
    }

    @Synchronized fun cancel(model: ModelSpec) {
        val transfer = active ?: return
        if (transfer.model == model) {
            transfer.cancelled = true
            status = Status(model, "중단 중", status?.bytes ?: 0, true)
        }
    }

    private inner class Transfer(
        val app: Context, val model: ModelSpec, val metered: Boolean, val uri: Uri?
    ) : Runnable {
        private val partial = model.partial(app)
        private val temporary = if (uri == null) partial else model.importing(app)
        private val network = app.getSystemService(ConnectivityManager::class.java)
        @Volatile var cancelled = false

        private fun checkRunning() {
            if (cancelled) throw InterruptedException()
        }

        private fun networkCheck() {
            check(metered || !network.isActiveNetworkMetered) { "Wi-Fi에 연결한 뒤 이어받으세요." }
        }

        private fun freeSpace(needed: Long) {
            check(app.filesDir.usableSpace >= needed + 64L * 1024 * 1024) { "기기 저장 공간을 확보해 주세요." }
        }

        override fun run() {
            var message = ""
            try {
                model.importing(app).delete()
                if (uri == null) {
                    if (partial.length() > model.bytes) check(partial.delete()) { "부분 파일 삭제에 실패했습니다." }
                    download()
                } else {
                    freeSpace(model.bytes)
                    check(uri.scheme == "content") { "기기 파일 선택기에서 파일을 골라 주세요." }
                    val input = app.contentResolver.openInputStream(uri) ?: error("파일을 열 수 없습니다.")
                    input.use {
                        ModelFiles.copy(it, temporary, 0, model.bytes) { count ->
                            checkRunning()
                            status = Status(model, "가져오는 중", count, true)
                        }
                    }
                }
                val valid = ModelFiles.verified(temporary, model.bytes, model.sha256) {
                    checkRunning()
                    status = Status(model, "무결성 확인 중", it, true)
                }
                if (!valid) {
                    temporary.delete()
                    error("파일이 공식 모델과 일치하지 않습니다. 다시 받아 주세요.")
                }
                synchronized(this@ModelLibrary) {
                    checkRunning()
                    val autoSelect = firstInstall(app)
                    val target = model.file(app)
                    check(!target.exists()) { "기존 모델 파일을 삭제한 뒤 다시 시도해 주세요." }
                    check(temporary.renameTo(target)) { "설치를 마칠 수 없습니다. 저장 공간을 확인하세요." }
                    if (uri != null) partial.delete()
                    if (autoSelect) select(app, model)
                    active = null
                    status = null
                }
                return
            } catch (_: InterruptedException) {
                message = if (uri == null) "일시정지됨" else "가져오기를 취소했습니다."
            } catch (e: IllegalStateException) {
                message = e.message ?: "모델 설치에 실패했습니다."
            } catch (_: Exception) {
                message = if (uri != null) "파일을 읽지 못했습니다. 모델과 크기를 확인하세요."
                    else "다운로드 실패 · 연결 상태나 저장 공간을 확인하세요."
            } finally {
                synchronized(this@ModelLibrary) {
                    if (active === this) {
                        if (uri != null) temporary.delete()
                        active = null
                        status = Status(model, message, partial.length(), false)
                    }
                }
            }
        }

        private fun download() {
            for (attempt in 1..3) {
                checkRunning()
                if (partial.length() == model.bytes) return
                networkCheck()
                try {
                    request()
                    return
                } catch (e: IOException) {
                    checkRunning()
                    if (attempt == 3) throw e
                    status = Status(model, "다시 연결 중", partial.length(), true)
                    Thread.sleep(attempt * 1000L)
                }
            }
        }

        private fun request() {
            val offset = partial.length()
            freeSpace(model.bytes - offset)
            var url = URL(model.url)
            repeat(6) {
                checkRunning()
                check(ModelFiles.trusted(url)) { "허용되지 않은 다운로드 주소입니다." }
                val connection = url.openConnection() as HttpsURLConnection
                try {
                    connection.instanceFollowRedirects = false
                    connection.connectTimeout = 12000
                    connection.readTimeout = 15000
                    connection.setRequestProperty("Accept-Encoding", "identity")
                    if (offset > 0) connection.setRequestProperty("Range", "bytes=$offset-")
                    val code = connection.responseCode
                    if (code in listOf(301, 302, 303, 307, 308)) {
                        url = URL(url, connection.getHeaderField("Location") ?: error("다운로드 주소 오류"))
                        return@repeat
                    }
                    if (code in 500..599 || code == 429) throw IOException("HTTP $code")
                    check(code == 200 || code == 206) { "서버 응답 오류 ($code) · 다시 시도하거나 파일을 가져오세요." }
                    val from = if (code == 206) {
                        check(ModelFiles.validRange(connection.getHeaderField("Content-Range"), offset, model.bytes)) {
                            "이어받기 범위가 다릅니다. 부분 파일을 삭제하고 다시 받아 주세요."
                        }
                        offset
                    } else 0L
                    val length = connection.contentLengthLong
                    check(length == -1L || model.bytes - from == length) { "서버의 파일 크기가 일치하지 않습니다." }
                    var nextCheck = from
                    connection.inputStream.use { stream ->
                        ModelFiles.copy(stream, partial, from, model.bytes) { count ->
                            checkRunning()
                            if (count >= nextCheck) {
                                networkCheck()
                                nextCheck = count + 1024 * 1024
                            }
                            status = Status(model, "다운로드 중", count, true)
                        }
                    }
                    return
                } finally {
                    connection.disconnect()
                }
            }
            error("모델 다운로드 주소를 확인할 수 없습니다.")
        }
    }
}
