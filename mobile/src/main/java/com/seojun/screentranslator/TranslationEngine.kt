package com.seojun.screentranslator

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.*
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

data class TranslationBlock(val original: String, val translated: String, val bounds: Rect)

internal fun readTerms(settings: android.content.SharedPreferences): Map<String, String> =
    decodeTerms(settings.getString("glossary", "{}") ?: "{}")

internal fun languagePacksChanged(settings: android.content.SharedPreferences) {
    settings.edit().putString("languagePackRevision", java.util.UUID.randomUUID().toString()).apply()
}

internal fun <T> Task<T>.trackPacks(settings: android.content.SharedPreferences): Task<T> =
    addOnSuccessListener { languagePacksChanged(settings) }

/** Prefer Hangul OCR over a longer Latin misreading of the same Korean UI label. */
internal fun mostlyKorean(text: String): Boolean {
    val korean = text.count { it in '가'..'힣' }
    return korean > 0 && korean * 2 > text.count { it.isLetter() }
}

internal fun koreanLabel(text: String): Boolean =
    mostlyKorean(text) && text.lineSequence().all { line ->
        line.none { it.isLetter() } || (line.any { it in '가'..'힣' } &&
            line.replace(Regex("\\bAI\\b"), "").none { it.isLetter() && it !in '가'..'힣' && it !in 'ㄱ'..'ㅣ' })
    }

internal fun translateMixedBlock(text: String, terms: Glossary, translate: (String) -> String): String =
    text.lines().joinToString("\n") { line ->
        if (koreanLabel(line)) terms.translate(line) { it } else translate(line)
    }

internal fun ocrCandidates(blocks: List<Pair<String,Rect>>, koreanOutput: Boolean): List<Pair<String,Rect>> {
    val ordered = blocks.sortedWith(compareByDescending<Pair<String,Rect>> {
        koreanOutput && mostlyKorean(it.first)
    }.thenByDescending { it.first.length })
    val result = mutableListOf<Pair<String,Rect>>()
    for (block in ordered) {
        val box = block.second
        if (result.none { (_, previous) ->
            val intersection = Rect(previous)
            intersection.intersect(box) && intersection.width().toLong() * intersection.height() >
                minOf(previous.width().toLong() * previous.height(), box.width().toLong() * box.height()) * 0.65
        }) result.add(block)
    }
    return result
}

/** Different script recognizers can split a single balloon at different lines.
 * Only stitch multiline boxes whose last and first lines occupy the same space. */
private val balloonQuestion = Regex("""/[A-Z]{2,} [A-Z ]+\n[A-Z ]+\n[A-Z ']+\?""")

internal fun mergeCaptionRows(ordered: List<Pair<String, Rect>>, correctEdges: Boolean): List<Pair<String, Rect>> {
    val result = mutableListOf<Pair<String, Rect>>()
    for ((text, box) in ordered) {
        val start = text.substringBefore('\n').trim()
        val index = if ('\n' !in text || start.none(Char::isLetter)) -1 else result.indexOfLast { (prior, rect) ->
            val width = minOf(rect.right, box.right) - maxOf(rect.left, box.left)
            val overlap = rect.bottom - box.top
            rect.top < box.top && rect.bottom < box.bottom && overlap > 0 &&
                width * 2 >= minOf(rect.width(), box.width()) && '\n' in prior &&
                prior.substringAfterLast('\n').trim().equals(start, ignoreCase=true) &&
                overlap * 2 >= minOf(rect.height() / prior.lines().size, box.height() / text.lines().size)
        }
        if (index == -1) result.add(text to box) else {
            val (prior, rect) = result[index]
            val joined = prior + "\n" + text.substringAfter('\n')
            val caption = if (correctEdges && balloonQuestion.matches(joined)) joined.drop(1) else joined
            result[index] = caption to Rect(rect).apply { union(box) }
        }
    }
    return result
}

/** No network or pack preparation. A missing pack or a failed draft leaves the original intact. */
internal fun translationInput(
    text: String, source: String, target: String, useDraft: Boolean, consent: Boolean,
    detect: (String) -> String, installed: () -> Set<String>, translate: (String, String) -> String
): String {
    if (!useDraft || !consent || text.isBlank()) return text
    return try {
        val from = if (source == "auto") detect(text) else source
        if (from == target) return text
        val available = installed() + "en"
        if (from !in available || target !in available) return text
        val draft = translate(from, target)
        if (draft.isBlank() || draft == text) text else "Original: $text\nDraft: $draft\nTranslation:"
    } catch (_: Exception) { text }
}

private fun decodeTerms(json: String): Map<String, String> {
    val data = org.json.JSONObject(json)
    return data.keys().asSequence().associateWith { data.getString(it) }
}

/** All ML work is serialized off the UI thread. No input content is sent to a server. */
class TranslationEngine internal constructor(
    context: Context,
    private val localGenerator: ((String, String, () -> Boolean) -> String)? = null
) : AutoCloseable {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val identifier = LanguageIdentification.getClient()
    private val cache = TranslationCache(400)
    private val translators = mutableMapOf<String, Translator>()
    private val recognizers = mutableMapOf<String, TextRecognizer>()
    @Volatile private var closed = false
    private val activeTasks = java.util.Collections.synchronizedSet(mutableSetOf<Task<*>>())

    private fun <T> track(task: Task<T>): Task<T> {
        activeTasks.add(task)
        task.addOnCompleteListener { activeTasks.remove(task) }
        return task
    }

    private fun <T> awaitTask(task: Task<T>, seconds: Long): T =
        Tasks.await(track(task), seconds, TimeUnit.SECONDS)

    private fun recognizer(script: String): TextRecognizer = recognizers.getOrPut(script) {
        when (script) {
            "ko" -> TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
            "ja" -> TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
            "zh" -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
            "hi" -> TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
            else -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        }
    }

    private fun detect(text: String): String {
        val tag = awaitTask(identifier.identifyLanguage(text), 30)
        return TranslateLanguage.fromLanguageTag(tag)
            ?: throw IllegalArgumentException("언어를 감지하지 못했습니다. 원본 언어를 직접 선택하세요.")
    }

    private fun translator(source: String, target: String): Translator {
        require(source in TranslateLanguage.getAllLanguages() && target in TranslateLanguage.getAllLanguages()) { "지원하지 않는 번역 언어입니다." }
        return translators.getOrPut("$source:$target") {
            Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(source).setTargetLanguage(target).build())
        }
    }

    private fun prepare(client: Translator, explicitDownload: Boolean = false) {
        if (!prefs.getBoolean("modelConsent", false)) {
            throw IllegalStateException("설정에서 번역 모델 다운로드에 동의한 후 다시 시도하세요.")
        }
        val conditions = DownloadConditions.Builder().apply {
            if (prefs.getBoolean("wifiOnly", true)) requireWifi()
        }.build()
        val task = client.downloadModelIfNeeded(conditions)
        if (explicitDownload) task.trackPacks(prefs)
        awaitTask(task, 180)
    }

    private val app = context.applicationContext
    // Clear obsolete selections before reading the first request snapshot, including service-only starts.
    init { ModelStore.selection(app) }
    private val generation = java.util.concurrent.atomic.AtomicInteger()
    private var workerToken = 0
    private var workerSettings = ""
    private var options = AiOptions()
    private var aiEnabled = false
    private var needsSource = false
    private var contextual = false
    private var terms = Glossary(emptyMap())
    private var draftLanguages: Set<String>? = null
    private var useDraft = false

    // Small models sometimes change key nouns. A local language pack can anchor the rewrite.
    // Never ask ML Kit to fetch anything when the user chose an AI model.
    private fun installedPacks() = draftLanguages ?: awaitTask(
        com.google.mlkit.common.model.RemoteModelManager.getInstance()
            .getDownloadedModels(TranslateRemoteModel::class.java), 5
    ).map { it.language }.toSet().also { draftLanguages = it }

    // Derive the key and the values from the same atomic SharedPreferences snapshot.
    private class Request(p: Map<String,*>) {
        val options = AiOptions.from(p)
        val glossary = p["glossary"] as? String ?: "{}"
        val useModel = !((p["modelId"] as? String).isNullOrBlank())
        val needsSource = ModelInput.isTranslateGemma(p["modelId"] as? String)
        val contextual = useModel && !needsSource && !(p["modelId"] as String).startsWith("Hy-MT3-")
        val key = listOf(p["modelRevision"], p["modelId"], p["modelConsent"], p["languagePackRevision"], options, glossary, p["source"],
            p["target"], p["script"], p["smartLanguage"], p["enhance"]).joinToString("\u0000")
    }
    fun signature(): String = Request(prefs.all).key

    fun cancelPending() { generation.incrementAndGet() }

    private fun checkCurrent() {
        check(!closed && generation.get() == workerToken) { "요청이 취소되었습니다." }
        check(workerSettings == signature()) { "번역 설정이 바뀌었습니다. 다시 시도해 주세요." }
    }

    private fun scene(lines: List<String>, index: Int) =
        if (contextual) dialogueContext(lines, index) else ""

    private fun translateNow(text: String, source: String, target: String,
                             context: String = "", caption: Boolean = false): String {
        checkCurrent()
        if (text.isBlank()) return ""
        val actual by lazy { if (source == "auto" && (!aiEnabled || needsSource)) detect(text) else source }
        val client by lazy { translator(actual, target).also { prepare(it) } }
        return terms.translate(text) { raw ->
            checkCurrent()
            if (raw.none { it.isLetter() } || actual == target) return@translate raw
            val fragment = if (caption && contextual && raw == text) options.caption(raw, source) else raw
            cache.get(fragment, actual, target, context) ?: run {
                val value = if (aiEnabled) {
                    val observation = if (contextual && raw == text)
                        options.observationLine(fragment,actual,target) else null
                    val task = if (observation != null) OBSERVATION_TASK
                        else withScene(options.task(actual,target,hasScene=context.isNotBlank()), context)
                    val current = workerToken
                    AiText.parts(observation ?: fragment, 280).joinToString(" ") { part ->
                        checkCurrent()
                        val cancelled = { closed || generation.get() != current }
                        val input = part.trim()
                        val body = translationInput(input,actual,target,useDraft,
                            prefs.getBoolean("modelConsent",false), ::detect, ::installedPacks) { from, to ->
                            awaitTask(translator(from,to).translate(input), 15)
                        }
                        if (input.isBlank()) "" else localGenerator?.invoke(task,body,cancelled)
                            ?: OnDeviceAi.generate(app,task,body,cancelled,TranslationPair(actual,target))
                    }.trim()
                } else awaitTask(client.translate(fragment), 90)
                checkCurrent()
                cache.put(fragment, actual, target, value, context)
                value
            }
        }
    }

    private fun <T> submit(done: (T) -> Unit, failed: (String) -> Unit, packDownload: Boolean = false, action: () -> T) {
        if (closed) return
        val token = generation.get()
        val request = Request(prefs.all)
        val snapshot = request.key
        worker.execute {
            if(closed || token != generation.get()) return@execute
            try {
                workerToken = token
                if (workerSettings != snapshot) {
                    cache.clear()
                    options = request.options
                    terms = Glossary(decodeTerms(request.glossary))
                    aiEnabled = request.useModel
                    needsSource = request.needsSource
                    contextual = request.contextual
                    draftLanguages = null
                    useDraft = aiEnabled && localGenerator == null &&
                        ModelStore.selected(app)?.name?.startsWith("qwen",ignoreCase = true) == true
                    workerSettings = snapshot
                }
                checkCurrent()
                val result = action()
                main.post {
                    if (!closed && generation.get() == token) {
                        if (packDownload || signature() == snapshot) done(result)
                        else failed("번역 설정이 바뀌었습니다. 다시 시도해 주세요.")
                    }
                }
            } catch (e: Exception) {
                val reason = if(aiEnabled) e.message ?: "AI 번역 실패"
                    else e.cause?.message ?: e.message ?: "처리에 실패했습니다. 다시 시도하세요."
                main.post { if (!closed && generation.get() == token) failed(reason) }
            }
        }
    }

    fun translate(text: String, source: String, target: String, done: (String) -> Unit, failed: (String) -> Unit) =
        submit(done, failed) { translateNow(text, source, target) }

    fun sourceLanguage(text:String,done:(String)->Unit,failed:(String)->Unit)=
        submit(done,failed){detect(text)}

    fun download(source: String, target: String, done: (String) -> Unit, failed: (String) -> Unit) =
        submit(done, failed, packDownload = true) {
            require(source != "auto") { "다운로드할 원본 언어를 먼저 선택하세요." }
            if (source != target) prepare(translator(source, target), explicitDownload = true)
            "오프라인 번역 준비 완료"
        }

    fun translateRegions(regions:List<TranslationBlock>,source:String,target:String,done:(List<TranslationBlock>)->Unit,failed:(String)->Unit)=
        submit(done,failed) {
            val lines = regions.map { it.original }
            regions.mapIndexed { index, block ->
                block.copy(translated=translateNow(block.original,source,target,scene(lines,index),caption=true))
            }
        }

    fun translatePoint(block: TranslationBlock, nearby: List<TranslationBlock>, source: String, target: String,
                       done: (String) -> Unit, failed: (String) -> Unit) = submit(done, failed) {
        val ordered = nearby.sortedWith(compareBy({ it.bounds.top }, { it.bounds.left }))
        val index = ordered.indexOf(block)
        val context = if (index < 0) "" else scene(ordered.map { it.original }, index)
        translateNow(block.original, source, target, context, caption = index >= 0)
    }

    fun recognize(bitmap: Bitmap, script: String, source: String, target: String,
                  done: (List<TranslationBlock>) -> Unit, failed: (String) -> Unit) = submit(done, failed) {
        readBlocks(bitmap,script,source,target,false,false)
    }

    /** Keep the final callback atomic for history, but let a full-screen viewer read as we go. */
    fun recognizeFull(
        bitmap: Bitmap, script: String, source: String, target: String,
        progress: (List<TranslationBlock>) -> Unit, done: (List<TranslationBlock>) -> Unit,
        failed: (String) -> Unit, content: PixelRegion? = null, onLayout: ((List<Rect>) -> Unit)? = null
    ) = submit(done, failed) {
        val token = workerToken
        val key = workerSettings
        if (aiEnabled && localGenerator == null) {
            OnDeviceAi.preload(app) { closed || generation.get() != token }
        }
        var lastUpdate: Long? = null
        val layout = onLayout?.let { publish ->
            { boxes: List<Rect> ->
                main.post {
                    if (!closed && generation.get() == token && key == signature()) publish(boxes)
                }
                Unit
            }
        }
        readBlocks(bitmap, script, source, target, false, false, content, layout) { partial ->
            val now = android.os.SystemClock.elapsedRealtime()
            if (lastUpdate?.let { now - it >= 200 } != false) {
                lastUpdate = now
                val snapshot = partial.toList()
                main.post {
                    if (!closed && generation.get() == token && key == signature()) progress(snapshot)
                }
            }
        }
    }

    fun scan(bitmap:Bitmap,script:String,words:Boolean,done:(List<TranslationBlock>)->Unit,failed:(String)->Unit,
             trustedOnly: Boolean = false) =
        submit(done,failed){readBlocks(bitmap,script,"auto","",true,words,trustedOnly=trustedOnly)}

    private fun readBlocks(
        bitmap: Bitmap, script: String, source: String, target: String, raw: Boolean, words: Boolean,
        content: PixelRegion? = null, onLayout: ((List<Rect>) -> Unit)? = null,
        trustedOnly: Boolean = !raw, progress: ((List<TranslationBlock>) -> Unit)? = null
    ): List<TranslationBlock> {
        val scripts = if (script == "multi") listOf("latin", "ko", "ja", "zh", "hi") else listOf(script)
        val observations = mutableListOf<OcrObservation>()
        for (strip in PageGeometry.strips(bitmap.height)) {
            checkCurrent()
            val tile = Bitmap.createBitmap(bitmap, 0, strip.first, bitmap.width, strip.last - strip.first + 1)
            val scale=if(prefs.getBoolean("enhance",false) && tile.width<=1400 && tile.height<=2000) 2 else 1
            val input=if(scale==1)tile else Bitmap.createScaledBitmap(tile,tile.width*scale,tile.height*scale,true)
            val image = InputImage.fromBitmap(input, 0)
            // On timeout the native task still owns tile; do not recycle it in a finally block.
            // Independent clients can overlap. Register each native task before awaiting any
            // of them, and retain script order so overlapping OCR candidates rank as before.
            val pairs = scripts.chunked(if (progress != null) 2 else 1)
            for (group in pairs) {
                checkCurrent()
                val tasks = group.map { track(recognizer(it).process(image)) }
                for ((index, job) in tasks.withIndex()) {
                    val recognized = Tasks.await(job, 60, TimeUnit.SECONDS)
                    for (block in recognized.textBlocks) {
                        fun add(text:String, box:Rect?, confidence: Float = 0f) {
                            if(box==null || text.isBlank())return
                            val region = Rect(box.left/scale,box.top/scale+strip.first,
                                (box.right+scale-1)/scale,(box.bottom+scale-1)/scale+strip.first)
                            observations.add(OcrObservation(text, region, group[index], confidence))
                        }
                        if (!words) {
                            val confidence = if (trustedOnly) block.lines.maxOfOrNull { it.confidence } ?: 0f else 0f
                            add(block.text, block.boundingBox, confidence)
                        } else for (line in block.lines) for (element in line.elements)
                            add(element.text, element.boundingBox, element.confidence)
                    }
                }
            }
            if(input!==tile)input.recycle()
            if (tile !== bitmap) tile.recycle()
        }
        if (content != null) {
            observations.removeAll { (_, box) -> box.centerY() !in content.top until content.bottom ||
                box.centerX() !in content.left until content.right }
        }
        checkCurrent()
        val blocks = when {
            !trustedOnly -> observations.map { it.text to it.bounds }
            progress != null -> trustedOcr(bitmap, observations).filter { it.first.any(Char::isLetter) }
            else -> trustedOcr(bitmap, observations)
        }
        val accepted = mutableListOf<TranslationBlock>()
        val inferLanguage = source=="auto" || prefs.getBoolean("smartLanguage",false)
        val inferred = if(!raw && inferLanguage && blocks.isNotEmpty()) {
            try{detect(blocks.take(40).joinToString(" "){it.first}.take(700))}catch(_:IllegalArgumentException){null}
        } else null
        val koreanOutput = !raw && aiEnabled && target == "ko"
        val found = ocrCandidates(blocks, koreanOutput)
        val sorted = if (progress == null && (raw || !contextual)) found
            else found.sortedWith(compareBy({ it.second.top }, { it.second.left }))
        val ordered = if (!raw && contextual && options.manga && script == "multi")
            mergeCaptionRows(sorted, options.spelling && options.voice != 4) else sorted
        val lines = ordered.map { it.first }
        onLayout?.invoke(ordered.map { Rect(it.second) })
        fun append(text: String, value: String, box: Rect) {
            accepted.add(TranslationBlock(text, value, Rect(box)))
            if (progress != null && accepted.size < ordered.size && text.trim() != value.trim()) {
                checkCurrent()
                progress(accepted)
            }
        }
        for ((index, item) in ordered.withIndex()) {
            val (text, box) = item
            checkCurrent()
            if(raw){accepted.add(TranslationBlock(text,"",Rect(box)));continue}
            if (text.none(Char::isLetter)) {
                accepted.add(TranslationBlock(text,text,Rect(box)))
                continue
            }
            val context = scene(lines, index)
            if (koreanOutput && text.any { it in '가'..'힣' }) {
                val translated = translateMixedBlock(text, terms) { translateNow(it, source, target, context, true) }
                append(text,translated,box)
                continue
            }
            val fallback = if(source == "auto" && !aiEnabled) target else source
            val lang=if(inferLanguage) {
                if(text.none { it.isLetter() })target
                else if(text.length<14 && inferred!=null)inferred
                else try{ detect(text) }catch(_:IllegalArgumentException){inferred ?: fallback}
            } else source
            append(text,translateNow(text,lang,target,context,caption=true),box)
        }
        return accepted.sortedWith(compareBy({ it.bounds.top }, { it.bounds.left }))
    }

    override fun close() {
        if(closed) return
        closed = true
        cancelPending()
        // A timed-out await does not cancel its ML task. Dispose only after the tasks actually finish.
        worker.execute {
            val tasks=synchronized(activeTasks) { activeTasks.toList() }
            Tasks.whenAllComplete(tasks).addOnCompleteListener(worker) {
                recognizers.values.forEach { it.close() }
                translators.values.forEach { it.close() }
                identifier.close()
                cache.clear()
                worker.shutdown()
            }
        }
    }
}
