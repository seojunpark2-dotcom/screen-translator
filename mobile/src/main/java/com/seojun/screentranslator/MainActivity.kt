package com.seojun.screentranslator

import android.Manifest
import android.app.*
import android.content.*
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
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
    private val assistant=AssistantClient()

    private val io = Executors.newSingleThreadExecutor()
    private lateinit var root: LinearLayout
    private lateinit var content: LinearLayout
    private lateinit var status: TextView
    private lateinit var sourceButton: Button
    private lateinit var targetButton: Button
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
    private val green = Color.rgb(16, 185, 129)
    private val ink get() = if (dark) Color.rgb(232,239,237) else Color.rgb(27,42,37)
    private val muted get() = if (dark) Color.rgb(168,183,177) else Color.rgb(102,120,113)
    private val surface get() = if (dark) Color.rgb(27,39,34) else Color.WHITE
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    override fun onCreate(state: Bundle?) {
        prefs = getSharedPreferences("settings", MODE_PRIVATE)
        migrateReview()
        dark = prefs.getBoolean("dark", false)
        setTheme(if (dark) R.style.AppThemeDark else R.style.AppTheme)
        super.onCreate(state)
        source = prefs.getString("source", "auto")!!; target = prefs.getString("target", "ko")!!
        draft = state?.getString("draft") ?: ""
        tab=state?.getString("tab")?:"홈"
        engine = TranslationEngine(this); history = HistoryStore(this)
        speech = TextToSpeech(this) { speechReady = it == TextToSpeech.SUCCESS }
        render()
        if(state==null)handleIncoming(intent)
        if (!prefs.getBoolean("onboarded", false)) {
            AlertDialog.Builder(this).setTitle("스크린번역 시작하기")
                .setMessage("다른 앱 위의 플로팅 버튼으로 화면을 번역합니다. 화면 공유는 시작할 때 직접 승인하며, 중지는 알림에서 할 수 있습니다. 이미지와 텍스트는 기기에서 처리됩니다. 번역 모델은 최초 다운로드가 필요합니다.")
                .setPositiveButton("확인") { _, _ -> prefs.edit().putBoolean("onboarded", true).apply() }.show()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) { outState.putString("tab",tab);outState.putString("draft", draft); super.onSaveInstanceState(outState) }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); handleIncoming(intent) }
    private fun handleIncoming(incoming: Intent) {
        if(incoming.action=="translator.TEXT"){tab="텍스트";render();return}
        val shared = incoming.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString() ?: incoming.getStringExtra(Intent.EXTRA_TEXT)
        if (shared != null && incoming.action in listOf(Intent.ACTION_PROCESS_TEXT,Intent.ACTION_SEND)) { lastResult=""; draft = shared; tab = "텍스트"; render() }
        @Suppress("DEPRECATION")
        val uri = incoming.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        if(uri!=null && incoming.action==Intent.ACTION_SEND && incoming.type?.startsWith("image/")==true && uri.scheme=="content" && uri.authority!="$packageName.camera"){
            AlertDialog.Builder(this).setTitle("공유된 사진을 열까요?").setNegativeButton("취소",null).setPositiveButton("열기"){_,_->loadImage(uri)}.show()
        }
    }

    private val tone get()=if(dark) Color.rgb(1,235,157) else Color.rgb(0,125,88)
    private val wash get()=if(dark) Color.rgb(20,60,49) else Color.rgb(224,249,240)
    private fun icon(id:Int, tint:Int=ink, size:Int=24)=getDrawable(id)!!.mutate().apply {
        setBounds(0,0,dp(size),dp(size));setTint(tint)
    }
    private fun navigate(name:String){searchText="";tab=name;render()}
    @Deprecated("Framework navigation")
    override fun onBackPressed(){
        if(tab=="홈"||intent.action==Intent.ACTION_PROCESS_TEXT) finish() else navigate("홈")
    }
    private fun box(color: Int = surface, radius: Int = 18) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }
    private fun label(value: String, size: Float = 16f, color: Int = ink) = TextView(this).apply { text = value; textSize = size; setTextColor(color); setPadding(0, dp(7), 0, dp(7)) }
    private fun button(value: String, primary: Boolean = false, action: () -> Unit) = Button(this).apply {
        text = value; isAllCaps = false; textSize = 15f;stateListAnimator=null;elevation=0f; minHeight = dp(48)
        setTextColor(if (primary) Color.WHITE else ink); background = box(if (primary) Color.rgb(0,132,94) else surface, 14); minimumWidth=0;minWidth=0;setPadding(dp(5),dp(6),dp(5),dp(6))
        setOnClickListener { action() }
    }
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun LinearLayout.item(view: View, height: Int = -2) { addView(view, LinearLayout.LayoutParams(-1, height).apply { bottomMargin = dp(12) }) }
    private fun LinearLayout.cell(view: View, weight: Float = 1f) { addView(view, LinearLayout.LayoutParams(0,-2,weight).apply { marginEnd = dp(5) }) }
    
    private fun render() {
        generation++
        root = column().apply { setBackgroundColor(if(dark) Color.rgb(16,25,21) else Color.rgb(245,248,246)) }
        root.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(bars.left,bars.top,bars.right,bars.bottom)
            } else { @Suppress("DEPRECATION") v.setPadding(0,insets.systemWindowInsetTop,0,insets.systemWindowInsetBottom) }
            insets
        }
        val head = row().apply { setPadding(dp(20),dp(10),dp(20),dp(8)) }
        head.addView(ImageView(this).apply {
            setImageResource(R.drawable.brand);background=box(green,12)
        },LinearLayout.LayoutParams(dp(40),dp(40)).apply{marginEnd=dp(10)})
        head.cell(label(if(tab=="홈") "스크린번역" else if(tab=="즐겨찾기") "단어장" else tab,21f).apply{setTypeface(null,Typeface.BOLD)})
        fun headIcon(id:Int,title:String,action:()->Unit){
            head.addView(ImageButton(this).apply{background=null;setImageDrawable(icon(id));contentDescription=title;setOnClickListener{action()}},dp(44),dp(46))
        }
        headIcon(R.drawable.nav_history,"번역 기록"){navigate("기록")}
        headIcon(R.drawable.nav_settings,"설정 열기"){navigate("설정")}
        root.addView(head)
        val languages = row().apply { setPadding(dp(16),0,dp(16),dp(6)) }
        sourceButton = button(languageName(source)) { pickLanguage(true) }
        targetButton = button(languageName(target)) { pickLanguage(false) }
        languages.cell(sourceButton); languages.cell(button("⇄") {
            if (busy) return@button
            if (source == "auto") { toast("언어를 교환하려면 원본 언어를 선택하세요."); return@button }
            val old=source; source=target; target=old; lastResult="";saveLanguages(); render()
        },0.35f); languages.cell(targetButton); if(tab !in listOf("기록","즐겨찾기"))root.addView(languages)
        val scroll = ScrollView(this).apply { isFillViewport = true }
        content=column().apply { setPadding(dp(20),dp(12),dp(20),dp(12)) }
        scroll.addView(content); root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        status=label(if(busy) "처리 중… 모델이 없으면 다운로드에 시간이 걸릴 수 있습니다." else "",13f,muted)
        status.visibility=if(busy) View.VISIBLE else View.GONE
        status.addTextChangedListener(object:android.text.TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,a:Int,b:Int,c:Int)=Unit
            override fun onTextChanged(s:CharSequence?,a:Int,b:Int,c:Int){status.visibility=if(s.isNullOrEmpty())View.GONE else View.VISIBLE}
            override fun afterTextChanged(s:android.text.Editable?)=Unit
        })
        content.item(status)
        when(tab) { "홈" -> home(); "텍스트","채팅 번역" -> textPage(); "사진" -> imagePage(); "기록" -> historyPage(false); "즐겨찾기" -> historyPage(true); "설정" -> settingsPage() }
        val nav=row().apply { setPadding(dp(6),dp(5),dp(6),dp(5)); setBackgroundColor(surface) }
        listOf("홈" to R.drawable.nav_home,"텍스트" to R.drawable.nav_text,"사진" to R.drawable.nav_photo,"단어장" to R.drawable.nav_word,"설정" to R.drawable.nav_settings).forEach { (name,res) ->
            val dest=if(name=="단어장") "즐겨찾기" else name
            val tint=if(tab==dest) tone else muted
            nav.cell(button(name){navigate(dest)}.apply{
                textSize=12f;gravity=Gravity.CENTER;setTextColor(tint);isSelected=tab==dest
                setCompoundDrawables(null,icon(res,tint,23),null,null);compoundDrawablePadding=dp(3)
                if(isSelected) background=box(wash,18)
            })
        }
        root.addView(nav); setContentView(root); root.requestApplyInsets()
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
            val rows=history.list(true,null).distinctBy{it.original.lowercase()}.shuffled()
            runOnUiThread{
                if(isDestroyed || token!=generation)return@runOnUiThread
                if(rows.isEmpty()){toast("단어장에 번역을 저장한 뒤 시작하세요.");return@runOnUiThread}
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
                    val options=(rows.filter{it.translated!=right.translated}.shuffled().take(3)+right).map{it.original}.shuffled()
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
        if(!correct){
            schedule.edit().remove("count_"+id).remove("due_"+id).apply()
        }else{
            val streak=schedule.getInt("count_"+id,0)+1
            schedule.edit().putInt("count_"+id,streak)
                .putLong("due_"+id,ReviewTime.next(streak,System.currentTimeMillis())).apply()
        }
    }
    private fun study() {
        val schedule=getSharedPreferences("review",MODE_PRIVATE)
        val token=generation
        io.execute {
            val all=history.list(true, null)
            runOnUiThread {
                if(isDestroyed || token!=generation)return@runOnUiThread
                val now=System.currentTimeMillis()
                val due=all.filter{ReviewTime.due(schedule.getLong("due_"+it.id,0L),now)}.shuffled().toMutableList()
                if(due.isEmpty()){
                    toast(if(all.isEmpty()) "번역 기록에서 별표를 눌러 단어를 저장하세요." else "복습을 마쳤습니다.")
                    return@runOnUiThread
                }
                fun show(index:Int){
                    if(index>=due.size){toast("오늘의 복습을 마쳤습니다.");render();return}
                    val entry=due[index]
                    AlertDialog.Builder(this).setTitle("단어장   ${index+1} / ${due.size}")
                        .setMessage(entry.original)
                        .setNeutralButton("닫기",null)
                        .setPositiveButton("뜻 확인"){_,_->
                            AlertDialog.Builder(this).setTitle(entry.original).setMessage(entry.translated)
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

    private fun home() {
        val hero=column().apply {background=box(surface,22);setPadding(dp(16),dp(14),dp(16),dp(16))}
        val line=row()
        val copy=column()
        copy.addView(label("화면 번역",21f).apply{setTypeface(null,Typeface.BOLD)})
        copy.addView(label(if(prefs.getBoolean("wordPoint",false))"드래그하여 단어 뜻 확인" else "버블을 글자 위로 드래그하세요",13f,muted))
        line.cell(copy)
        line.addView(ImageView(this).apply {
            setImageDrawable(bubbleArt(this@MainActivity));contentDescription="버블 디자인";setOnClickListener{pickBubble()}
        },dp(54),dp(54))
        hero.addView(line)
        hero.addView(button("플로팅 버튼 시작",true){startCapture()}.apply{
            setCompoundDrawables(icon(R.drawable.nav_play,Color.WHITE),null,null,null);setPadding(dp(14),0,dp(14),0)
        },LinearLayout.LayoutParams(-1,dp(48)).apply{topMargin=dp(9)})
        content.item(hero)
        val grid=column().apply{background=box(surface,22);setPadding(dp(6),dp(9),dp(6),dp(9))}
        fun tool(name:String,id:Int,action:()->Unit)=button(name,false,action).apply{
            setCompoundDrawables(null,icon(id,tone,26),null,null)
            compoundDrawablePadding=dp(6);textSize=13f;gravity=Gravity.CENTER
            minimumHeight=dp(68)
        }
        grid.addView(row().apply{
            cell(tool("사진 번역",R.drawable.nav_photo){navigate("사진")})
            cell(tool("만화 번역",R.drawable.nav_book){startActivity(Intent(this@MainActivity,MangaActivity::class.java))})
            cell(tool("웹 번역",R.drawable.nav_web){startActivity(Intent(this@MainActivity,ReaderActivity::class.java))})
        })
        grid.addView(row().apply{
            cell(tool("채팅 번역",R.drawable.nav_chat){navigate("채팅 번역")})
            cell(tool("단어장",R.drawable.nav_word){navigate("즐겨찾기")})
            cell(tool("번역 기록",R.drawable.nav_history){navigate("기록")})
        })
        content.item(grid)
        content.item(button("오프라인 언어팩"){models()}.apply{
            setCompoundDrawables(icon(R.drawable.nav_download,tone),null,icon(R.drawable.nav_arrow,muted),null)
            setPadding(dp(16),dp(8),dp(16),dp(8));compoundDrawablePadding=dp(12);gravity=Gravity.CENTER_VERTICAL
        })
    }

    private val dialogue=mutableListOf<Pair<String,String>>()
    private fun askAi(text:String, picture:Bitmap?=null, chat:Boolean=false){
        if(busy)return
        if(text.isBlank() && picture==null){toast("먼저 내용을 입력하세요.");return}
        val choices=if(chat)listOf("대화 이어가기") else if(picture!=null) listOf("이미지 번역","글자 추출","이미지 요약","만화 말풍선 번역") else listOf("자연스럽게","격식 있게","친구에게","직역","요약","사전 풀이")
        fun request(mode:String){
            val language=languageName(target)
            val task=when(mode){
                "대화 이어가기"->"Answer the question in $language. Be concise."
                "요약","이미지 요약"->"Summarize in $language."
                "사전 풀이"->"Give a dictionary definition, part of speech, two examples and related words in $language. Explicitly flag uncertain meanings."
                "글자 추출"->"Transcribe all visible text in reading order in its original language. Only the transcription."
                "만화 말풍선 번역"->"Translate the comic dialogue (including vertical lines) into $language in reading order. One line per bubble. Only translated text."
                else->"Translate the provided content into $language. Style: $mode. Output only the translation."
            }
            val historyForRequest=if(chat) dialogue.takeLast(3) else emptyList()
            val note=if(picture!=null)"선택한 사진" else if(chat)"이번 질문과 직전 ${historyForRequest.size}개 대화" else "입력한 텍스트"
            val server=if(assistant.emulator)"에뮬레이터가 실행 중인 PC" else "기기의 로컬 서버(또는 직접 연결한 ADB 포트)"
            AlertDialog.Builder(this).setTitle("AI · $mode")
                .setMessage("$note 내용을 ${server}의 Ollama(qwen3.5:4b)로 보냅니다. 로컬 모델이 실행 중일 때만 사용할 수 있습니다.\n\n${text.take(140)}")
                .setNegativeButton("취소",null)
                .setPositiveButton("보내기"){_,_->
                    if(busy)return@setPositiveButton
                    busy=true;status.text="로컬 AI가 처리 중입니다…"
                    val to=target
                    assistant.worker.execute{
                        val reply=runCatching{assistant.run(task,text,picture,historyForRequest)}
                        runOnUiThread{
                            if(isDestroyed||isFinishing)return@runOnUiThread
                            busy=false;status.text=""
                            reply.onSuccess{answer->
                                if(chat){dialogue.add(text to answer);if(dialogue.size>20)dialogue.removeAt(0)}
                                val body=label(answer,17f).apply{setTextIsSelectable(true);setPadding(dp(22),dp(12),dp(22),dp(12))}
                                AlertDialog.Builder(this).setTitle("AI · $mode").setView(ScrollView(this).apply{addView(body)})
                                    .setPositiveButton("확인",null).setNeutralButton("복사"){_,_->copy(answer)}
                                    .setNegativeButton(if(chat)"새 질문" else "공유"){_,_->if(chat){draft="";navigate("채팅 번역")}else share(answer)}.show()
                                if(chat && tab=="채팅 번역")render()
                            }.onFailure{failure(if(it is java.io.IOException)"로컬 AI에 연결하지 못했습니다. Ollama와 qwen3.5:4b 실행 상태를 확인하세요." else it.message?:"모델 응답을 확인하세요.")}
                        }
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
                busy=true; status.text="번역 중… 처음에는 모델을 다운로드합니다."
                val from=source; val to=target
                engine.translate(text,from,to,{ translated ->
                    busy=false; lastOriginal=text; lastResult=translated; lastLanguage=to; saveHistory(text,translated,from,to)
                    render()
                },::failure)
            }
        })
        if(lastResult.isNotBlank() && lastOriginal==draft.trim() && lastLanguage==target) showResult(lastOriginal,lastResult,lastLanguage)
        content.item(button(if(tab=="채팅 번역")"AI에게 질문" else "AI 문체 번역 · 요약 · 사전"){askAi(draft,chat=tab=="채팅 번역")})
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
                        lastOriginal=blocks.joinToString("\n") { it.original }; lastResult=blocks.joinToString("\n") { it.translated };lastLanguage=to
                        saveHistory(lastOriginal,lastResult,from,to)
                        val comparison=ImageTranslationView(this,bitmap,blocks)
                        AlertDialog.Builder(this).setTitle("번역 결과 · 탭하여 원문 보기").setView(comparison)
                            .setPositiveButton("닫기",null).setNeutralButton("복사") { _,_->copy(lastResult) }.show()
                        status.text="번역 완료"
                    },::failure)
                }
            })
            content.item(button("AI 이미지 번역 · 글자 추출"){askAi("",bitmap)})
        } ?: content.item(label("사진 선택 또는 촬영 후 기기에서 번역하세요. AI 모드는 전송 전에 확인합니다.",15f,muted))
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
                history.readableDatabase.rawQuery("SELECT id FROM history WHERE favorite=1",null).use{cursor->
                    while(cursor.moveToNext()){
                        val at=schedule.getLong("due_"+cursor.getLong(0),0L)
                        if(ReviewTime.due(at,now))due++ else next=minOf(next,at)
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
                        manager.deleteDownloadedModel(model).addOnSuccessListener(this){models()}.addOnFailureListener(this){toast("사용 중인 언어팩입니다.")}
                    }.show()
                }else withModelConsent{
                    val conditions=com.google.mlkit.common.model.DownloadConditions.Builder().apply{if(prefs.getBoolean("wifiOnly",true))requireWifi()}.build()
                    status.text=languageName(code)+" 언어팩 다운로드 중…"
                    manager.download(model,conditions).addOnSuccessListener(this){status.text=languageName(code)+" 다운로드 완료"}.addOnFailureListener(this){status.text="다운로드 실패 · 네트워크를 확인하세요."}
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
                prefs.edit().putInt(key,i).apply();btn.text=title+" · "+values[i];d.dismiss()
            }.show()
        }
        content.item(btn)
    }
    private fun settingsPage() {
        content.item(button("오프라인 언어팩"){models()})
        content.item(button("화면 번역 종료"){stopService(Intent(this,CaptureService::class.java));toast("화면 번역을 종료했습니다.")})
        content.item(label("번역 엔진: ML Kit 온디바이스",17f))
        content.item(label("기본 번역은 기기에서 처리합니다. 웹과 사전은 인터넷을 사용하며 AI 기능은 확인 후 로컬 Ollama에 연결합니다.",14f,muted))
        content.item(button("번역 모델 다운로드",true) {
            if(busy) return@button
            withModelConsent { busy=true; status.text="번역 모델 다운로드 중…"; engine.download(source,target,{ busy=false; status.text=it },::failure) }
        })
        toggle("Wi-Fi에서만 모델 다운로드","wifiOnly",true)
        content.item(button("OCR 문자: " + scriptName(prefs.getString("script","multi")!!)) {
            val values=listOf("multi","latin","ko","ja","zh","hi")
            AlertDialog.Builder(this).setTitle("OCR 문자 종류").setItems(values.map(::scriptName).toTypedArray()) { _,i -> prefs.edit().putString("script",values[i]).apply(); render() }.show()
        })
        content.item(label("여러 문자 동시 인식은 더 많은 시간과 메모리가 필요합니다.",13f,muted))
        toggle("번역 기록 저장","saveHistory",true)
        toggle("다크 모드","dark",false) { recreate() }
        content.item(button("플로팅 버튼 디자인"){pickBubble()})
        option("플로팅 버튼 고정 위치","edge",listOf("자동","왼쪽","오른쪽"),0)
        toggle("고정된 플로팅 볼","fixedPoint",false)
        option("가장자리로 축소","dockDelay",listOf("사용 안 함","3초","5초","10초","20초"),0)
        content.item(label("빠른 작업",17f,tone))
        val actions=listOf("전체 번역","영역 선택","메뉴 목록 열기","자동 번역","결과 닫기","화면 복사","채팅 번역","단어 모드 전환")
        option("한 번 탭","tap",actions,2)
        option("두 번 탭","double",actions,1)
        option("길게 누르기","long",actions,0)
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
        option("번역 배경","resultStyle",listOf("밝게","어둡게","민트","게임 · 반투명 자막"),0)
        slider("번역 글자 크기 (%)","fontScale",100,70,150)
        slider("플로팅 버튼 크기", "bubbleSize", 56, 40, 88)
        slider("플로팅 버튼 불투명도", "bubbleAlpha", 90, 25, 100)
        slider("자동 번역 간격 (초)", "interval", 3, 2, 15)
        content.item(label("플로팅 설정은 다음 화면 번역 시작 시 적용됩니다.",13f,muted))
        content.item(button("모든 번역 기록 삭제") {
            AlertDialog.Builder(this).setMessage("즐겨찾기를 포함한 모든 번역 기록을 삭제할까요?").setNegativeButton("취소",null)
                .setPositiveButton("삭제") { _,_-> io.execute { history.clear(); prefs.edit().remove("known").apply(); runOnUiThread { toast("기록을 삭제했습니다.") } } }.show()
        })
        content.item(button("개인정보 및 라이선스") {
            AlertDialog.Builder(this).setTitle("개인정보 및 라이선스").setMessage("화면은 기기에서 처리합니다. 촬영 이미지는 캐시에서 읽은 뒤 삭제합니다. 기록은 기기에 저장되며 직접 내보낼 수 있습니다. AI 요청은 동의 후 로컬 서버로 전송됩니다. 광고 및 결제 SDK는 포함하지 않습니다. Google ML Kit 모델과 SDK에는 Google API 약관이 적용됩니다. Kotlin: Apache 2.0. 세부 내역은 프로젝트 THIRD_PARTY_NOTICES.md에 있습니다.").setPositiveButton("확인",null).show()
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
            setBackgroundColor(if(dark)Color.rgb(20,27,24) else Color.rgb(244,244,244))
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
                .setNegativeButton("취소",null).setPositiveButton("다운로드"){_,_->withModelConsent{
                    val model=com.google.mlkit.nl.translate.TranslateRemoteModel.Builder(code).build()
                    val conditions=com.google.mlkit.common.model.DownloadConditions.Builder().apply{
                        if(prefs.getBoolean("wifiOnly",true))requireWifi()
                    }.build()
                    pending.add(code);list.invalidateViews()
                    manager.download(model,conditions).addOnCompleteListener(this){t->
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
            // A new consent token is requested for every session, never persisted or reused.
            val manager=getSystemService(MediaProjectionManager::class.java)
            val consent=if(Build.VERSION.SDK_INT>=34) manager.createScreenCaptureIntent(android.media.projection.MediaProjectionConfig.createConfigForDefaultDisplay()) else manager.createScreenCaptureIntent()
            startActivityForResult(consent,1)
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
            1 -> { stopService(Intent(this,CaptureService::class.java)); startForegroundService(Intent(this,CaptureService::class.java).putExtra("code",result).putExtra("data",data)); moveTaskToBack(true) }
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


