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

internal fun readTerms(settings: android.content.SharedPreferences): Map<String, String> {
    val data = org.json.JSONObject(settings.getString("glossary", "{}") ?: "{}")
    return data.keys().asSequence().associateWith { data.getString(it) }
}

/** All ML work is serialized off the UI thread. No input content is sent to a server. */
class TranslationEngine(context: Context) : AutoCloseable {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val identifier = LanguageIdentification.getClient()
    private val cache = TranslationCache(400)
    private val translators = mutableMapOf<String, Translator>()
    private val recognizers = mutableMapOf<String, TextRecognizer>()
    @Volatile private var closed = false
    private val activeTasks = java.util.Collections.synchronizedSet(mutableSetOf<Task<*>>())

    private fun <T> awaitTask(task: Task<T>, seconds: Long): T {
        activeTasks.add(task)
        task.addOnCompleteListener { activeTasks.remove(task) }
        return Tasks.await(task,seconds,TimeUnit.SECONDS)
    }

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

    private fun prepare(client: Translator) {
        if (!prefs.getBoolean("modelConsent", false)) {
            throw IllegalStateException("설정에서 번역 모델 다운로드에 동의한 후 다시 시도하세요.")
        }
        val conditions = DownloadConditions.Builder().apply {
            if (prefs.getBoolean("wifiOnly", true)) requireWifi()
        }.build()
        awaitTask(client.downloadModelIfNeeded(conditions), 180)
    }

    private fun translateNow(text: String, source: String, target: String): String {
        if (text.isBlank()) return ""
        val glossary = Glossary(readTerms(prefs))
        // Detect the entire sentence once, even if a protected name splits it into fragments.
        val actual by lazy { if (source == "auto") detect(text) else source }
        val client by lazy { translator(actual, target).also(::prepare) }
        return glossary.translate(text) { fragment ->
            if (closed) throw IllegalStateException("처리가 종료되었습니다.")
            if (actual == target) fragment
            else cache.get(fragment, actual, target) ?: awaitTask(client.translate(fragment), 90)
                .also { cache.put(fragment, actual, target, it) }
        }
    }

    private fun <T> submit(done: (T) -> Unit, failed: (String) -> Unit, action: () -> T) {
        if (closed) return
        worker.execute {
            if(closed) return@execute
            try {
                val result = action()
                main.post { if (!closed) done(result) }
            } catch (e: Exception) {
                val reason = e.cause?.message ?: e.message ?: "처리에 실패했습니다. 다시 시도하세요."
                main.post { if (!closed) failed(reason) }
            }
        }
    }

    fun translate(text: String, source: String, target: String, done: (String) -> Unit, failed: (String) -> Unit) =
        submit(done, failed) { translateNow(text, source, target) }

    fun sourceLanguage(text:String,done:(String)->Unit,failed:(String)->Unit)=
        submit(done,failed){detect(text)}

    fun download(source: String, target: String, done: (String) -> Unit, failed: (String) -> Unit) =
        submit(done, failed) {
            require(source != "auto") { "다운로드할 원본 언어를 먼저 선택하세요." }
            if (source != target) prepare(translator(source, target))
            "오프라인 번역 준비 완료"
        }

    fun translateRegions(regions:List<TranslationBlock>,source:String,target:String,done:(List<TranslationBlock>)->Unit,failed:(String)->Unit)=
        submit(done,failed){regions.map{if(closed)error("종료됨");it.copy(translated=translateNow(it.original,source,target))}}

    fun recognize(bitmap: Bitmap, script: String, source: String, target: String,
                  done: (List<TranslationBlock>) -> Unit, failed: (String) -> Unit) = submit(done, failed) {
        readBlocks(bitmap,script,source,target,false,false)
    }

    fun scan(bitmap:Bitmap,script:String,words:Boolean,done:(List<TranslationBlock>)->Unit,failed:(String)->Unit) =
        submit(done,failed){readBlocks(bitmap,script,"auto","",true,words)}

    private fun readBlocks(bitmap:Bitmap,script:String,source:String,target:String,raw:Boolean,words:Boolean):List<TranslationBlock>{
        val scripts = if (script == "multi") listOf("latin", "ko", "ja", "zh", "hi") else listOf(script)
        val blocks = mutableListOf<Pair<String, Rect>>()
        for (strip in PageGeometry.strips(bitmap.height)) {
            if (closed) throw IllegalStateException("처리가 종료되었습니다.")
            val tile = Bitmap.createBitmap(bitmap, 0, strip.first, bitmap.width, strip.last - strip.first + 1)
            val scale=if(prefs.getBoolean("enhance",false) && tile.width<=1400 && tile.height<=2000) 2 else 1
            val input=if(scale==1)tile else Bitmap.createScaledBitmap(tile,tile.width*scale,tile.height*scale,true)
            val image = InputImage.fromBitmap(input, 0)
            // On timeout the native task still owns tile; do not recycle it in a finally block.
            for (alphabet in scripts) {
                if (closed) throw IllegalStateException("처리가 종료되었습니다.")
                val recognized = awaitTask(recognizer(alphabet).process(image), 60)
                for (block in recognized.textBlocks) {
                    fun add(text:String, box:Rect?) {
                        if(box==null || text.isBlank())return
                        blocks.add(text to Rect(box.left/scale,box.top/scale+strip.first,
                            (box.right+scale-1)/scale,(box.bottom+scale-1)/scale+strip.first))
                    }
                    if(!words) add(block.text,block.boundingBox)
                    else for(line in block.lines)for(element in line.elements)add(element.text,element.boundingBox)
                }
            }
            if(input!==tile)input.recycle()
            if (tile !== bitmap) tile.recycle()
        }
        val accepted = mutableListOf<TranslationBlock>()
        val inferLanguage = source=="auto" || prefs.getBoolean("smartLanguage",false)
        val inferred = if(!raw && inferLanguage && blocks.isNotEmpty()) {
            try{detect(blocks.take(40).joinToString(" "){it.first}.take(700))}catch(_:IllegalArgumentException){null}
        } else null
        for ((text, box) in blocks.sortedByDescending { it.first.length }) {
            if (closed) throw IllegalStateException("처리가 종료되었습니다.")
            if (accepted.any { prior ->
                val intersection = Rect(prior.bounds)
                intersection.intersect(box) && intersection.width().toLong() * intersection.height() >
                    minOf(prior.bounds.width().toLong() * prior.bounds.height(), box.width().toLong() * box.height()) * 0.65
            }) continue
            if(raw){accepted.add(TranslationBlock(text,"",Rect(box)));continue}
            val fallback = if(source == "auto") target else source
            val lang=if(inferLanguage) {
                if(text.none { it.isLetter() })target
                else if(text.length<14 && inferred!=null)inferred
                else try{ detect(text) }catch(_:IllegalArgumentException){inferred ?: fallback}
            } else source
            accepted.add(TranslationBlock(text, translateNow(text, lang, target), Rect(box)))
        }
        return accepted.sortedWith(compareBy({ it.bounds.top }, { it.bounds.left }))
    }

    override fun close() {
        if(closed) return
        closed = true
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
