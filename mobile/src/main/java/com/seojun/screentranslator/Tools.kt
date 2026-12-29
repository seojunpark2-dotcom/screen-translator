package com.seojun.screentranslator

import android.app.*
import android.appwidget.*
import android.content.*
import android.os.*
import android.service.quicksettings.TileService
import android.view.ViewGroup
import android.webkit.*
import android.widget.*
import org.json.JSONArray

private fun Context.shortcut() = PendingIntent.getActivity(this, 82,
    Intent(this,MainActivity::class.java).setAction("translator.TEXT")
        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

class TranslatorTile : TileService() {
    @Suppress("DEPRECATION")
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated") // Intent overload only on SDK < 34
    override fun onClick() {
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(shortcut())
        else startActivityAndCollapse(Intent(this,MainActivity::class.java)
            .setAction("translator.TEXT").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

class TranslatorWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val views = RemoteViews(context.packageName,R.layout.translator_widget)
        views.setOnClickPendingIntent(R.id.openTranslator,context.shortcut())
        ids.forEach { manager.updateAppWidget(it,views) }
    }
}

class ReaderActivity : Activity() {
    private lateinit var web: WebView
    private var session = 0
    private lateinit var engine: TranslationEngine
    override fun onCreate(state: Bundle?) {
        val night = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
        if (getSharedPreferences("settings",MODE_PRIVATE).getBoolean("dark", night == android.content.res.Configuration.UI_MODE_NIGHT_YES))
            setTheme(R.style.AppThemeDark)
        super.onCreate(state)
        engine=TranslationEngine(this)
        val layout=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
        layout.setOnApplyWindowInsetsListener { v,i ->
            @Suppress("DEPRECATION")
            v.setPadding(i.systemWindowInsetLeft,i.systemWindowInsetTop,i.systemWindowInsetRight,i.systemWindowInsetBottom)
            i
        }
        val address=EditText(this).apply { hint="https://example.org"; isSingleLine=true; inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI }
        val bookmarks=getSharedPreferences("bookmarks",MODE_PRIVATE)
        val bar=LinearLayout(this)
        val result=TextView(this).apply { setTextIsSelectable(true); textSize=17f; setPadding(24,12,24,12) }
        val panel=ScrollView(this).apply { addView(result); visibility=android.view.View.GONE }
        val imageAction = Button(this).apply {
            text = "이미지 번역"
            minimumWidth = 0
            minWidth = 0
        }
        web=WebView(this).apply {
            settings.allowFileAccess=false
            settings.allowContentAccess=false
            settings.javaScriptEnabled=true
            settings.mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW
            webViewClient=object:WebViewClient(){
                override fun shouldInterceptRequest(view:WebView,request:WebResourceRequest):WebResourceResponse? {
                    if(request.url.scheme!="https")return WebResourceResponse("text/plain","UTF-8",java.io.ByteArrayInputStream(byteArrayOf()))
                    return null
                }
                override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest)=request.url.scheme!="https"
                override fun onPageStarted(view:WebView,url:String,icon:android.graphics.Bitmap?){
                    session++; address.setText(url);panel.visibility=android.view.View.GONE
                    imageAction.text = "이미지 번역"
                }
                override fun onPageFinished(view: WebView, url: String) {
                    // Detection only. No page pixels are read until the user requests OCR.
                    val observed = session
                    val handler = Handler(Looper.getMainLooper()) { message ->
                        if (observed == session && message.arg1 == 1) imageAction.text = "이미지 번역 ✓"
                        true
                    }
                    view.documentHasImages(handler.obtainMessage())
                }
            }
        }
        bar.addView(address,LinearLayout.LayoutParams(0,-2,1f))
        bar.addView(Button(this).apply { text="열기";setOnClickListener {
            val url=address.text.toString().trim().let { if("://" in it) it else "https://$it" }
            val uri=android.net.Uri.parse(url)
            if(uri.scheme=="https" && !uri.host.isNullOrBlank()) web.loadUrl(url)
            else address.error="HTTPS 주소를 입력하세요"
        } })
        bar.addView(Button(this).apply{
            text="★";minWidth=0;minimumWidth=0;contentDescription="북마크"
            setOnClickListener {
                val urls=bookmarks.getStringSet("urls",emptySet()).orEmpty()
                val page=web.url?.takeIf{it.startsWith("https://")}
                val entries=urls.sorted()
                val choices=listOf(if(page in urls)"현재 북마크 삭제" else "현재 페이지 저장")+entries
                AlertDialog.Builder(this@ReaderActivity).setTitle("북마크").setItems(choices.toTypedArray()){_,i->
                    if(i>0)web.loadUrl(entries[i-1])
                    else if(page!=null){
                        bookmarks.edit().putStringSet("urls",if(page in urls) urls-page else urls+page).apply()
                        Toast.makeText(this@ReaderActivity,if(page in urls)"삭제했습니다" else "저장했습니다",Toast.LENGTH_SHORT).show()
                    } else address.error="먼저 페이지를 열어 주세요"
                }.show()
            }
        },(52*resources.displayMetrics.density).toInt(),-2)
        layout.addView(bar)
        layout.addView(web,LinearLayout.LayoutParams(-1,0,2f))
        layout.addView(panel,LinearLayout.LayoutParams(-1,0,1f))
        val actions=LinearLayout(this)
        fun action(name:String,work:()->Unit){
            actions.addView(Button(this).apply{text=name;minimumWidth=0;minWidth=0;isAllCaps=false;setOnClickListener{work()}}, LinearLayout.LayoutParams(0,-2,1f))
        }
        fun translatePage(selection:Boolean){
            if(web.url==null)return
            val token=++session
            panel.visibility=android.view.View.VISIBLE
            result.text="본문을 읽는 중…";panel.scrollTo(0,0)
            val prefs=getSharedPreferences("settings",MODE_PRIVATE)
            val from=prefs.getString("source","auto")!!
            val to=prefs.getString("target","ko")!!
            fun segment(start:Int){
                if(token!=session)return
                val script=if(selection)"window.getSelection().toString()" else "document.body.innerText"
                web.evaluateJavascript("(()=>{let t=$script;let s=t.slice($start,$start+2400);if(s.length===2400&&s.lastIndexOf('\\n')>1200)s=s.slice(0,s.lastIndexOf('\\n')+1);if(/[\\uD800-\\uDBFF]$/.test(s))s=s.slice(0,-1);return s;})()"){raw->
                    if(token!=session)return@evaluateJavascript
                    val body=runCatching{JSONArray("[$raw]").optString(0,"")}.getOrDefault("")
                    if(body.isEmpty()||raw=="null"){
                        if(start==0)result.text=if(selection)"웹페이지에서 텍스트를 먼저 선택하세요." else "읽을 수 있는 본문이 없습니다."
                        return@evaluateJavascript
                    }
                    if(start==0)result.text="번역 중…"
                    engine.translate(body,from,to,{answer->
                        if(token==session){
                            if(start==0)result.text=""
                            result.append(answer+"\n")
                            if(start+body.length<150000)segment(start+body.length)
                            else result.append("긴 페이지의 나머지는 영역을 선택해 번역하세요.")
                        }
                    },{if(token==session)result.text=it})
                }
            }
            segment(0)
        }
        var recognizing = false
        fun translateImage() {
            if (recognizing || web.url == null) return
            val (width, height) = LibraryRules.viewport(web.width, web.height) ?: return
            val picture = runCatching {
                android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888).also {
                    val canvas = android.graphics.Canvas(it)
                    canvas.scale(width.toFloat() / web.width, height.toFloat() / web.height)
                    canvas.translate(-web.scrollX.toFloat(), -web.scrollY.toFloat())
                    web.draw(canvas)
                }
            }.getOrElse {
                Toast.makeText(this, "화면 이미지를 읽을 수 없습니다.", Toast.LENGTH_SHORT).show()
                return
            }
            val token = ++session
            recognizing = true
            imageAction.isEnabled = false
            panel.visibility = android.view.View.VISIBLE
            result.text = "표시된 이미지에서 글자를 인식하는 중…"
            panel.scrollTo(0, 0)
            val prefs = getSharedPreferences("settings", MODE_PRIVATE)
            fun complete(answer: String) {
                recognizing = false
                imageAction.isEnabled = true
                if (token == session) result.text = answer
            }
            engine.recognize(picture, prefs.getString("script", "multi")!!,
                prefs.getString("source", "auto")!!, prefs.getString("target", "ko")!!,
                { blocks -> complete(blocks.joinToString("\n") { it.translated }.ifBlank { "인식된 글자가 없습니다." }) },
                ::complete)
        }
        fun request(work: () -> Unit){
            val prefs=getSharedPreferences("settings",MODE_PRIVATE)
            if(ModelStore.selected(this)!=null || prefs.getBoolean("modelConsent",false))work()
            else AlertDialog.Builder(this).setMessage("기기 번역을 위해 필요한 Google 언어 모델을 다운로드할까요?")
                .setNegativeButton("취소",null).setPositiveButton("동의"){_,_->prefs.edit().putBoolean("modelConsent",true).apply();work()}.show()
        }
        action("본문 번역"){request { translatePage(false) }}
        action("선택 번역"){request { translatePage(true) }}
        imageAction.setOnClickListener { request(::translateImage) }
        actions.addView(imageAction, LinearLayout.LayoutParams(0,-2,1f))
        action("결과 닫기"){session++;panel.visibility=android.view.View.GONE}
        layout.addView(actions)
        setContentView(layout)
        val restored = state?.getString("page") ?: intent.getStringExtra("page")
        restored?.let(LibraryRules::site)?.let { web.loadUrl(it) }
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("page",web.url)
        super.onSaveInstanceState(outState)
    }
    @Deprecated("Legacy Android")
    override fun onBackPressed(){if(web.canGoBack()) web.goBack() else finish()}
    override fun onDestroy(){session++;(web.parent as? ViewGroup)?.removeView(web);web.destroy();engine.close();super.onDestroy()}
}




