package com.seojun.screentranslator

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.view.Gravity
import android.widget.*
import java.util.concurrent.Executors
import android.graphics.Rect
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import org.json.JSONArray
import org.json.JSONObject

/** Local reader: one decoded page and its translated blocks at a time. */
class MangaActivity : Activity() {
    private val assistant=AssistantClient()

    private val io = Executors.newSingleThreadExecutor()
    private lateinit var engine: TranslationEngine
    private lateinit var status: TextView
    private var document: MangaDocument? = null // IO thread only
    private var image: Bitmap? = null
    private var page = 0
    private var pageCount = 0
    private var busy = false
    private var token = 0
    private var blocks = emptyList<TranslationBlock>()
    private var uris = arrayListOf<String>()
    private var bookTitle = ""
    private val fromTab get() = intent.hasExtra("bookId") || intent.hasExtra("importType")
    private val prefs by lazy { getSharedPreferences("settings", MODE_PRIVATE) }
    private val dark by lazy {
        val night = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
        prefs.getBoolean("dark", night == android.content.res.Configuration.UI_MODE_NIGHT_YES)
    }

    override fun onCreate(state: Bundle?) {
        setTheme(if (dark) R.style.AppThemeDark else R.style.AppTheme)
        super.onCreate(state)
        engine = TranslationEngine(this)
        render()
        val restored = state?.getStringArrayList("uris")
        val id = state?.getString("bookId") ?: intent.getStringExtra("bookId")
        if (!restored.isNullOrEmpty()) open(restored.map(Uri::parse), state.getInt("page"))
        else if (id != null) {
            val entry = LibraryShelf.read(recent()).firstOrNull { it.id == id }
            val files = (entry?.uris ?: listOf(id)).map(Uri::parse)
            open(files, entry?.page ?: 0, entry?.title.orEmpty())
        } else if (state == null && intent.hasExtra("importType")) choose(intent.getStringExtra("importType"))
    }

    private fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
    private val shelf by lazy {getSharedPreferences("shelf",MODE_PRIVATE)}
    private var autoRead=false
    private fun button(text: String, action: () -> Unit) = Button(this).apply {
        this.text=text; isAllCaps=false; minWidth=0; minimumWidth=0; textSize=14f
        setPadding(dp(5),dp(8),dp(5),dp(8))
        setTextColor(if (dark) 0xffd9a473.toInt() else 0xff754317.toInt())
        background=GradientDrawable().apply{setColor(0x2210b981);cornerRadius=dp(14).toFloat()}
        setOnClickListener{action()}
    }
    private fun LinearLayout.action(name:String,action:()->Unit) {
        addView(button(name,action),LinearLayout.LayoutParams(0,dp(46),1f).apply{marginEnd=dp(4)})
    }
    private fun recent()=JSONArray(shelf.getString("recent","[]"))
    private fun saveBook(){
        if(uris.isEmpty())return
        val list=LibraryShelf.save(recent(), LibraryShelf.Entry(uris, page, pageCount, bookTitle))
        shelf.edit().putString("recent",list.toString()).apply()
    }
    private fun library(root:LinearLayout){
        val scroll=ScrollView(this)
        val body=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        scroll.addView(body);root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        fun heading(str:String)=body.addView(TextView(this).apply{
            text=str;textSize=20f;setTypeface(null,Typeface.BOLD);setPadding(dp(6),dp(20),0,dp(10))
        })
        heading("샘플 만화")
        val covers=LinearLayout(this)
        val recent=recent()
        for(lang in listOf("en","ja")){
            val uri="sample://"+lang
            val pos=(0 until recent.length()).map{recent.getJSONObject(it)}.firstOrNull{it.getJSONArray("uris").getString(0)==uri}?.getInt("page") ?: 0
            val card=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(5),0,dp(5),0)}
            val thumb=assets.open("sample_manga/$lang/00.webp").use{android.graphics.BitmapFactory.decodeStream(it,null,android.graphics.BitmapFactory.Options().apply{inSampleSize=4})}
            val cover=ImageView(this).apply{
                setImageBitmap(thumb);adjustViewBounds=true;contentDescription=if(lang=="en")"The Last Pudding" else "最後のプリン"
                setOnClickListener{if(!busy)open(listOf(Uri.parse(uri)),pos)}
            }
            card.addView(cover,LinearLayout.LayoutParams(-1,-2))
            card.addView(button((if(lang=="en")"영어" else "일본어")+" · ${pos+1} / 13"){cover.performClick()})
            covers.addView(card,LinearLayout.LayoutParams(0,-2,1f))
        }
        body.addView(covers)
        body.addView(TextView(this).apply{text="© BubbleRead · All rights reserved.";textSize=12f;gravity=Gravity.CENTER})
        heading("최근 읽은 문서")
        var shown=0
        for(i in 0 until recent.length()){
            val entry=recent.getJSONObject(i)
            val items=entry.getJSONArray("uris")
            val files=(0 until items.length()).map{Uri.parse(items.getString(it))}
            if(files.first().scheme=="sample")continue
            shown++
            val pos=entry.getInt("page")
            val title=files.first().lastPathSegment.orEmpty().substringAfterLast('/')
            val openButton=button("$title   ${pos+1} / ${entry.getInt("count")}"){if(!busy)open(files,pos)}
            openButton.setOnLongClickListener {
                AlertDialog.Builder(this).setMessage("최근 목록에서 제외할까요? 원본은 유지됩니다.").setNegativeButton("취소",null)
                    .setPositiveButton("제외"){_,_->recent.remove(i);shelf.edit().putString("recent",recent.toString()).apply();render()}.show()
                true
            }
            body.addView(openButton,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(8)})
        }
        if(shown==0)body.addView(TextView(this).apply{text="이미지, PDF 또는 CBZ를 열면 읽은 위치를 기억합니다."})
    }
    private fun render() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(16, 16, 16, 16) }
        root.setOnApplyWindowInsetsListener { view, insets ->
            @Suppress("DEPRECATION")
            view.setPadding(16 + insets.systemWindowInsetLeft, 16 + insets.systemWindowInsetTop, 16 + insets.systemWindowInsetRight, 16 + insets.systemWindowInsetBottom)
            insets
        }
        val top=LinearLayout(this)
        top.action(if(image==null)"‹ 홈" else "‹ 서재"){if(!busy){if(image==null)finish() else closeBook()}}
        top.action("파일 열기"){if(!busy)choose()}
        if(image!=null)top.action(if(autoRead)"자동 번역 켜짐" else "자동 번역"){if(!busy){autoRead=!autoRead;render();if(autoRead&&blocks.isEmpty())translate()}}
        root.addView(top)
        status = TextView(this).apply { textSize = 16f; text = if (busy) "처리 중…" else if (pageCount > 0) "${page + 1} / $pageCount" else "만화 서재 · 기본 번역은 기기에서 처리합니다." }
        status.setPadding(dp(8),dp(10),dp(8),dp(8))
        if(uris.firstOrNull()?.startsWith("sample:")==true)status.append("   ·   © BubbleRead")
        root.addView(status)
        if(image==null){
            if(!busy)library(root)
            setContentView(root);root.requestApplyInsets();return
        }
        val actions = LinearLayout(this).apply { gravity = Gravity.CENTER }
        actions.action("이전"){if(!busy&&page>0) load(page-1)}
        actions.action(if(blocks.isEmpty())"번역" else "번역문"){if(!busy){
            if(blocks.isEmpty())translate() else AlertDialog.Builder(this).setTitle("번역문").setMessage(blocks.joinToString("\n\n"){it.original+"\n"+it.translated})
                .setPositiveButton("확인",null).setNeutralButton("복사"){_,_->getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("번역",blocks.joinToString("\n"){it.translated}))}.show()
        }}
        if(blocks.isNotEmpty())actions.action("AI 문맥"){if(!busy)contextPage()}
        actions.action("다음"){if(!busy&&page+1<pageCount)load(page+1)}
        root.addView(actions)
        root.addView(SeekBar(this).apply{
            max=pageCount-1;progress=page;isEnabled=!busy && max>0
            setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                override fun onStartTrackingTouch(bar:SeekBar)=Unit
                override fun onProgressChanged(bar:SeekBar,n:Int,user:Boolean){if(user)status.text="${n+1} / $pageCount"}
                override fun onStopTrackingTouch(bar:SeekBar){if(!busy)load(bar.progress)}
            })
        })
        val scroll = ScrollView(this)
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(body); root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        image?.let { bitmap ->
            val width = (resources.displayMetrics.widthPixels - 32).coerceAtLeast(1)
            val height = (width.toLong() * bitmap.height / bitmap.width).coerceAtLeast(300).coerceAtMost(64000).toInt()
            if (blocks.isEmpty()) body.addView(ImageView(this).apply { setImageBitmap(bitmap); scaleType = ImageView.ScaleType.FIT_CENTER }, LinearLayout.LayoutParams(-1, height))
            else body.addView(ImageTranslationView(this, bitmap, blocks), LinearLayout.LayoutParams(-1, height))
        }
        setContentView(root); root.requestApplyInsets()
    }

    private fun choose(kind: String? = null) {
        if (kind == "folder") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), 11)
            return
        }
        val archives = arrayOf("application/zip", "application/x-cbz", "application/vnd.comicbook+zip", "application/octet-stream")
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            type = "*/*"; addCategory(Intent.CATEGORY_OPENABLE)
            putExtra(Intent.EXTRA_MIME_TYPES, when (kind) {
                "archive" -> archives
                "pdf" -> arrayOf("application/pdf")
                else -> archives + arrayOf("image/*", "application/pdf")
            })
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, kind == null || kind == "all")
        }, 10)
    }

    @Deprecated("Framework document picker callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode !in 10..11) return
        if (resultCode != RESULT_OK || data == null) {
            if (fromTab && image == null) finish()
            return
        }
        if (requestCode == 11) {
            val tree = data.data ?: return
            runCatching { contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            busy = true
            render()
            val stamp = ++token
            io.execute {
                try {
                    val id = DocumentsContract.getTreeDocumentId(tree)
                    val list = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
                    val files = linkedMapOf<Uri, String>()
                    val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    contentResolver.query(list, columns, null, null, null)?.use { rows ->
                        while (rows.moveToNext()) {
                            if (rows.getString(1)?.startsWith("image/") == true) {
                                val uri = DocumentsContract.buildDocumentUriUsingTree(tree, rows.getString(0))
                                files[uri] = rows.getString(2) ?: rows.getString(0)
                            }
                        }
                    }
                    require(files.isNotEmpty()) { "이 폴더에 지원되는 이미지가 없습니다." }
                    val folder = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                    val title = displayName(folder).ifBlank { files.values.first() }
                    val uris = files.keys.toList()
                    runOnUiThread { if (!isDestroyed && token == stamp) open(uris, 0, title, files) }
                } catch (e: Exception) { failed(stamp, e.message ?: "이미지 폴더를 열 수 없습니다.") }
            }
            return
        }
        val selected = data.clipData?.let { clip -> (0 until clip.itemCount).map { clip.getItemAt(it).uri } } ?: listOfNotNull(data.data)
        if (selected.isNotEmpty()) {
            selected.forEach{uri->runCatching{contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)}}
            open(selected,0)
        }
    }

    private fun displayName(uri: Uri): String = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull().orEmpty()

    private fun open(selected: List<Uri>, index: Int, title: String = "", folderImages: Map<Uri, String>? = null) {
        busy = true; render()
        val request = ++token
        io.execute {
            try {
                val name = if (title.isBlank() && selected.first().scheme == "content")
                    displayName(selected.first()) else title
                val next = MangaDocument.open(applicationContext, selected, folderImages)
                val position = index.coerceIn(0, next.count - 1)
                val bitmap = try { next.page(position) } catch (e: Exception) { next.close(); throw e }
                document?.close(); document = next
                val count = next.count
                runOnUiThread {
                    if (isDestroyed || request != token) { bitmap.recycle(); return@runOnUiThread }
                    uris = ArrayList(selected.map(Uri::toString)); pageCount = count; bookTitle = name
                    show(bitmap, position)
                }
            } catch (e: Exception) { failed(request, e.message ?: "문서를 열 수 없습니다.") }
        }
    }

    private fun load(index: Int) {
        busy = true; render()
        val request = ++token
        io.execute {
            try {
                val bitmap = document?.page(index) ?: error("문서를 다시 열어주세요.")
                runOnUiThread {
                    if (isDestroyed || request != token) { bitmap.recycle(); return@runOnUiThread }
                    show(bitmap, index)
                }
            } catch (e: Exception) { failed(request, e.message ?: "페이지를 읽지 못했습니다.") }
        }
    }

    private fun show(bitmap: Bitmap, index: Int) {
        image = bitmap; page = index; blocks = emptyList(); busy = false;saveBook();render()
        if(autoRead)translate()
        // Do not recycle the previous bitmap: a timed-out native OCR task can still own it.
    }

    private fun translate() {
        if (busy) return
        val bitmap = image ?: return
        if (!prefs.getBoolean("modelConsent", false)) {
            AlertDialog.Builder(this).setTitle("번역 모델 다운로드")
                .setMessage("Google에서 언어 모델을 다운로드합니다. 이미지와 텍스트는 전송하지 않습니다. Wi-Fi 설정을 따릅니다.")
                .setNegativeButton("취소", null).setPositiveButton("동의") { _, _ -> prefs.edit().putBoolean("modelConsent", true).apply(); translate() }.show()
            return
        }
        busy = true; render()
        val request = ++token
        val lang=uris.firstOrNull()?.takeIf{it.startsWith("sample:")}?.substringAfter("://")
        val success:(List<TranslationBlock>)->Unit=done@{result->
            if (isDestroyed || request != token) return@done
            blocks = result; busy = false; render()
            if(result.isEmpty())status.text="인식된 글자가 없습니다."
        }
        val target=prefs.getString("target","ko")!!
        if(lang!=null){
            val json=assets.open("sample_manga/$lang/ocr.json").bufferedReader().use{it.readText()}
            val regions=JSONObject(json).getJSONArray("pages").getJSONObject(page).getJSONArray("regions")
            val items=(0 until regions.length()).map{i->
                val r=regions.getJSONObject(i)
                val b=r.getJSONArray("bounds")
                TranslationBlock(r.getString("text"),"",Rect((b.getDouble(0)*bitmap.width).toInt(),(b.getDouble(1)*bitmap.height).toInt(),(b.getDouble(2)*bitmap.width).toInt(),(b.getDouble(3)*bitmap.height).toInt()))
            }
            engine.translateRegions(items,lang,target,success){failed(request,it)}
        }else engine.recognize(bitmap,prefs.getString("script","multi")!!,prefs.getString("source","auto")!!,target,success){failed(request,it)}
    }

    private fun closeBook(){
        if (fromTab) { finish(); return }
        token++;busy=false;blocks=emptyList();uris.clear();pageCount=0;image=null;autoRead=false
        io.execute{document?.close();document=null};render()
    }
    @Deprecated("Framework navigation")
    override fun onBackPressed(){if(image!=null)closeBook()else finish()}

    private fun contextPage(){
        val original=blocks
        val lines=JSONObject()
        original.forEachIndexed{i,block->lines.put("b$i",block.original)}
        val language=java.util.Locale.forLanguageTag(prefs.getString("target","ko")!!).getDisplayLanguage(java.util.Locale.ENGLISH)
        AlertDialog.Builder(this).setTitle("페이지 문맥 번역")
            .setMessage("현재 페이지의 원문 ${original.size}개를 로컬 Ollama(qwen3.5:4b)에 보내 자연스럽게 다시 번역합니다. 그림은 전송하지 않습니다.")
            .setNegativeButton("취소",null).setPositiveButton("보내기"){_,_->
                busy=true;render()
                val stamp=++token
                assistant.worker.execute {
                    val revised=runCatching{
                        val out=JSONObject(assistant.run("Translate every string in the following JSON comic page into $language. Use all neighboring lines to resolve dialogue and pronouns. Return just one JSON object preserving exactly the input keys with translated string values.",lines.toString(),null,emptyList(),true))
                        original.mapIndexed{i,b->
                            val value=out.get("b$i")
                            check(value is String && value.isNotBlank())
                            b.copy(translated=value)
                        }
                    }
                    runOnUiThread{
                        if(stamp!=token||isDestroyed)return@runOnUiThread
                        busy=false
                        blocks=revised.getOrDefault(original)
                        render()
                        status.text=if(revised.isSuccess)"AI 문맥 번역 · ${page+1} / $pageCount"+if(uris.firstOrNull()?.startsWith("sample:")==true)" · © BubbleRead" else "" else "로컬 AI 응답을 확인하지 못해 기존 번역을 유지했습니다."
                    }
                }
            }.show()
    }
    private fun failed(request: Int, message: String) = runOnUiThread {
        if (!isDestroyed && request == token) { busy = false; render(); status.text = message }
    }

    override fun onSaveInstanceState(out: Bundle) {
        // The complete URI list is already in the shelf; keep large folders out of Binder.
        out.putString("bookId", uris.firstOrNull())
        super.onSaveInstanceState(out)
    }

    override fun onDestroy() {
        assistant.close()
        token++; engine.close(); image = null
        io.execute { document?.close(); document = null }; io.shutdown()
        super.onDestroy()
    }
}
