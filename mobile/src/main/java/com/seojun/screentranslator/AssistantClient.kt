package com.seojun.screentranslator

import android.content.Context
import java.util.concurrent.Executors

/** Conservative UTF-8 budgets leave room for the model template and generated output. */
internal object AssistantInput {
    fun split(text: String, budget: Int): List<String> {
        require(budget >= 4)
        val parts = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            var end = start
            var bytes = 0
            var boundary = start
            while (end < text.length) {
                val point = text.codePointAt(end)
                val size = when {
                    point < 128 -> 1
                    point < 2048 -> 2
                    point < 65536 -> 3
                    else -> 4
                }
                if (bytes + size > budget) break
                bytes += size
                end += Character.charCount(point)
                if (bytes >= budget / 2 && (Character.isWhitespace(point) || text[end - 1] in "。！？.?!"))
                    boundary = end
            }
            if (end < text.length && boundary > start) end = boundary
            parts.add(text.substring(start, end))
            start = end
        }
        return parts
    }

    fun chat(question: String, history: List<Pair<String,String>>, budget: Int): String {
        require(question.toByteArray().size <= budget) { "질문을 짧게 나눠 주세요." }
        var result = "User: $question"
        var retained = false
        for ((q, a) in history.takeLast(3).asReversed()) {
            val added = "User: $q\nAssistant: $a\n$result"
            if (added.toByteArray().size > budget) break
            result = added
            retained = true
        }
        return if (retained) result else question
    }
}

/** Each UI owns its work queue. The model and native resources belong to OnDeviceAi. */
internal class AssistantClient(context: Context) {
    private val app = context.applicationContext
    val worker = Executors.newSingleThreadExecutor { job -> Thread(job,"translation-assistant") }
    fun close() { worker.shutdownNow() }

    fun run(
        task: String, text: String, previous: List<Pair<String,String>> = emptyList(),
        chat: Boolean = false, prefix: String = "", languages: TranslationPair? = null
    ): String {
        require(text.isNotBlank()) { "인식한 내용이 없습니다." }
        require(text.length <= 15000) { "본문을 15,000자 이하로 나눠 주세요." }
        val selection = ModelStore.selection(app)
        check(selection.file != null) { "설정에서 AI 모델을 다운로드하고 선택하세요." }
        check(!selection.translationOnly || languages != null) { ModelInput.ASSISTANT_NOTICE }
        check(!ModelInput.isTranslateGemma(selection.file.name)) { ModelInput.STYLE_NOTICE }
        val revision = selection.revision
        val budget = minOf(950, 1450 - task.toByteArray().size - prefix.toByteArray().size)
        require(budget >= 160) { "맞춤 요청이나 질문을 줄여 주세요." }
        val chunks = if (chat) listOf(AssistantInput.chat(text, previous, budget))
            else AssistantInput.split(text, budget).filter { it.isNotBlank() }
        fun ensureCurrent() {
            check(!Thread.currentThread().isInterrupted && !worker.isShutdown) { "작업을 중지했습니다." }
            check(revision == ModelStore.revision(app)) { "선택한 모델이 바뀌었습니다. 다시 시도하세요." }
        }
        return chunks.joinToString("\n") { part ->
            ensureCurrent()
            val result = OnDeviceAi.generate(app, task, prefix + part, languages = languages).trim()
            ensureCurrent()
            check(result.isNotEmpty()) { "AI 응답이 비어 있습니다." }
            result
        }
    }
}
