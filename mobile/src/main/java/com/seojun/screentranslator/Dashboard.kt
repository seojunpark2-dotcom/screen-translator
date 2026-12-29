package com.seojun.screentranslator

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.*

internal object HomeRules {
    val tabs = listOf("홈", "라이브러리", "탐색", "설정")
    val cards = listOf("전체 번역", "영역 번역", "자동 글로벌 번역", "자동 지역 번역", "사진 번역", "텍스트 복사")
    fun parent(page:String, previous:String) =
        if (page !in tabs && previous in tabs) previous else "홈"
    fun mode(stored:Int?, word:Boolean) = if(word) 2 else if(stored==1) 1 else 0
}

internal class Dashboard(
    private val a: Activity, private val dark: Boolean,
    private val route:(String)->Unit
) {
    private val prefs = a.getSharedPreferences("settings",0)
    private fun color(day:String,night:String) = Color.parseColor(if(dark)night else day)
    private val mangaPalette=prefs.getBoolean("mangaMode",true)
    val window = if(!mangaPalette) color("#F4F6F6","#141414") else color("#F5EFEB","#1D1A17")
    val card = if(!mangaPalette) color("#FFFFFF","#222222") else color("#FCFAF6","#28231F")
    val inner = if(!mangaPalette) color("#EAF3F1","#303030") else color("#F0E8E1","#332C27")
    val accent = if(!mangaPalette) color("#10B981","#0FA876") else color("#A66D38","#D9A473")
    val ink = color("#2D2723","#EAE1DB")
    val muted = color("#756B64","#A69E9A")
    private val icons = color("#5B524D","#D1C7C1")
    private val selected = if(!mangaPalette) color("#D8F6EB","#104F42") else color("#EED8C5","#5C3A20")
    private fun dp(n:Int) = (n*a.resources.displayMetrics.density+0.5f).toInt()
    private fun bg(fill:Int,r:Int) = GradientDrawable().apply { setColor(fill); cornerRadius=dp(r).toFloat() }
    private fun row() = LinearLayout(a).apply { gravity=Gravity.CENTER_VERTICAL }
    private fun col() = LinearLayout(a).apply { orientation=LinearLayout.VERTICAL }
    private fun slot(w:Int=-1,h:Int=-2,top:Int=0,gap:Int=0,weight:Float=0f) =
        LinearLayout.LayoutParams(if(w>0) dp(w) else w, if(h>0) dp(h) else h,weight).apply {
            topMargin=dp(top); marginStart=dp(gap)
        }
    private fun txt(value:String,size:Int=15,tint:Int=ink,bold:Boolean=false) = TextView(a).apply {
        text=value; textSize=size.toFloat(); setTextColor(tint); includeFontPadding=false
        if(bold) typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
    }
    private fun pic(id:Int,tint:Int=icons,pad:Int=0) = ImageView(a).apply {
        setImageResource(id);setColorFilter(tint);setPadding(dp(pad),dp(pad),dp(pad),dp(pad))
    }
    private fun View.on(action:()->Unit) {
        isFocusable=true
        setOnClickListener{action()}
        val value=android.util.TypedValue()
        if(a.theme.resolveAttribute(android.R.attr.selectableItemBackground,value,true)) foreground=a.getDrawable(value.resourceId)
    }
    fun heading(page:String) = row().apply {
        val primary=page in HomeRules.tabs
        setPadding(dp(if(primary)16 else 4),0,dp(if(page=="라이브러리")12 else 4),0)
        if(!primary) addView(txt("×",28).apply {
            gravity=Gravity.CENTER;contentDescription="뒤로";on{route("뒤로")}
        },slot(48,48))
        val title=when(page) {
            "홈"-> "스크린번역2"
            "즐겨찾기"->"단어장"
            "AI 번역 설정"->"AI 번역"
            "기록"->"컬렉션"
            else->page
        }
        addView(txt(title,21).apply { isSingleLine=true;ellipsize=android.text.TextUtils.TruncateAt.END },slot(0,weight=1f))
        fun tool(res:Int,desc:String,dest:String) {
            addView(pic(res,icons,12).apply { contentDescription=desc; on{route(dest)} },slot(48,48))
        }
        when(page) {
            "홈"->{
                tool(R.drawable.ref_ai,"AI Assistant","AI Assistant")
                tool(R.drawable.ref_dictionary,"Word book","즐겨찾기")
                addView(pic(R.drawable.ref_menu,icons,12).apply{contentDescription="Menu";on{menu(this)}},slot(48,48))
            }
            "즐겨찾기"->{
                tool(R.drawable.nav_search,"단어, 뜻, 원문 검색","단어 검색")
                tool(R.drawable.nav_history,"학습 통계","학습 통계")
                tool(R.drawable.ref_menu,"더보기","더보기")
            }
            "라이브러리"->tool(R.drawable.nav_search,"라이브러리 검색","라이브러리 검색")
            in HomeRules.cards->addView(txt("ⓘ",22).apply {gravity=Gravity.CENTER;contentDescription="Help";on{demo(page)}},slot(48,48))
        }
    }
    private fun menu(anchor:View) {
        val panel=col().apply { background=bg(card,12);setPadding(0,dp(8),0,dp(8)) }
        val popup=PopupWindow(panel,dp(164),-2,true).apply {
            elevation=dp(4).toFloat();isOutsideTouchable=true
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        }
        for(name in listOf("텍스트 번역","컬렉션","앱 공유","도움말")) panel.addView(txt(name,14).apply{
            setPadding(dp(12),0,0,0);gravity=Gravity.CENTER_VERTICAL;on{popup.dismiss();route(name)}
        },slot(-1,48))
        popup.showAsDropDown(anchor,0,-dp(24),Gravity.END)
    }
    fun navigation(active:String) = row().apply {
        setBackgroundColor(card);setPadding(dp(8),0,dp(8),0)
        val draws=listOf(if(active=="홈")R.drawable.ref_home else R.drawable.nav_home,R.drawable.ref_library,R.drawable.ref_explore,R.drawable.ref_settings)
        HomeRules.tabs.forEachIndexed { index,name->
            val current=active==name
            addView(col().apply {
                gravity=Gravity.CENTER;isSelected=current
                addView(pic(draws[index],if(current) ink else icons,3).apply{
                    if(current)background=bg(selected,18)
                    scaleType=ImageView.ScaleType.FIT_CENTER
                },slot(54,30))
                addView(txt(name,13,if(current)ink else muted,current),slot(-2,-2,4))
                on{route(name)}
            },slot(0,-1,weight=1f))
        }
    }
    fun floating(library:Boolean, running:Boolean) = row().apply {
        background=bg(accent,16)
        elevation=dp(5).toFloat()
        gravity=Gravity.CENTER
        if(library){
            contentDescription="만화 가져오기"
            addView(txt("+",29,Color.WHITE))
        }else{
            if(running)addView(txt("Ⅱ",19,Color.WHITE,true).apply{contentDescription="중지"}) else addView(pic(R.drawable.ref_play,Color.WHITE),slot(20,20))
            if(!running)addView(txt("시작",16,Color.WHITE,true),slot(-2,-2,gap=if(running)0 else 8))
        }
        on{route(if(library)"만화 가져오기" else if(running)"화면 번역 종료" else "시작")}
    }
    fun languages(source:String,target:String) = row().apply {
        fun lang(label:String,key:String) = txt(label,15,ink,true).apply{
            background=bg(inner,18); gravity=Gravity.CENTER;on{route(key)}
        }
        addView(lang(source,"원문 언어"),slot(0,52,weight=1f))
        addView(pic(R.drawable.ref_swap,ink,14).apply{contentDescription="Swap languages";on{route("교환")}},slot(48,48))
        addView(lang(target,"목표 언어"),slot(0,52,weight=1f))
    }
    private val explanations get()=listOf(
        if(prefs.getBoolean("fullContinuous",true)) "화면이 바뀔 때마다 자동으로 번역" else "현재 화면을 한 번만 번역",
        "선택한 콘텐츠의 정확한 번역을 위해 특정 화면 영역 선택",
        "자동 글로벌 번역: 화면의 텍스트를 즉시 번역합니다. 만화, 소설 및 모든 전체 화면 콘텐츠에 적합합니다.",
        "자동으로 화면의 일부를 번역하여 영화 및 게임 자막에 특히 적합합니다.",
        "사진이나 갤러리 이미지에서 텍스트를 번역하기 위한 이미지 번역 액세스",
        "화면상의 모든 텍스트를 클립보드에 복사하여 저장하거나 공유")
    fun home(parent:LinearLayout,source:String,target:String,code:String):TextView {
        val group=col().apply {background=bg(card,20)}
        parent.addView(group,slot())
        val first=col().apply{setPadding(dp(12),dp(12),dp(12),dp(12))}
        group.addView(first,slot())
        first.addView(languages(source,target))
        first.addView(row().apply{
            background=bg(inner,18)
            val model=ModelStore.label(a)
            val engine=if(ModelStore.selected(a)==null)"AI 모델 선택" else "AI 번역"
            addView(txt("$engine · $model",15,ink,true).apply{
                isSingleLine=true;ellipsize=android.text.TextUtils.TruncateAt.END
                contentDescription="AI 모델 선택 · $model"
                gravity=Gravity.CENTER_VERTICAL;setPadding(dp(12),0,0,0);on{route("AI 모델")}
            },slot(0,-1,weight=1f))
            addView(pic(R.drawable.ref_settings,icons,16).apply{
                contentDescription="AI 번역 설정";on{route("AI 번역 설정")}
            },slot(52,52))
        },slot(-1,52,6))
        val active=HomeRules.mode(prefs.getInt("displayMode",0),prefs.getBoolean("wordPoint",false))
        first.addView(row().apply {
            gravity=Gravity.CENTER
            listOf("간단","일반","단어").forEachIndexed { index,name->
                val chosen=index==active
                addView(row().apply {
                    gravity=Gravity.CENTER;isSelected=chosen;background=bg(if(chosen)accent else inner,22)
                    if(chosen)addView(pic(listOf(R.drawable.ref_layers,R.drawable.ref_full,R.drawable.ref_dictionary)[index],Color.WHITE),slot(18,18))
                    addView(txt(name,14,if(chosen)Color.WHITE else ink,true),slot(-2,gap=if(chosen)8 else 0))
                    on {
                        prefs.edit().putBoolean("wordPoint",index==2).putInt("displayMode",index).apply()
                        route("새로고침")
                    }
                },slot(if(chosen)84 else 57,40,gap=if(index>0)8 else 0))
            }
        },slot(-1,40,12))
        fun divider() = group.addView(View(a).apply{setBackgroundColor(window)},slot(-1,2))
        divider()
        val manga=prefs.getBoolean("mangaMode",true)
        val body=row().apply{
            setPadding(dp(16),dp(10),dp(16),dp(10));minimumHeight=dp(65)
            background=bg(color("#F0E8E1","#3A312B"),20)
            addView(pair("만화 모드","만화의 특별한 디스플레이 방법에 최적화",14),slot(0,weight=1f))
            addView(FrameLayout(a).apply{
                background=bg(if(manga)color("#EED8C5","#514236") else color("#DDD6D0","#45403C"),18)
                addView(View(a).apply{background=bg(if(manga)accent else muted,14)},FrameLayout.LayoutParams(dp(24),dp(24),Gravity.CENTER_VERTICAL or if(manga)Gravity.END else Gravity.START).apply{marginStart=dp(4);marginEnd=dp(4)})
            },slot(52,32,gap=6))
            isSelected=manga
            on{prefs.edit().putBoolean("mangaMode",!manga).apply();route("새로고침")}
        }
        group.addView(body,slot(top=12,gap=12).apply{marginEnd=dp(12);bottomMargin=dp(12)})
        if(manga) {
            divider()
            group.addView(row().apply{
                addView(pic(R.drawable.ref_check,accent),slot(16,16,gap=16))
                val caption=when(code){
                    "ja","zh","ko"->"고정밀 ${source} 인식 활성화됨"
                    "auto"->"여러 문자 자동 인식"
                    else->"${source} 문자 인식"
                }
                addView(txt(caption,13),slot(-2,gap=8))
                on{route("고급 설정")}
            },slot(-1,41))
        }
        parent.addView(row().apply{
            setPadding(dp(16),dp(10),dp(16),dp(10));minimumHeight=dp(67)
            background=bg(card,14)
            addView(pair("플로팅 버튼 스타일","플로팅 버튼 스타일 및 표시 시간 설정"),slot(0,weight=1f))
            addView(pic(R.drawable.ref_arrow,muted),slot(21,21))
            on{route("플로팅 버튼 스타일")}
        },slot(top=20))
        val badge=txt("",11,Color.WHITE).apply{background=bg(Color.rgb(26,141,255),12);gravity=Gravity.CENTER;visibility=View.GONE}
        parent.addView(row().apply{
            listOf("복습 시작","단어장").forEachIndexed { i,name->
                addView(col().apply{
                    gravity=Gravity.CENTER;background=bg(card,12)
                    addView(FrameLayout(a).apply{
                        addView(pic(if(i==0)R.drawable.ref_review else R.drawable.ref_dictionary,if(i==0)0xff1a8dff.toInt() else 0xff9933ff.toInt()),
                            FrameLayout.LayoutParams(dp(32),dp(32),Gravity.CENTER))
                        if(i==0)addView(badge,FrameLayout.LayoutParams(dp(18),dp(18),Gravity.TOP or Gravity.END))
                    },slot(50,40))
                    addView(txt(name,15,ink,true),slot(-2,top=5))
                    on{route(if(i==0)name else "즐겨찾기")}
                },slot(0,86,gap=i*14,weight=1f))
            }
        },slot(top=20))
        val draws=listOf(R.drawable.ref_full,R.drawable.ref_area,R.drawable.nav_screen,R.drawable.ref_swap,R.drawable.nav_photo,R.drawable.nav_text)
        val fills=listOf("#007AFC","#5600DD","#D9A473","#FFBC00","#E92D23","#EC407A")
        for(i in 0..4 step 2)parent.addView(row().apply{
            for(j in i..i+1)addView(col().apply{
                background=bg(card,12);setPadding(dp(16),dp(16),dp(16),dp(16));gravity=Gravity.TOP
                val icon=pic(draws[j],Color.WHITE,10).apply{background=bg(Color.parseColor(fills[j]),12)}
                if(j==0) addView(row().apply{
                    gravity=Gravity.TOP
                    addView(icon,slot(40,40))
                    addView(View(a),slot(0,0,weight=1f))
                    addView(pic(R.drawable.ref_settings,icons,12).apply{
                        contentDescription="전체 번역 설정"
                        on{route(HomeRules.cards[0])}
                    },slot(48,48))
                },slot()) else addView(icon,slot(40,40))
                addView(pair(HomeRules.cards[j],explanations[j],16),slot(top=if(j==0)4 else 12))
                on{when(j){0->route("실행0");1,5->demo(HomeRules.cards[j]);4->route("사진");else->route(HomeRules.cards[j])}}
            },slot(0,-1,gap=(j-i)*14,weight=1f))
        },slot(top=20))
        return badge
    }
    private fun pair(title:String,desc:String,sz:Int=15)=col().apply{
        addView(txt(title,sz,ink,true))
        addView(txt(desc,13,muted).apply{setLineSpacing(dp(2).toFloat(),1f)},slot(top=5))
    }

    fun demo(name:String){
        val index=HomeRules.cards.indexOf(name)
        if(index<0)return
        val dialog=Dialog(a)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val sheet=col().apply{
            gravity=Gravity.CENTER_HORIZONTAL;background=bg(card,26);setPadding(dp(16),dp(18),dp(16),dp(42))
            addView(View(a).apply{background=bg(icons,3)},slot(32,4))
            addView(txt(name,18,ink,true),slot(-2,top=22))
            addView(txt(explanations[index],13,muted).apply{gravity=Gravity.CENTER},slot(top=8))
            val original="Where is the train station?"
            val sample=txt(original,17).apply {
                gravity=Gravity.CENTER;background=bg(inner,16)
                setPadding(dp(12),dp(12),dp(12),dp(12))
                on{ text=if(text.toString()==original)"기차역은 어디에 있습니까?" else original }
            }
            addView(sample,slot(-1,125,26))
            addView(txt(when(index){
                1->"번역할 부분을 손가락으로 드래그하세요."
                5->"인식된 문장을 선택한 후 복사를 누르세요."
                else->"예문을 눌러 원문과 번역을 비교하세요."
            },14,muted),slot(-2,top=14))
            addView(txt("지금 사용하기",17,Color.WHITE,true).apply{
                background=bg(accent,28);gravity=Gravity.CENTER;on{dialog.dismiss();route("실행$index")}
            },slot(-1,54,32))
        }
        dialog.setContentView(ScrollView(a).apply{addView(sheet)})
        dialog.window?.apply{setBackgroundDrawableResource(android.R.color.transparent);setGravity(Gravity.BOTTOM);setLayout(-1,-2)}
        dialog.show()
    }
}
