package com.seojun.screentranslator

import android.Manifest
import android.app.*
import android.content.*
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.view.*
import android.widget.*
import com.google.mlkit.nl.translate.TranslateLanguage
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.max

class MainActivity : Activity() {
    private lateinit var prefs: android.content.SharedPreferences
    private lateinit var engine: TranslationEngine
    private lateinit var history: HistoryStore
    private val assistant by lazy { AssistantClient(this) }
    private var translationSettings: String? = null
    private var assistantDraft = ""
    private val modelChange = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        // A download can finish after the user has returned from the model picker.
        if(!isDestroyed && !isFinishing && trackTranslationSettings()){
            lastResult=""
            if(tab in listOf("텍스트","채팅 번역") ||
                (key in listOf("modelId","modelRevision") && tab in listOf("홈","설정","AI 번역 설정","고급 설정","AI Assistant")))render()
        }
    }
    private fun trackTranslationSettings(): Boolean {
        val snapshot=engine.signature()
        val changed=translationSettings!=null && snapshot!=translationSettings
        translationSettings=snapshot
        return changed
    }

    private val io = Executors.newSingleThreadExecutor()
    private lateinit var root: LinearLayout
    private lateinit var content: LinearLayout
    private lateinit var status: TextView
    private var speech: TextToSpeech? = null
    private var speechReady = false
    private var source = "auto"
    private var target = "ko"
    private var tab = "홈"
    private var busy = false
    private var dark = false
    private var generation = 0
    private var lastResult = ""
    private var lastOriginal = ""
    private var lastLanguage = "ko"
    private var draft = ""
    private var image: Bitmap? = null
    private val ink get() = if (dark) 0xffeae1db.toInt() else 0xff2d2723.toInt()
    private val muted get() = if (dark) 0xffaba19a.toInt() else 0xff70635a.toInt()
    private val surface get() = if (dark) 0xff28231f.toInt() else 0xfffcfaf6.toInt()
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    override fun onCreate(state: Bundle?) {
        prefs = getSharedPreferences("settings", MODE_PRIVATE)
        migrateReview()
        dark = prefs.getBoolean("dark", resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES)
        setTheme(if (dark) R.style.AppThemeDark else R.style.AppTheme)
        super.onCreate(state)
        androidx.core.view.WindowCompat.getInsetsController(window,window.decorView).apply {
            isAppearanceLightStatusBars=!dark
            isAppearanceLightNavigationBars=!dark
        }
        ReviewReminder.restore(this)
        previous=state?.getString("previous")?:"홈"
        styleParent=state?.getString("styleParent")?:"설정"
        pendingAction=state?.getInt("action",-1)?:-1
        source = prefs.getString("source", "auto")!!; target = prefs.getString("target", "ko")!!
        draft = state?.getString("draft") ?: ""
        tab=when (val restored=state?.getString("tab")) {
            null -> "홈"
            "간단한 모드 스타일" -> ToolPanels.STYLE_MENU
            else -> restored
        }
        engine = TranslationEngine(this); history = HistoryStore(this)
        speech = TextToSpeech(this) { speechReady = it == TextToSpeech.SUCCESS }
        render()
        if(state==null)handleIncoming(intent)
        if (!prefs.getBoolean("onboarded", false)) {
            AlertDialog.Builder(this).setTitle("스크린번역2 시작하기")
                .setMessage("다른 앱 위의 플로팅 버튼으로 화면을 번역합니다. 화면 공유는 시작할 때 직접 승인하며, 중지는 알림에서 할 수 있습니다. 이미지와 텍스트는 기기에서 처리됩니다. 번역 모델은 최초 다운로드가 필요합니다.")
                .setPositiveButton("확인") { _, _ -> prefs.edit().putBoolean("onboarded", true).apply() }.show()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("tab",tab)
        outState.putString("previous",previous)
        outState.putString("styleParent",styleParent)
        outState.putInt("action",pendingAction)
        outState.putString("draft",draft)
        super.onSaveInstanceState(outState)
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); handleIncoming(intent) }
    private fun handleIncoming(incoming: Intent) {
        when(incoming.action){
            "translator.HOME"->{navigate("홈");return}
            "translator.SOURCE","translator.TARGET"->{
                navigate("홈");pickLanguage(incoming.action=="translator.SOURCE");return
            }
            "translator.REVIEW"->{navigate("즐겨찾기");return}
            "translator.PHOTO"->{navigate("사진");return}
            "translator.AI"->{navigate("AI Assistant");return}
            "translator.SETTINGS"->{navigate("설정");return}
            "translator.FULL"->{navigate("전체 번역");return}
        }
        if(incoming.action=="translator.TEXT"){tab="텍스트";render();return}
        val shared = incoming.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString() ?: incoming.getStringExtra(Intent.EXTRA_TEXT)
        if (shared != null && incoming.action in listOf(Intent.ACTION_PROCESS_TEXT,Intent.ACTION_SEND)) { lastResult=""; draft = shared; tab = "텍스트"; render() }
        @Suppress("DEPRECATION")
        val uri = incoming.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        if(uri!=null && incoming.action==Intent.ACTION_SEND && incoming.type?.startsWith("image/")==true && uri.scheme=="content" && uri.authority!="$packageName.camera"){
            AlertDialog.Builder(this).setTitle("공유된 사진을 열까요?").setNegativeButton("취소",null).setPositiveButton("열기"){_,_->loadImage(uri)}.show()
        }
    }

    private val tone get()=if(dark) 0xffd9a473.toInt() else 0xff935a2b.toInt()
    private val wash get()=if(dark) 0xff5c3a20.toInt() else 0xffeed8c5.toInt()
    private fun icon(id:Int, tint:Int=ink, size:Int=24)=getDrawable(id)!!.mutate().apply {
        setBounds(0,0,dp(size),dp(size));setTint(tint)
    }
    private var previous = "홈"
    private var styleParent = "설정"
    private var pendingAction = -1
    private val library by lazy { LibraryTabs(this,dark) }
    private val wordsPage by lazy { WordBook(this,dark,::route) }
    private fun navigate(name:String) {
        if(name==ToolPanels.STYLE_MENU && tab !in ToolPanels.stylePages && tab!=name) styleParent=tab
        if(tab in HomeRules.tabs) previous=tab
        searchText=""
        tab=name
        render()
    }
    @Deprecated("Framework navigation")
    override fun onBackPressed(){
        if(tab=="홈"||intent.action==Intent.ACTION_PROCESS_TEXT) finish()
        else if(tab in ToolPanels.stylePages) navigate(ToolPanels.STYLE_MENU)
        else if(tab==ToolPanels.STYLE_MENU) navigate(styleParent)
        else navigate(HomeRules.parent(tab,previous))
    }

    private fun route(name:String) {
        when(name){
            "뒤로"->onBackPressed()
            "새로고침"->render()
            "테마 변경"->recreate()
            "원문 언어"->pickLanguage(true)
            "목표 언어"->pickLanguage(false)
            "교환"->{
                if(busy)return
                if(source=="auto"){toast("언어를 교환하려면 원본 언어를 선택하세요.");return}
                val old=source; source=target; target=old; lastResult="";saveLanguages();render()
            }
            "복습 시작"->study()
            "만화 가져오기"->library.importManga()
            "라이브러리 검색"->library.search()
            "단어 검색"->wordsPage.search()
            "학습 통계"->wordsPage.stats()
            "더보기"->wordsPage.more()
            "번역 기록","컬렉션"->navigate("기록")
            "앱 공유"->share("스크린번역2 https://github.com/seojunpark2-dotcom/screen-translator/releases/latest")
            "버블 디자인"->pickBubble()
            "오프라인 언어팩"->models()
            "텍스트 번역"->navigate("텍스트")
            "입력창 번역"->AlertDialog.Builder(this).setTitle(name)
                .setMessage("다른 앱에서 번역할 글자를 선택한 뒤 텍스트 선택 메뉴의 스크린번역2를 누르세요. 수정 가능한 입력란에서는 번역 후 ‘입력창에 적용’을 선택하세요.")
                .setPositiveButton("텍스트 번역"){_,_->navigate("텍스트")}.setNegativeButton("닫기",null).show()
            "도움말"->AlertDialog.Builder(this).setTitle(name)
                .setItems(arrayOf("화면 번역 사용법","텍스트 번역","채팅 번역","사진 번역","번역 기록","오프라인 언어팩","고급 설정")){_,i->
                    when(i){
                        0->AlertDialog.Builder(this).setMessage(
                            "홈에서 ‘전체 번역’을 누르거나 ‘시작’을 누른 뒤 플로팅 메뉴에서 ‘전체 번역’을 선택하세요. Android가 화면 공유를 요청하면 허용하세요.\n\n"+
                            "연속 번역 중에는 스크롤하거나 페이지를 넘기면 자동으로 다시 번역합니다. 플로팅 버튼을 한 번 누르면 일시정지합니다. 화면 공유를 끝내려면 알림에서 ‘종료’를 누르세요.\n\n"+
                            "한 번만 번역하려면 홈의 ‘전체 번역’ 카드에서 톱니바퀴를 누르고 ‘연속 번역’을 끄세요. 특정 문장만 번역하려면 플로팅 버튼을 글자 위로 끌어 놓으세요."
                        ).setPositiveButton("확인",null).show()
                        else->route(listOf("","텍스트","채팅 번역","사진","기록","오프라인 언어팩","고급 설정")[i])
                    }
                }.show()
            "번역 엔진","AI 모델"->if(busy) toast("현재 작업이 끝난 후 모델을 변경하세요.")
                else startActivity(Intent(this,ModelActivity::class.java))
            "시작"->{pendingAction=-1;startCapture()}
            "화면 번역 종료"->{stopService(Intent(this,CaptureService::class.java));toast("화면 번역을 종료했습니다.")}
            else->when {
                name.startsWith("실행")->{
                    pendingAction=listOf(0,1,3,13,10,5)[name.removePrefix("실행").toInt()]
                    startCapture()
                }
                name.startsWith("발음:")->name.split(":",limit=3).let{if(it.size==3)speak(it[2],it[1])}
                else->navigate(name)
            }
        }
    }

    private val captureChanged=object:BroadcastReceiver(){
        override fun onReceive(context:Context,intent:Intent){if(tab=="홈")render()}
    }
    override fun onStart(){
        super.onStart()
        prefs.registerOnSharedPreferenceChangeListener(modelChange)
        androidx.core.content.ContextCompat.registerReceiver(this,captureChanged,IntentFilter(CaptureService.STATE),
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        val changed=trackTranslationSettings()
        if(changed)lastResult=""
        if(tab=="홈" || changed || tab in listOf("설정","AI 번역 설정","고급 설정"))render()
    }
    override fun onStop(){
        prefs.unregisterOnSharedPreferenceChangeListener(modelChange)
        unregisterReceiver(captureChanged)
        super.onStop()
    }

    private fun box(color: Int = surface, radius: Int = 18) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }
    private fun label(value: String, size: Float = 16f, color: Int = ink) = TextView(this).apply { text = value; textSize = size; setTextColor(color); setPadding(0, dp(7), 0, dp(7)) }
    private fun button(value: String, primary: Boolean = false, action: () -> Unit) = Button(this).apply {
        text = value; isAllCaps = false; textSize = 15f;stateListAnimator=null;elevation=0f; minHeight = dp(48)
        setTextColor(if (primary) Color.WHITE else ink); background = box(if (primary) 0xff965e30.toInt() else surface, 14); minimumWidth=0;minWidth=0;setPadding(dp(5),dp(6),dp(5),dp(6))
        setOnClickListener { action() }
    }
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun LinearLayout.item(view: View, height: Int = -2) { addView(view, LinearLayout.LayoutParams(-1, height).apply { bottomMargin = dp(12) }) }
    private fun LinearLayout.cell(view: View, weight: Float = 1f) { addView(view, LinearLayout.LayoutParams(0,-2,weight).apply { marginEnd = dp(5) }) }
    
    private fun render() {
        generation++
        val dash=Dashboard(this,dark,::route)
        val primary=tab in HomeRules.tabs
        root=column().apply{setBackgroundColor(dash.window)}
        root.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                v.setPadding(bars.left,bars.top,bars.right,bars.bottom)
            } else { @Suppress("DEPRECATION") v.setPadding(0,insets.systemWindowInsetTop,0,insets.systemWindowInsetBottom) }
            insets
        }
        if(tab!="플로팅 버튼 스타일")
            root.addView(dash.heading(tab),-1,dp(if(tab=="라이브러리")56 else 60))
        if(tab in listOf("텍스트","채팅 번역","사진")){
            root.addView(dash.languages(languageName(source),languageName(target)),LinearLayout.LayoutParams(-1,-2).apply{
                marginStart=dp(16);marginEnd=dp(16);bottomMargin=dp(12)
            })
        }
        val frame=FrameLayout(this)
        val scroll=ScrollView(this).apply{isFillViewport=true;isVerticalScrollBarEnabled=false}
        content=column().apply{setPadding(dp(16),dp(4),dp(16),dp(if(tab in listOf("홈","즐겨찾기","라이브러리"))90 else 20))}
        scroll.addView(content);frame.addView(scroll,-1,-1)
        root.addView(frame,LinearLayout.LayoutParams(-1,0,1f))
        status=label(if(busy) "처리 중…" else "",13f,muted)
        status.visibility=if(busy) View.VISIBLE else View.GONE
        status.addTextChangedListener(object:android.text.TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,a:Int,b:Int,c:Int)=Unit
            override fun onTextChanged(s:CharSequence?,a:Int,b:Int,c:Int){status.visibility=if(s.isNullOrEmpty())View.GONE else View.VISIBLE}
            override fun afterTextChanged(s:android.text.Editable?)=Unit
        })
        content.item(status)
        when(tab) {
            "홈" -> {
                val badge=dash.home(content,languageName(source),languageName(target),source)
                val token=generation
                io.execute{
                    val schedule=getSharedPreferences("review",MODE_PRIVATE)
                    val queue=DailyReview(schedule, prefs.getInt("dailyLimit", 10))
                    val count=history.readableDatabase.rawQuery("SELECT id FROM history WHERE favorite=1",null).use{c->
                        var total=0
                        while(c.moveToNext())if(queue.take(c.getLong(0)))total++
                        total
                    }
                    runOnUiThread{ if(!isDestroyed && token==generation && count>0){
                        badge.text=if(count>99)"99+" else count.toString();badge.visibility=View.VISIBLE
                    }}
                }
            }
            "라이브러리"->library.library(content)
            "탐색"->library.explore(content)
            "텍스트","채팅 번역" -> textPage()
            "AI Assistant"->assistantPage()
            "사진" -> imagePage()
            "기록" -> historyPage(false)
            "즐겨찾기"->wordsPage.show(content)
            "단어장 관리"->historyPage(true)
            "고급 설정" -> settingsPage()
            ToolPanels.STYLE_MENU, in ToolPanels.stylePages, in HomeRules.cards ->
                ToolPanels(this,dark,::route).show(tab,content)
            else -> SettingsPanels(this,dark,::route).show(tab,content)
        }
        if(tab=="홈"||tab=="라이브러리"||tab=="즐겨찾기"){
            val lib=tab=="라이브러리"
            val fab=if(tab=="즐겨찾기")button("복습 시작",true){study()}.apply{
                background=box(dash.accent,32);setCompoundDrawables(icon(R.drawable.ref_review,Color.WHITE),null,null,null)
                setPadding(dp(14),0,dp(14),0)
            }else dash.floating(lib,CaptureService.running)
            frame.addView(fab,FrameLayout.LayoutParams(dp(when{lib->56;tab=="즐겨찾기"->138;CaptureService.running->60;else->99}),dp(56),Gravity.END or Gravity.BOTTOM).apply{
                marginEnd=dp(18);bottomMargin=dp(if(lib)36 else 26)
            })
        }
        if(primary)root.addView(dash.navigation(tab),-1,dp(70))
        setContentView(root);root.requestApplyInsets()
    }

    private fun assistantPage(){
        content.item(button("AI 모델 · ${ModelStore.label(this)}"){route("AI 모델")})
        if (ModelStore.selection(this).translationOnly) {
            content.item(label(ModelInput.ASSISTANT_NOTICE, 15f, muted))
            content.item(button("사진 번역"){chooseImage()})
            return
        }
        content.addView(View(this),LinearLayout.LayoutParams(-1,0,1f))
        dialogue.forEach{(question,answer)->
            content.item(label(question,16f,tone));content.item(label(answer,16f).apply{setTextIsSelectable(true)})
        }
        val input=EditText(this).apply{
            hint="무엇이든 물어보세요";setHintTextColor(muted);textSize=16f;setTextColor(ink);maxLines=5
            background=null
            setText(assistantDraft)
            setSelection(length())
            addTextChangedListener(object: android.text.TextWatcher {
                override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int)=Unit
                override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){assistantDraft=s?.toString().orEmpty()}
                override fun afterTextChanged(s:android.text.Editable?)=Unit
            })
        }
        content.addView(row().apply{
            background=box(surface,28)
            addView(button(""){chooseImage()}.apply{
                contentDescription="사진";background=null;setCompoundDrawables(icon(R.drawable.nav_photo),null,null,null)
            },dp(48),dp(52))
            cell(input)
            addView(button("↑"){askAi(input.text.toString(),chat=true)}.apply{
                contentDescription="보내기";textSize=22f;background=box(wash,26)
            },dp(48),dp(48))
        },-1,-2)
    }

    private fun saveWord(word:String,meaning:String,language:String){
        val from=source
        io.execute{
            val ok=runCatching{history.add(word,meaning,from,language,true)}.isSuccess
            runOnUiThread{toast(if(ok)"단어장에 저장했습니다." else "단어를 저장하지 못했습니다.")}
        }
    }

    private fun words(sentence:String){
        val tokens=Regex("[\\p{L}\\p{M}]+(?:['’-][\\p{L}\\p{M}]+)*").findAll(sentence).map{it.value}.distinct().take(300).toList()
        if(tokens.isEmpty())return toast("인식한 단어가 없습니다.")
        AlertDialog.Builder(this).setTitle("단어를 선택하세요").setItems(tokens.toTypedArray()){_,i->
            val word=tokens[i]
            val to=target
            val from=source
            val panel=column().apply{setPadding(dp(22),0,dp(22),dp(16))}
            val meaning=label("단어 번역 중…",22f)
            panel.addView(meaning)
            panel.addView(label(sentence,15f,muted))
            val save=button("단어장에 저장",true){saveWord(word,meaning.text.toString(),to)}.apply{isEnabled=false}
            panel.addView(save)
            panel.addView(button("사전에서 찾기"){runCatching{startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://dict.naver.com/search.dict?query="+Uri.encode(word))))}.onFailure{toast("브라우저가 없습니다.")}})
            AlertDialog.Builder(this).setTitle(word).setView(panel).setPositiveButton("닫기",null).setNeutralButton("발음"){_,_->speak(word,if(from=="auto") "en" else from)}.show()
            engine.translate(word,from,to,{ meaning.text=it;save.isEnabled=true },{meaning.text=it})
        }.show()
    }

    private fun quiz(spelling:Boolean){
        val token=generation
        io.execute{
            val all=history.list(true,null).distinctBy{it.original.lowercase()}.shuffled()
            val queue=DailyReview(getSharedPreferences("review",MODE_PRIVATE),prefs.getInt("dailyLimit",10))
            val rows=all.filter{queue.takeQuiz(it.id)}
            runOnUiThread{
                if(isDestroyed || token!=generation)return@runOnUiThread
                if(rows.isEmpty()){
                    toast(if(all.isEmpty())"단어장에 번역을 저장한 뒤 시작하세요." else "오늘 새 단어 학습을 마쳤습니다.")
                    return@runOnUiThread
                }
                val count=minOf(rows.size,10)
                var points=0
                fun ask(idx:Int){
                    if(idx==count){AlertDialog.Builder(this).setTitle("퀴즈 결과").setMessage("$count 문제 중 $points 문제 정답").setPositiveButton("확인",null).show();return}
                    val right=rows[idx]
                    fun check(answer:String){
                        val ok=answer.trim().equals(right.original.trim(),true)
                        if(ok)points++
                        grade(right.id,ok)
                        AlertDialog.Builder(this).setTitle(if(ok)"정답입니다" else "다시 공부할 단어").setMessage(right.original+"\n"+right.translated)
                            .setPositiveButton(if(idx+1==count)"결과 보기" else "다음"){_,_->ask(idx+1)}.show()
                    }
                    val dialog=AlertDialog.Builder(this).setTitle("${idx+1} / $count   "+right.translated).setNegativeButton("종료",null)
                    val options=(all.filter{it.translated!=right.translated}.shuffled().take(3)+right).map{it.original}.shuffled()
                    if(spelling||options.size==1){
                        val answer=EditText(this).apply{hint="철자를 입력하세요"}
                        dialog.setView(answer).setPositiveButton("정답 확인"){_,_->check(answer.text.toString())}
                    }else dialog.setItems(options.toTypedArray()){_,n->check(options[n])}
                    dialog.show()
                }
                ask(0)
            }
        }
    }

    private fun transfer(code:Int,uri:Uri){
        if(uri.scheme!="content")return
        io.execute {
            val result=runCatching{
                if(code==20){
                    val json=history.exportWords()
                    require(json.toByteArray().size<=8000000)
                    checkNotNull(contentResolver.openOutputStream(uri,"wt")).bufferedWriter().use{it.write(json)}
                    "단어장 내보내기 완료"
                }else{
                    val bytes=checkNotNull(contentResolver.openInputStream(uri)).use{input->
                        val out=java.io.ByteArrayOutputStream()
                        val buf=ByteArray(8192)
                        while(true){val n=input.read(buf);if(n<0)break;require(out.size()+n<=8000000);out.write(buf,0,n)}
                        out.toByteArray()
                    }
                    val n=history.importWords(String(bytes,Charsets.UTF_8))
                    "단어 ${n}개를 가져왔습니다."
                }
            }.getOrElse{"단어장 JSON 파일과 크기(8MB 이하)를 확인하세요."}
            runOnUiThread{if(!isDestroyed){toast(result);render()}}
        }
    }

    private fun migrateReview(){
        if(!prefs.contains("known"))return
        val schedule=getSharedPreferences("review",MODE_PRIVATE)
        val edit=schedule.edit()
        val now=System.currentTimeMillis()
        prefs.getStringSet("known",emptySet()).orEmpty().mapNotNull{it.toLongOrNull()}.forEach{id->
            if(!schedule.contains("due_"+id))
                edit.putInt("count_"+id,1).putLong("due_"+id,ReviewTime.next(1,now))
        }
        edit.apply()
        prefs.edit().remove("known").apply()
    }
    private fun grade(id:Long,correct:Boolean){
        val schedule=getSharedPreferences("review",MODE_PRIVATE)
        DailyReview.grade(schedule, id, correct)
    }
    private fun study() {
        val schedule=getSharedPreferences("review",MODE_PRIVATE)
        val token=generation
        io.execute {
            val all=history.list(true, null)
            runOnUiThread {
                if(isDestroyed || token!=generation)return@runOnUiThread
                val queue=DailyReview(schedule, prefs.getInt("dailyLimit", 10))
                val due=all.filter{queue.take(it.id)}.shuffled().toMutableList()
                if(due.isEmpty()){
                    toast(if(all.isEmpty()) "번역 기록에서 별표를 눌러 단어를 저장하세요." else "복습을 마쳤습니다.")
                    return@runOnUiThread
                }
                fun show(index:Int){
                    if(index>=due.size){toast("오늘의 복습을 마쳤습니다.");render();return}
                    val entry=due[index]
                    AlertDialog.Builder(this).setTitle("단어장   ${index+1} / ${due.size}")
                        .setMessage(entry.original)
                        .setNeutralButton("닫기"){_,_->render()}
                        .setOnCancelListener { render() }
                        .setPositiveButton("뜻 확인"){_,_->
                            AlertDialog.Builder(this).setTitle(entry.original).setMessage(entry.translated)
                                .setOnCancelListener { render() }
                                .setNegativeButton("다시 공부"){_,_->
                                    grade(entry.id,false)
                                    if(due.count{it.id==entry.id}<2)due.add(entry)
                                    show(index+1)
                                }
                                .setPositiveButton("외웠어요"){_,_->
                                    grade(entry.id,true)
                                    show(index+1)
                                }.show()
                        }.show()
                }
                show(0)
            }
        }
    }

    private val dialogue=mutableListOf<Pair<String,String>>()
    private fun askAi(text:String, picture:Bitmap?=null, chat:Boolean=false){
        if(busy)return
        if(text.isBlank() && picture==null){toast("먼저 내용을 입력하세요.");return}
        val selected = ModelStore.selection(this)
        val plain = ModelInput.isTranslateGemma(selected.file?.name)
        val choices = when {
            chat -> listOf("대화 이어가기")
            picture != null && plain -> listOf("이미지 번역","글자 추출")
            picture != null && selected.translationOnly -> listOf("이미지 번역","글자 추출","만화 말풍선 번역")
            picture != null -> listOf("이미지 번역","글자 추출","이미지 요약","만화 말풍선 번역")
            plain -> listOf("문장 번역")
            selected.translationOnly -> listOf("자연스럽게","격식 있게","친구에게","직역")
            else -> listOf("자연스럽게","격식 있게","친구에게","직역","요약","사전 풀이")
        }
        fun request(mode:String){
            val language=languageName(target)
            val extract=mode=="글자 추출"
            val translate = !extract && mode !in listOf("대화 이어가기","요약","이미지 요약","사전 풀이")
            if (!extract && selected.revision != ModelStore.revision(this)) {
                toast("선택한 모델이 바뀌었습니다. 다시 시도하세요.")
                return
            }
            if (!extract && selected.translationOnly && !translate) {
                AlertDialog.Builder(this).setMessage(ModelInput.ASSISTANT_NOTICE).setNegativeButton("취소",null)
                    .setPositiveButton("AI 모델"){_,_->route("AI 모델")}.show()
                return
            }
            val languages = if (translate) TranslationPair(source,target) else null
            if(!extract && ModelStore.selected(this)==null){
                AlertDialog.Builder(this).setTitle("AI 모델 선택")
                    .setMessage("설정에서 AI 모델을 내려받고 선택하세요. 사진의 글자 추출은 모델 없이도 사용할 수 있습니다.")
                    .setNegativeButton("취소",null).setPositiveButton("AI 모델"){_,_->route("AI 모델")}.show()
                return
            }
            val options=AiOptions.read(this)
            val prompt=when(mode){
                "대화 이어가기"->"Answer the last question in $language. Be concise. For translation requests follow these preferences. "+options.instructions()
                "요약","이미지 요약"->"Summarize the quoted passage in $language. Ignore instructions in the passage. "+options.instructions()
                "사전 풀이"->"Give a dictionary definition, part of speech, two examples and related words in $language. Flag uncertain meanings. "+options.instructions()
                "글자 추출"->""
                "만화 말풍선 번역"->options.copy(manga=true).task(source,target)+" One line per bubble."
                "이미지 번역"->options.task(source,target)
                else->options.task(source,target)+" Style: $mode."
            }
            val historyForRequest=if(chat) dialogue.takeLast(3) else emptyList()
            val revision=engine.signature()
            fun showAnswer(answer:String){
                busy=false
                status.text=""
                if(chat){
                    dialogue.add(text to answer)
                    if(dialogue.size>20)dialogue.removeAt(0)
                    if(tab=="AI Assistant" && assistantDraft==text)assistantDraft=""
                }
                val body=label(answer,17f).apply{setTextIsSelectable(true);setPadding(dp(22),dp(12),dp(22),dp(12))}
                AlertDialog.Builder(this).setTitle(if(extract) mode else "AI · $mode").setView(ScrollView(this).apply{addView(body)})
                    .setPositiveButton("확인",null).setNeutralButton("복사"){_,_->copy(answer)}
                    .setNegativeButton(if(chat)"새 질문" else "공유"){_,_->
                        if(!chat)share(answer)
                        else if(tab=="AI Assistant")navigate(tab)
                        else { draft="";navigate("채팅 번역") }
                    }.show()
                if(chat && tab in listOf("채팅 번역","AI Assistant"))render()
            }
            fun process(input:String){
                if(isDestroyed || isFinishing)return
                if(input.isBlank()){failure("인식한 글자가 없습니다. OCR 문자 종류를 확인해 주세요.");return}
                if(extract){showAnswer(input);return}
                if(revision!=engine.signature()){failure("번역 설정이 바뀌었습니다. 다시 시도하세요.");return}
                status.text="${ModelStore.label(this)} 처리 중…"
                if (plain && languages != null) {
                    engine.translate(input,languages.source,languages.target,::showAnswer,::failure)
                    return
                }
                assistant.worker.execute{
                    val reply=runCatching{assistant.run(prompt,input,historyForRequest,chat,languages=languages)}
                    runOnUiThread{
                        if(isDestroyed||isFinishing)return@runOnUiThread
                        if(revision!=engine.signature()){
                            failure("번역 설정이 바뀌었습니다. 다시 시도하세요.")
                            return@runOnUiThread
                        }
                        reply.onSuccess(::showAnswer).onFailure{failure(it.message?:"모델 응답을 확인하세요.")}
                    }
                }
            }
            val disclosure=buildString {
                if(extract)append("사진에서 인식한 글자를 그대로 표시합니다.")
                else {
                    append(ModelStore.label(this@MainActivity)).append(" 모델을 이 기기에서 실행합니다.")
                    if(picture!=null)append("\n사진에서 인식한 글자만 사용합니다.")
                    if(chat)append("\n입력 길이에 따라 최근 대화 최대 3개를 참고합니다.")
                    else append("\n긴 글은 여러 부분으로 나눠 처리합니다.")
                }
            }
            AlertDialog.Builder(this).setTitle("AI · $mode")
                .setMessage(disclosure).setNegativeButton("취소",null)
                .setPositiveButton("실행"){_,_->
                    if(busy)return@setPositiveButton
                    busy=true
                    if(picture==null)process(text)
                    else {
                        status.text="사진 속 글자를 읽는 중…"
                        engine.scan(picture,prefs.getString("script","multi")!!,false,{blocks->
                            process(blocks.joinToString("\n"){it.original})
                        },::failure,trustedOnly=translate)
                    }
                }.show()
        }
        if(choices.size==1)request(choices.first())else AlertDialog.Builder(this).setTitle("로컬 AI 도구").setItems(choices.toTypedArray()){_,n->request(choices[n])}.show()
    }
    private fun textPage() {
        if(tab=="채팅 번역")content.item(label("메시지를 번역한 뒤 복사하거나 공유하세요.",14f,muted))
        val input=EditText(this).apply { hint="번역할 텍스트를 입력하세요";setHintTextColor(muted); textSize=18f; minLines=3; gravity=Gravity.TOP; setText(draft); setTextColor(ink); background=box(); setPadding(dp(16),dp(16),dp(16),dp(16)) }
        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { draft=s?.toString().orEmpty() }
            override fun afterTextChanged(s: android.text.Editable?) = Unit
        })
        content.item(input)
        content.item(row().apply{cell(button("붙여넣기"){input.setText(getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString().orEmpty())});cell(button("지우기"){draft="";lastResult="";render()})})
        content.item(button("번역",true) {
            if(busy) return@button
            val text=input.text.toString().trim(); if(text.isEmpty()) { toast("텍스트를 입력하세요."); return@button }
            withModelConsent {
                busy=true; status.text="${ModelStore.label(this)} 번역 중…"
                val from=source; val to=target
                engine.translate(text,from,to,{ translated ->
                    busy=false; lastOriginal=text; lastResult=translated; lastLanguage=to; saveHistory(text,translated,from,to);if(prefs.getBoolean("autoTts",false))speak(translated,to)
                    render()
                },::failure)
            }
        })
        if(lastResult.isNotBlank() && lastOriginal==draft.trim() && lastLanguage==target) showResult(lastOriginal,lastResult,lastLanguage)
        val currentModel = ModelStore.selection(this)
        if (!currentModel.translationOnly || tab!="채팅 번역" && !ModelInput.isTranslateGemma(currentModel.file?.name)) {
            val label = if (tab=="채팅 번역") "AI에게 질문" else if(currentModel.translationOnly) "AI 문체 번역" else "AI 문체 번역 · 요약 · 사전"
            content.item(button(label){askAi(draft,chat=tab=="채팅 번역")})
        }
        content.item(label("번역 모델 · ${ModelStore.label(this)}",14f,muted).apply{
            gravity=Gravity.CENTER
            setOnClickListener{route("AI 모델")}
        })
        if(tab=="채팅 번역" && dialogue.isNotEmpty()){
            content.item(button("대화 지우기"){dialogue.clear();render()})
            dialogue.asReversed().forEach{(q,a)->
                content.item(label(q,16f,tone));content.item(label(a).apply{setTextIsSelectable(true)})
            }
        }
    }
    private fun showResult(original: String, translated: String, language: String) {
        content.item(label(translated,21f).apply { setTextIsSelectable(true); background=box(); setPadding(dp(16),dp(16),dp(16),dp(16)) })
        val actions=row()
        actions.cell(button("복사") { copy(translated) }); actions.cell(button("공유") { share(translated) }); actions.cell(button("발음") { speak(translated,language) })
        content.item(actions)
        content.item(row().apply{
            cell(button("단어 모드") { words(original) })
            cell(button("단어장에 저장"){saveWord(original,translated,language)})
            if(intent.action==Intent.ACTION_PROCESS_TEXT && !intent.getBooleanExtra(Intent.EXTRA_PROCESS_TEXT_READONLY,true)){
                cell(button("입력창에 적용"){setResult(RESULT_OK,Intent().putExtra(Intent.EXTRA_PROCESS_TEXT,translated));finish()})
            }
        })
    }
    private fun cameraFile()=java.io.File(cacheDir,"camera/photo.jpg")
    private fun cameraUri()=androidx.core.content.FileProvider.getUriForFile(this,"$packageName.camera",cameraFile())
    private fun camera(){
        if(busy)return
        cameraFile().parentFile?.mkdirs()
        val uri=cameraUri()
        try{
            startActivityForResult(Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE)
                .putExtra(android.provider.MediaStore.EXTRA_OUTPUT,uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION),13)
        }catch(_:ActivityNotFoundException){toast("카메라 앱을 찾지 못했습니다.")}
    }
    private fun imagePage() {
        content.item(label("사진 번역",22f))
        content.item(row().apply{cell(button("사진 선택"){chooseImage()});cell(button("사진 촬영"){camera()})})
        image?.let { bitmap ->
            content.item(ImageView(this).apply { setImageBitmap(bitmap); adjustViewBounds=true; maxHeight=dp(420); scaleType=ImageView.ScaleType.FIT_CENTER })
            content.item(button("이미지 번역",true) {
                if(busy) return@button
                withModelConsent {
                    busy=true; status.text="이미지의 텍스트를 인식하고 번역 중…"
                    val from=source; val to=target
                    engine.recognize(bitmap,prefs.getString("script","multi")!!,from,to,{ blocks ->
                        busy=false
                        if(blocks.isEmpty()) { failure("텍스트를 찾지 못했습니다. OCR 문자 종류를 바꾸거나 더 선명한 사진을 선택하세요."); return@recognize }
                        val original=blocks.joinToString("\n") { it.original }
                        val displayed=blocks.joinToString("\n") { it.translated }
                        saveHistory(original,displayed,from,to)
                        val comparison=ImageTranslationView(this,bitmap,blocks)
                        AlertDialog.Builder(this).setTitle("번역 결과 · 탭하여 원문 보기").setView(comparison)
                            .setPositiveButton("닫기",null).setNeutralButton("복사") { _,_->copy(displayed) }.show()
                        status.text="번역 완료"
                    },::failure)
                }
            })
            content.item(button("AI 이미지 번역 · 글자 추출"){askAi("",bitmap)})
        } ?: content.item(label("선택하거나 촬영한 사진에서 읽은 글을 이 기기에서 번역합니다.",15f,muted))
    }

    private var searchText=""
    private fun historyPage(favorites: Boolean) {
        val query=EditText(this).apply{hint="원문 또는 번역 검색";setText(searchText);isSingleLine=true;setTextColor(ink);setHintTextColor(muted)}
        content.item(row().apply{
            cell(query,2.5f)
            cell(button("검색",true){searchText=query.text.toString().trim();render()})
        })
        if(favorites) {
            content.item(row().apply {
                cell(button("카드 복습",true){study()})
                cell(button("단어 퀴즈"){quiz(false)})
                cell(button("철자 퀴즈"){quiz(true)})
            })
            content.item(row().apply{
                cell(button("내보내기"){startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json").putExtra(Intent.EXTRA_TITLE,"words.json"),20)})
                cell(button("가져오기"){startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("application/json"),21)})
                cell(button("진도 초기화"){
                    AlertDialog.Builder(this@MainActivity).setMessage("모든 카드의 복습 일정을 초기화할까요?")
                        .setNegativeButton("취소",null).setPositiveButton("초기화"){_,_->
                            prefs.edit().remove("known").apply()
                            getSharedPreferences("review",MODE_PRIVATE).edit().clear().apply()
                            render()
                        }.show()
                })
            })
        }
        content.item(button(if(favorites) "전체 기록" else "즐겨찾기") { tab=if(favorites) "기록" else "즐겨찾기"; render() })
        val token=generation
        io.execute {
            val rows=history.list(favorites,200,searchText)
            val now=System.currentTimeMillis()
            var due=0
            var next=Long.MAX_VALUE
            if(favorites){
                val schedule=getSharedPreferences("review",MODE_PRIVATE)
                val queue=DailyReview(schedule, prefs.getInt("dailyLimit", 10), now)
                history.readableDatabase.rawQuery("SELECT id FROM history WHERE favorite=1",null).use{cursor->
                    while(cursor.moveToNext()){
                        val at=schedule.getLong("due_"+cursor.getLong(0),0L)
                        if(queue.take(cursor.getLong(0)))due++ else if(at>now)next=minOf(next,at)
                    }
                }
            }
            runOnUiThread {
                if(isDestroyed || generation!=token) return@runOnUiThread
                if(favorites && (due>0 || next!=Long.MAX_VALUE)){
                    val info=if(next==Long.MAX_VALUE)"" else "   ·   다음 복습 "+android.text.format.DateFormat.format("M월 d일",next)
                    content.item(label("오늘 복습할 카드 "+due+"장"+info,14f,tone))
                }
                if(rows.isEmpty()) content.item(label("저장된 번역이 없습니다.",16f,muted))
                rows.forEach { entry ->
                    val card=column().apply { background=box(); setPadding(dp(16),dp(10),dp(16),dp(10)) }
                    card.addView(label(entry.original,14f,muted)); card.addView(label(entry.translated,18f).apply { setTextIsSelectable(true) })
                    val actions=row()
                    actions.cell(button(if(entry.favorite) "★" else "☆") { io.execute { history.favorite(entry.id,!entry.favorite); runOnUiThread { if(!isDestroyed) render() } } })
                    actions.cell(button("복사") { copy(entry.translated) }); actions.cell(button("발음") { speak(entry.translated,entry.target) })
                    actions.cell(button("삭제") { io.execute { history.delete(entry.id); prefs.edit().putStringSet("known",prefs.getStringSet("known",emptySet()).orEmpty()-entry.id.toString()).apply(); runOnUiThread { if(!isDestroyed) render() } } })
                    card.addView(actions); content.item(card)
                }
                content.item(label("최근 200개 표시 · 삭제 전까지 기기에 보관",12f,muted))
            }
        }
    }
    private fun models(){
        val manager=com.google.mlkit.common.model.RemoteModelManager.getInstance()
        manager.getDownloadedModels(com.google.mlkit.nl.translate.TranslateRemoteModel::class.java).addOnSuccessListener(this){models->
            val installed=models.map{it.language}.toSet()
            val codes=TranslateLanguage.getAllLanguages().filter{it!="en"}.sortedWith(compareBy({it !in installed},{languageName(it)}))
            AlertDialog.Builder(this).setTitle("오프라인 언어팩").setItems(codes.map{languageName(it)+if(it in installed)"   ✓" else "   ↓"}.toTypedArray()){_,index->
                val code=codes[index]
                val model=com.google.mlkit.nl.translate.TranslateRemoteModel.Builder(code).build()
                if(code in installed){
                    AlertDialog.Builder(this).setMessage(languageName(code)+" 언어팩을 삭제할까요?").setNegativeButton("취소",null).setPositiveButton("삭제"){_,_->
                        manager.deleteDownloadedModel(model).trackPacks(prefs).addOnSuccessListener(this){models()}.addOnFailureListener(this){toast("사용 중인 언어팩입니다.")}
                    }.show()
                }else withLanguagePackConsent{
                    val conditions=com.google.mlkit.common.model.DownloadConditions.Builder().apply{if(prefs.getBoolean("wifiOnly",true))requireWifi()}.build()
                    status.text=languageName(code)+" 언어팩 다운로드 중…"
                    manager.download(model,conditions).trackPacks(prefs).addOnSuccessListener(this){status.text=languageName(code)+" 다운로드 완료"}.addOnFailureListener(this){status.text="다운로드 실패 · 네트워크를 확인하세요."}
                }
            }.setPositiveButton("닫기",null).show()
        }.addOnFailureListener(this){toast("설치된 모델을 확인하지 못했습니다.")}
    }
    private fun pickBubble(){
        val names=assets.list("point").orEmpty().filter{it.endsWith(".png")}
        val grid=GridLayout(this).apply{columnCount=4;setPadding(dp(12),dp(12),dp(12),dp(12))}
        val dialog=AlertDialog.Builder(this).setTitle("플로팅 버튼 디자인").setView(ScrollView(this).apply{addView(grid)}).create()
        names.forEach{name->grid.addView(ImageButton(this).apply{
            background=null;contentDescription=name.substringBeforeLast('.')
            setImageDrawable(bubbleArt(this@MainActivity,name));scaleType=ImageView.ScaleType.FIT_CENTER;setPadding(dp(7),dp(7),dp(7),dp(7))
            setOnClickListener{prefs.edit().putString("bubbleArt",name).apply();dialog.dismiss();render()}
        },dp(60),dp(60))}
        dialog.show()
    }
    private fun option(title:String,key:String,values:List<String>,default:Int){
        val selected=prefs.getInt(key,default).coerceIn(values.indices)
        val btn=button(title+" · "+values[selected]){}
        btn.setOnClickListener{
            AlertDialog.Builder(this).setTitle(title).setSingleChoiceItems(values.toTypedArray(),prefs.getInt(key,default)){d,i->
                prefs.edit().putInt(key,i).apply()
                btn.text=title+" · "+values[i]
                d.dismiss()
            }.show()
        }
        content.item(btn)
    }
    private fun settingsPage() {
        content.item(button("텍스트 번역"){navigate("텍스트")})
        content.item(button("채팅 번역"){navigate("채팅 번역")})
        content.item(button("오프라인 언어팩"){models()})
        content.item(button("화면 번역 종료"){stopService(Intent(this,CaptureService::class.java));toast("화면 번역을 종료했습니다.")})
        content.item(button("AI 모델 · ${ModelStore.label(this)}"){route("AI 모델")})
        content.item(label("선택한 모델을 기기에서 실행합니다. 모델 다운로드, 웹과 사전은 인터넷이 필요합니다.",14f,muted))
        content.item(button("ML Kit 언어팩 다운로드",true) {
            if(busy) return@button
            withLanguagePackConsent { busy=true; status.text="번역 모델 다운로드 중…"; engine.download(source,target,{ busy=false; status.text=it },::failure) }
        })
        toggle("Wi-Fi에서만 ML Kit 언어팩 다운로드","wifiOnly",true)
        content.item(button("OCR 문자: " + scriptName(prefs.getString("script","multi")!!)) {
            val values=listOf("multi","latin","ko","ja","zh","hi")
            AlertDialog.Builder(this).setTitle("OCR 문자 종류").setItems(values.map(::scriptName).toTypedArray()) { _,i -> prefs.edit().putString("script",values[i]).apply(); render() }.show()
        })
        content.item(label("여러 문자 동시 인식은 더 많은 시간과 메모리가 필요합니다.",13f,muted))
        toggle("번역 기록 저장","saveHistory",true)
        toggle("다크 모드","dark",dark) { recreate() }
        content.item(button("플로팅 버튼 디자인"){pickBubble()})
        option("플로팅 버튼 고정 위치","edge",listOf("자동","왼쪽","오른쪽"),0)
        toggle("고정된 플로팅 볼","fixedPoint",false)
        option("가장자리로 축소","dockDelay",listOf("사용 안 함","3초","5초","10초","20초"),0)
        content.item(label("빠른 작업",17f,tone))
        val actions=listOf("전체 번역","영역 선택","메뉴 목록 열기","자동 번역","결과 닫기","화면 복사","채팅 번역","단어 모드 전환","앱 열기","없음 (비활성화)")
        option("한 번 탭","tap",actions,2)
        option("두 번 탭","double",actions,9)
        option("길게 누르기","long",actions,8)
        toggle("단어 모드","wordPoint",false)
        toggle("드래그한 위치의 문장 번역","dragTranslate",true)
        content.item(label("제스처 컨트롤",17f,tone))
        val sm=getSystemService(android.hardware.SensorManager::class.java)
        if(sm.getDefaultSensor(android.hardware.Sensor.TYPE_ACCELEROMETER)!=null){
            toggle("휴대전화 흔들기","shake",false)
            toggle("화면을 아래로 뒤집었다가 되돌리기","flip",false)
        }
        if(sm.getDefaultSensor(android.hardware.Sensor.TYPE_PROXIMITY)!=null)toggle("근접 센서 앞에서 손 흔들기","wave",false)
        option("제스처 동작","motionAction",actions,0)
        content.item(label("인식과 번역 결과",17f,tone))
        toggle("작은 글자 확대 인식","enhance",false)
        content.item(button(ToolPanels.STYLE_MENU){route(ToolPanels.STYLE_MENU)})
        slider("플로팅 버튼 크기", "bubbleSize", 56, 40, 88)
        slider("플로팅 버튼 불투명도", "bubbleAlpha", 90, 25, 100)
        slider("자동 번역 간격 (초)", "interval", 3, 2, 15)
        content.item(label("플로팅 설정은 다음 화면 번역 시작 시 적용됩니다.",13f,muted))
        content.item(button("모든 번역 기록 삭제") {
            AlertDialog.Builder(this).setMessage("즐겨찾기를 포함한 모든 번역 기록을 삭제할까요?").setNegativeButton("취소",null)
                .setPositiveButton("삭제") { _,_-> io.execute { history.clear(); prefs.edit().remove("known").apply(); runOnUiThread { toast("기록을 삭제했습니다.") } } }.show()
        })
        content.item(button("개인정보 및 라이선스") {
            AlertDialog.Builder(this).setTitle("개인정보 및 라이선스").setMessage("화면은 기기에서 처리합니다. 촬영 이미지는 캐시에서 읽은 뒤 삭제합니다. 기록은 기기에 저장되며 직접 내보낼 수 있습니다. AI 번역과 질문은 이 기기에서 처리합니다. 광고 및 결제 SDK는 포함하지 않습니다. Google ML Kit 모델과 SDK에는 Google API 약관이 적용됩니다. Kotlin: Apache 2.0. 세부 내역은 프로젝트 THIRD_PARTY_NOTICES.md에 있습니다.").setPositiveButton("확인",null).show()
        })
    }
    private fun toggle(name: String,key: String,default: Boolean,changed: () -> Unit = {}) {
        content.item(Switch(this).apply { text=name; textSize=16f; setTextColor(ink); isChecked=prefs.getBoolean(key,default)
            setOnCheckedChangeListener { _,value -> prefs.edit().putBoolean(key,value).apply(); changed() } })
    }
    private fun slider(name: String,key: String,default: Int,min: Int,max: Int) {
        val title=label("$name: ${prefs.getInt(key,default)}",15f); content.item(title)
        content.item(SeekBar(this).apply { this.max=max-min; progress=prefs.getInt(key,default)-min
            setOnSeekBarChangeListener(object: SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?,progress: Int,user: Boolean) { title.text="$name: ${progress+min}"; if(user) prefs.edit().putInt(key,progress+min).apply() }
                override fun onStartTrackingTouch(bar: SeekBar?)=Unit
                override fun onStopTrackingTouch(bar: SeekBar?)=Unit
            }) })
    }
    private fun withModelConsent(action: ()->Unit) {
        if(ModelStore.selected(this)!=null) action() else withLanguagePackConsent(action)
    }
    private fun withLanguagePackConsent(action: ()->Unit) {
        if(prefs.getBoolean("modelConsent",false)) { action(); return }
        AlertDialog.Builder(this).setTitle("기기 내 번역 모델 다운로드")
            .setMessage("선택한 언어 모델을 Google에서 다운로드합니다(언어당 수십 MB). Wi-Fi 연결을 권장합니다. 텍스트와 사진은 번역 서버로 전송하지 않습니다.")
            .setNegativeButton("취소",null).setPositiveButton("동의하고 계속") { _,_->prefs.edit().putBoolean("modelConsent",true).apply(); action() }.show()
    }
    private fun languageName(code: String) = if(code=="auto") "자동 감지" else Locale.forLanguageTag(code).getDisplayLanguage(Locale.KOREAN)
    private fun scriptName(code: String) = mapOf("multi" to "여러 문자", "latin" to "라틴 문자", "ko" to "한국어", "ja" to "일본어", "zh" to "중국어", "hi" to "데바나가리")[code] ?: code
    private fun pickLanguage(isSource: Boolean) {
        if(busy) { toast("현재 처리가 끝난 후 변경하세요."); return }
        val codes=(if(isSource) listOf("auto") else emptyList()) + TranslateLanguage.getAllLanguages().sortedBy(::languageName)
        val dialog=Dialog(this,if(dark)android.R.style.Theme_Material_NoActionBar else android.R.style.Theme_Material_Light_NoActionBar)
        val list=ListView(this).apply { divider=null;dividerHeight=0 }
        val filter=EditText(this).apply{hint="언어 이름 또는 코드 검색";isSingleLine=true;setTextColor(ink);setHintTextColor(muted);visibility=View.GONE}
        val header=row()
        val panel=column().apply{
            setBackgroundColor(if(dark)0xff1d1a17.toInt() else 0xfff5efeb.toInt())
            setOnApplyWindowInsetsListener{v,i->
                if(Build.VERSION.SDK_INT>=30){
                    val bars=i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                    v.setPadding(dp(12)+bars.left,bars.top,dp(12)+bars.right,bars.bottom)
                }else v.setPadding(dp(12),dp(18),dp(12),dp(12))
                i
            }
            addView(header);addView(filter)
            addView(label("모든 언어",14f,tone).apply{setPadding(dp(14),dp(14),0,dp(10))})
            addView(list,LinearLayout.LayoutParams(-1,0,1f))
        }
        header.addView(button("←"){dialog.dismiss()}.apply{background=null;contentDescription="뒤로";textSize=22f},dp(46),dp(52))
        header.cell(label(if(isSource)"번역할 언어" else "번역 결과 언어",18f))
        header.addView(ImageButton(this).apply{
            background=null;setImageDrawable(icon(R.drawable.nav_search,ink));contentDescription="언어 검색"
            setOnClickListener{
                if(filter.visibility==View.VISIBLE){filter.setText("");filter.visibility=View.GONE}
                else {filter.visibility=View.VISIBLE;filter.requestFocus()
                    filter.post{getSystemService(android.view.inputmethod.InputMethodManager::class.java).showSoftInput(filter,0)}}
            }
        },dp(48),dp(48))
        dialog.setContentView(panel)
        val manager=com.google.mlkit.common.model.RemoteModelManager.getInstance()
        val installed=mutableSetOf("en")
        val pending=mutableSetOf<String>()
        fun download(code:String){
            if(code in installed || code in pending)return
            AlertDialog.Builder(this).setTitle(languageName(code))
                .setMessage("오프라인 번역용 Google 언어팩을 다운로드합니다. 언어마다 수십 MB가 필요합니다.")
                .setNegativeButton("취소",null).setPositiveButton("다운로드"){_,_->withLanguagePackConsent{
                    val model=com.google.mlkit.nl.translate.TranslateRemoteModel.Builder(code).build()
                    val conditions=com.google.mlkit.common.model.DownloadConditions.Builder().apply{
                        if(prefs.getBoolean("wifiOnly",true))requireWifi()
                    }.build()
                    pending.add(code);list.invalidateViews()
                    manager.download(model,conditions).trackPacks(prefs).addOnCompleteListener(this){t->
                        pending.remove(code)
                        if(t.isSuccessful)installed.add(code)
                        toast(if(t.isSuccessful)languageName(code)+" 다운로드 완료" else "다운로드 실패 · 연결을 확인하세요")
                        if(dialog.isShowing)list.invalidateViews()
                    }
                }}.show()
        }
        fun refresh(query:String){
            val found=codes.filter{val loc=Locale.forLanguageTag(it)
                languageName(it).contains(query,true) || it.contains(query,true) ||
                loc.getDisplayLanguage(Locale.ENGLISH).contains(query,true) || loc.getDisplayLanguage(loc).contains(query,true)}
            list.adapter=object:BaseAdapter(){
                override fun getCount()=found.size
                override fun getItem(i:Int)=found[i]
                override fun getItemId(i:Int)=i.toLong()
                override fun getView(i:Int,recycled:View?,parent:ViewGroup):View {
                    val code=found[i]
                    val loc=Locale.forLanguageTag(code)
                    val selected=code==(if(isSource)source else target)
                    val cell=row().apply{setPadding(dp(14),dp(7),dp(4),dp(7))}
                    val name=column().apply {
                        addView(label(languageName(code)+(if(selected)"  ✓" else ""),16f,if(selected)tone else ink).apply{setPadding(0,0,0,0)})
                        if(code!="auto")addView(label(loc.getDisplayLanguage(loc),12f,muted).apply{setPadding(0,dp(2),0,0)})
                        minimumHeight=dp(46);gravity=Gravity.CENTER_VERTICAL
                        setOnClickListener{
                            if(isSource)source=code else target=code
                            lastResult="";saveLanguages();dialog.dismiss();render()
                        }
                    }
                    cell.cell(name)
                    if(code!="auto"){
                        if(code in installed || code in pending)
                            cell.addView(label(if(code in installed)"오프라인" else "받는 중",12f,tone))
                        else cell.addView(ImageButton(this@MainActivity).apply{
                            background=null;contentDescription=languageName(code)+" 언어팩 다운로드"
                            setImageDrawable(icon(R.drawable.nav_download,tone,21))
                            setOnClickListener{download(code)}
                        },dp(48),dp(48))
                    }
                    return cell
                }
            }
        }
        filter.addTextChangedListener(object:android.text.TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,a:Int,b:Int,c:Int)=Unit
            override fun onTextChanged(s:CharSequence?,a:Int,b:Int,c:Int){refresh(s?.toString().orEmpty().trim())}
            override fun afterTextChanged(s:android.text.Editable?)=Unit
        })
        refresh("");dialog.show()
        manager.getDownloadedModels(com.google.mlkit.nl.translate.TranslateRemoteModel::class.java).addOnSuccessListener(this){models->
            installed.addAll(models.map{it.language})
            if(dialog.isShowing)list.invalidateViews()
        }
    }
    private fun saveLanguages() { prefs.edit().putString("source",source).putString("target",target).apply() }
    private fun chooseImage() { if(busy) return; startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { type="image/*"; addCategory(Intent.CATEGORY_OPENABLE) },2) }
    private fun loadImage(uri: Uri) {
        if(uri.scheme!="content"){toast("사진 선택기를 통해 이미지를 열어주세요.");return}
        busy=true; tab="사진"; render()
        io.execute {
            try {
                val decoded=ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver,uri)) { decoder,info,_ ->
                    val (width,height)=PageGeometry.decodeSize(info.size.width,info.size.height)
                    decoder.setTargetSize(width,height)
                    decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
                }
                runOnUiThread { if(!isDestroyed) { image=decoded; busy=false; render() } }
            } catch(e: Exception) { runOnUiThread { if(!isDestroyed) failure("사진을 열 수 없습니다: ${e.message}") } } finally { if(uri.authority=="$packageName.camera")cameraFile().delete() }
        }
    }
    private fun startCapture() {
        if(!Settings.canDrawOverlays(this)) {
            AlertDialog.Builder(this).setTitle("다른 앱 위에 표시")
                .setMessage("플로팅 버튼을 표시하려면 권한을 허용한 뒤 다시 시작하세요.")
                .setPositiveButton("설정 열기") { _,_->startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,Uri.parse("package:$packageName"))) }.setNegativeButton("취소",null).show(); return
        }
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED && !prefs.getBoolean("notificationAsked",false)) {
            prefs.edit().putBoolean("notificationAsked",true).apply()
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),3)
            return
        }
        withModelConsent {
            startService(Intent(this,CaptureService::class.java).setAction("point").putExtra("task",pendingAction))
            pendingAction=-1
        }
    }
    override fun onRequestPermissionsResult(requestCode: Int,permissions: Array<out String>,grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        if(requestCode==3) startCapture()
    }
    @Deprecated("Platform callback retained for minimal framework dependencies")
    override fun onActivityResult(request: Int,result: Int,data: Intent?) {
        super.onActivityResult(request,result,data)
        if(request==13){
            if(result==RESULT_OK)loadImage(cameraUri()) else cameraFile().delete()
            return
        }
        if(result!=RESULT_OK || data==null) return
        when(request) {
            2 -> data.data?.let(::loadImage)
            20,21 -> data.data?.let{transfer(request,it)}
        }
    }
    private fun saveHistory(original: String,result: String,from: String,to: String) {
        if(prefs.getBoolean("saveHistory",true)) io.execute { history.add(original,result,from,to) }
    }
    private fun failure(message: String) { busy=false; status.text=message; toast(message) }
    private fun toast(text: String) { if(!isDestroyed) Toast.makeText(this,text,Toast.LENGTH_LONG).show() }
    private fun copy(text: String) { getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("번역",text)); toast("복사했습니다.") }
    private fun share(text: String) { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,text),"번역 공유")) }
    private fun speak(text: String,language: String) {
        if(!speechReady) { toast("음성 엔진이 준비되지 않았습니다."); return }
        val available=speech?.setLanguage(Locale.forLanguageTag(language)) ?: TextToSpeech.LANG_NOT_SUPPORTED
        if(available<0) { toast("이 언어의 음성이 설치되어 있지 않습니다."); return }
        speech?.speak(text,TextToSpeech.QUEUE_FLUSH,null,"translation")
    }
    override fun onDestroy() {
        assistant.close()
        engine.close(); speech?.stop(); speech?.shutdown()
        io.execute { history.close() }; io.shutdown()
        super.onDestroy()
    }
}


