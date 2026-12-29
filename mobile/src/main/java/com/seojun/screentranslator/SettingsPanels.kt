package com.seojun.screentranslator

import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.provider.Settings
import android.text.InputFilter
import android.view.Gravity
import android.view.View
import android.widget.*
import android.widget.LinearLayout.LayoutParams as Params
import org.json.JSONObject

internal class SettingsPanels(
    private val activity: Activity, private val dark: Boolean, private val action: (String) -> Unit
) {
    private val prefs = activity.getSharedPreferences("settings", 0)
    private val paper = color(0x28231F, 0xFCFAF6)
    private val ink = color(0xEAE1DB, 0x2D2723)
    private val muted = color(0xABA19A, 0x6A6059)
    private val accent = color(0xD9A473, 0xA66D38)
    private fun color(night: Int, day: Int) = (if (dark) night else day) or Color.BLACK
    private fun dp(n: Int) = (n * activity.resources.displayMetrics.density + .5f).toInt()
    private lateinit var body: LinearLayout

    fun show(page: String, content: LinearLayout) {
        body = content
        when (page) {
            "설정" -> settings()
            "플로팅 버튼 스타일" -> floatingStyle()
            "간단한 모드 스타일" -> simpleStyle()
            "AI 번역 설정" -> aiSettings()
            "이름 및 용어" -> glossary()
        }
    }

    private fun shape(fill: Int = paper, radius: Int = 14) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
    }

    private fun textLabel(value: String, size: Int = 14, tint: Int = ink, medium: Boolean = false) =
        TextView(activity).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(tint)
            if (medium) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            includeFontPadding = false
        }

    private fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

    private fun LinearLayout.add(child: View, top: Int = 0, bottom: Int = 0) {
        addView(child, Params(-1, -2).apply { topMargin = dp(top); bottomMargin = dp(bottom) })
    }

    private fun section(title: String) = body.add(textLabel(title, 15, medium = true), 22, 13)

    private fun card(
        title: String, summary: String = "", value: String = "", trailing: View? = null,
        onClick: (() -> Unit)? = null
    ): LinearLayout {
        val card = column().apply {
            background = shape()
            setPadding(dp(16), dp(12), dp(16), dp(12))
            minimumHeight = dp(52)
            gravity = Gravity.CENTER_VERTICAL
        }
        val row = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        val labels = column()
        labels.add(textLabel(title, 14, medium = true))
        if (summary.isNotEmpty()) labels.add(textLabel(summary, 13, muted), 6)
        if (value.isNotEmpty()) labels.add(textLabel(value, 13), 6)
        row.addView(labels, Params(0,-2,1f))
        if (trailing != null) {
            row.addView(trailing, Params(-2,-2).apply { marginStart = dp(10) })
        } else if (onClick != null && value.isEmpty()) {
            row.addView(ImageView(activity).apply {
                setImageResource(R.drawable.ref_arrow)
                setColorFilter(muted)
            }, Params(dp(22),dp(22)))
        }
        card.add(row)
        if (onClick != null) {
            card.setOnClickListener { onClick() }
            card.isFocusable = true
        }
        body.add(card, bottom = 10)
        return card
    }

    private fun link(title: String, summary: String = "", destination: String = title) =
        card(title, summary) { action(destination) }

    private fun toggle(
        key: String, title: String, summary: String, initial: Boolean = false,
        changed: ((Boolean) -> Unit)? = null
    ) {
        val toggle = Switch(activity).apply {
            contentDescription = title
            isChecked = prefs.getBoolean(key, initial)
            switchMinWidth = dp(52)
            showText = false
            trackDrawable = shape(ink,16).apply { setSize(dp(52),dp(32)) }
            thumbDrawable = InsetDrawable(shape(ink,12).apply { setSize(dp(24),dp(24)) },dp(4))
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            trackTintList = ColorStateList(states, intArrayOf(color(0x514236,0xEED8C5), color(0x383838,0xDCDCDC)))
            thumbTintList = ColorStateList(states, intArrayOf(accent, color(0x898989,0x6A6059)))
            setOnCheckedChangeListener { _, enabled ->
                prefs.edit().putBoolean(key, enabled).apply()
                changed?.invoke(enabled)
            }
        }
        card(title, summary, trailing = toggle) { toggle.toggle() }
    }

    private fun choice(key: String, title: String, summary: String, choices: List<String>, initial: Int = 0) {
        val index = prefs.getInt(key, initial).coerceIn(choices.indices)
        val holder = card(title, summary, choices[index])
        holder.isFocusable = true
        holder.setOnClickListener {
            AlertDialog.Builder(activity).setTitle(title)
                .setSingleChoiceItems(choices.toTypedArray(), prefs.getInt(key, initial).coerceIn(choices.indices)) { dialog, i ->
                    prefs.edit().putInt(key, i).apply()
                    dialog.dismiss()
                    val labels = (holder.getChildAt(0) as LinearLayout).getChildAt(0) as LinearLayout
                    (labels.getChildAt(labels.childCount - 1) as TextView).text = choices[i]
                }.show()
        }
    }

    private fun slider(
        key: String, title: String, summary: String, initial: Int, range: IntProgression,
        fmt: (Int) -> String = { it.toString() }, changed: ((Int) -> Unit)? = null
    ) {
        val holder = card(title, summary, "기본값: " + fmt(initial))
        val controls = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        val value = prefs.getInt(key, initial).coerceIn(range.first, range.last)
        val label = textLabel(fmt(value), 15).apply { gravity = Gravity.END }
        val bar = SeekBar(activity).apply {
            contentDescription = title
            max = (range.last - range.first) / range.step
            progress = (value - range.first) / range.step
            progressTintList = ColorStateList.valueOf(accent)
            thumbTintList = ColorStateList.valueOf(accent)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val n = range.first + progress * range.step
                    prefs.edit().putInt(key, n).apply()
                    label.text = fmt(n)
                    changed?.invoke(n)
                }
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
            })
        }
        controls.addView(bar, Params(0,dp(48),1f))
        controls.addView(label, Params(dp(40),-2))
        holder.add(controls, 8)
    }

    private fun settings() {
        val title = column().apply {
            setPadding(dp(17),dp(14),dp(17),dp(14))
            background = shape(color(0x302821,0xF0E8E1))
            add(textLabel("스크린번역2",18,medium = true))
            add(textLabel("기기에서 번역하고 단어와 기록을 이 기기에 저장합니다",13,muted), 9)
        }
        body.add(title,bottom = 20)
        link("번역 기록", "이 기기에 저장한 번역")
        section("일반")
        link("AI 번역 설정", "문체, 호칭 및 텍스트 수정")
        link("이름 및 용어", "이름과 용어의 번역을 고정하여 모든 번역에 적용")
        link("간단한 모드 스타일", "인식 결과의 배경색과 텍스트색상 설정")
        link("입력창 번역", "텍스트를 선택한 뒤 번역 메뉴를 눌러 번역하고 편집 가능한 입력창에 적용합니다.")
        toggle("autoTts", "자동 텍스트 음성 변환", "활성화된 경우, 앱은 자동으로 시스템의 TTS 엔진을 사용하여 번역된 텍스트를 말합니다")
        toggle("singleApp", "단일 앱 화면 캡처 활성화", "모든 앱에서 사용의 편의를 위해 기본적으로 전체 화면 캡처만 활성화되어 있습니다. 여기서 단일 앱 화면 캡처를 활성화할 수 있습니다.")
        section("단어 학습")
        slider("dailyLimit", "하루 최대 새 단어 수", "매일 새로 학습을 시작할 저장 단어 수예요. 이전 단어 복습은 제한되지 않아요.", 10, 1..100)
        toggle(ReviewReminder.KEY, "매일 복습 알림", "복습할 단어가 있는 날에만 보내요.") { enabled ->
            val permitted = activity.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
            if (enabled && !permitted) {
                prefs.edit().putBoolean(ReviewReminder.KEY, false).apply()
                activity.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName))
                action("새로고침")
            } else if (!ReviewReminder.restore(activity)) {
                prefs.edit().putBoolean(ReviewReminder.KEY, false).apply()
                Toast.makeText(activity, "알림을 예약하지 못했습니다.", Toast.LENGTH_SHORT).show()
                action("새로고침")
            }
        }
        link("백업 및 복원", "단어장에서 저장한 단어를 내보내거나 가져오기", "즐겨찾기")
        section("인식")
        link("오프라인 언어팩", "기기에 번역 모델을 내려받고 관리합니다.")
        toggle("smartLanguage", "스마트 언어 추측", "인식 결과가 선택한 언어와 다를 때, 올바른 언어를 추측합니다.")
        section("빠른 작업")
        val actions = listOf("전체 번역","영역 선택","메뉴 목록 열기","자동 번역","결과 닫기","화면 복사","채팅 번역","단어 모드 전환","앱 열기","없음 (비활성화)")
        choice("long", "플로팅 버튼을 길게 누르세요", "플로팅 버튼을 길게 누를 때 트리거할 동작 설정", actions, 8)
        choice("double", "플로팅 버튼을 더블 탭하세요", "플로팅 버튼을 더블 탭할 때 트리거할 동작 설정", actions, 9)
        link("제스처 컨트롤", "흔들기, 전화 뒤집기 또는 손 흔들기로 빠른 작업 수행", "고급 설정")
        section("디스플레이")
        link("플로팅 버튼 스타일", "플로팅 버튼 스타일 및 표시 시간 설정")
        toggle("dark", "다크 모드", "어두운 배경과 밝은 글자 사용", dark) { action("테마 변경") }
        link("고급 설정", "인식, 제스처, 빠른 작업 및 데이터 관리")
        link("화면 번역 종료")
    }

    private val styles = listOf("채팅", "일상", "비즈니스", "만화", "문학", "학술")
    private val voices = listOf("대화체로", "격식 있게", "친근하게", "간결하게", "원문에 충실하게")

    fun aiInstructions(): String = buildString {
        if (prefs.getBoolean("aiSpelling", true)) append(" Correct OCR and spelling errors.")
        if (prefs.getBoolean("aiGrammar", true)) append(" Correct grammatical errors and word order.")
        if (prefs.getBoolean("aiNatural", true)) append(" Use natural fluent phrasing.")
        if (prefs.getBoolean("aiHonorifics", false)) append(" Preserve honorifics and forms of address.")
        append(" 번역 스타일은 ").append(styles[prefs.getInt("aiStyle", 0).coerceIn(styles.indices)])
        append(", 표현은 ").append(voices[prefs.getInt("aiVoice", 0).coerceIn(voices.indices)]).append(". ")
        append(prefs.getString("aiCustom", "").orEmpty())
    }

    private fun aiSettings() {
        body.add(Space(activity), 16)
        toggle("aiSpelling", "오타 자동 수정", "인식된 텍스트에 오타가 발견되면, 번역은 이를 수정하려고 시도합니다.", true)
        toggle("aiGrammar", "문법 및 문장 순서 자동 수정", "인식된 텍스트에 문법 오류나 문장 순서 문제가 발견되면, 번역은 이를 수정하려고 시도합니다.", true)
        toggle("aiNatural", "번역을 유창하게 만들기", "더 나은 가독성을 위해 번역을 더 유창하고 자연스럽게 최적화합니다.", true)
        choice("aiStyle", "번역 스타일", "더 자연스럽고 맥락에 맞는 번역을 위해 AI의 표현과 어조를 조정합니다.", styles)
        choice("aiVoice", "번역 표현", "Choose how the translation is worded", voices)
        toggle("aiHonorifics", "원문 방식 유지", "Keep forms of address and honorifics from the original text")
        card("맞춤 요청", "Add instructions shared by all translations") {
            val input = field("번역할 때 반영할 지시 사항", prefs.getString("aiCustom", "").orEmpty(), 500)
            AlertDialog.Builder(activity).setTitle("맞춤 요청").setView(input)
                .setPositiveButton("저장") { _, _ -> prefs.edit().putString("aiCustom",input.text.toString().trim()).apply() }
                .setNegativeButton("취소",null).show()
        }
        body.add(textLabel("로컬 AI 번역을 요청할 때 이 설정과 맞춤 요청을 함께 보냅니다.",13,muted))
    }

    private fun field(label: String, content: String, limit: Int) = EditText(activity).apply {
        hint = label
        setText(content)
        maxLines = 5
        filters = arrayOf(InputFilter.LengthFilter(limit))
    }

    private fun glossary() {
        val entries = readTerms(prefs).toMutableMap()
        fun save() {
            prefs.edit().putString("glossary",JSONObject(entries).toString()).apply()
            action("새로고침")
        }
        fun edit(key: String) {
            val fields = column().apply { setPadding(dp(20),0,dp(20),0) }
            val term = field("원문", key, 80)
            val replacement = field("번역", entries[key].orEmpty(), 120)
            fields.add(term)
            fields.add(replacement)
            val builder = AlertDialog.Builder(activity).setTitle(if(key.isEmpty()) "이름 및 용어 추가" else "용어 수정")
                .setView(fields).setNegativeButton("취소",null).setPositiveButton("저장",null)
            if (key.isNotEmpty()) builder.setNeutralButton("삭제") { _, _ ->
                AlertDialog.Builder(activity).setMessage("이 용어를 삭제할까요?")
                    .setPositiveButton("삭제") { _, _ -> entries.remove(key); save() }
                    .setNegativeButton("취소", null).show()
            }
            val dialog = builder.show()
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = term.text.toString().trim()
                val meaning = replacement.text.toString().trim()
                when {
                    name.isEmpty() -> term.error = "원문을 입력하세요."
                    name != key && name in entries -> term.error = "이미 등록한 용어입니다."
                    meaning.isEmpty() -> replacement.error = "번역을 입력하세요."
                    else -> {
                        entries.remove(key)
                        entries[name] = meaning
                        dialog.dismiss()
                        save()
                    }
                }
            }
        }
        card("이름 및 용어 추가", "기기 내 번역에 적용합니다. 대소문자를 구분하며 문장 안의 긴 표현을 우선합니다.") { edit("") }
        entries.toSortedMap().forEach { (key,value) -> card(key,value) { edit(key) } }
    }

    private fun preview(content: View) {
        body.clipToPadding = false
        val backdrop = FrameLayout(activity)
        var light = !dark
        fun update() = backdrop.setBackgroundColor(if(light) 0xffe4e4e4.toInt() else 0xff333333.toInt())
        update()
        backdrop.addView(content, FrameLayout.LayoutParams(-2,-2,Gravity.CENTER).apply { topMargin = dp(14) })
        fun control(symbol: String, name: String, gravity: Int, click: () -> Unit) {
            val button = textLabel(symbol,24,if(name == "뒤로") ink else accent)
            button.gravity = Gravity.CENTER
            button.contentDescription = name
            button.setOnClickListener { click() }
            button.isFocusable = true
            backdrop.addView(button, FrameLayout.LayoutParams(dp(48),dp(48),gravity))
        }
        control("×","뒤로",Gravity.TOP or Gravity.START) { action("뒤로") }
        control("☼","Change Theme",Gravity.BOTTOM or Gravity.END) { light = !light; update() }
        body.addView(backdrop,Params(-1,dp(146)).apply {
            marginStart = -dp(16)
            marginEnd = -dp(16)
            topMargin = -dp(4)
            bottomMargin = dp(6)
        })
    }

    private fun floatingStyle() {
        val icon = ImageView(activity).apply {
            setImageDrawable(bubbleArt(activity))
            adjustViewBounds = true
            maxHeight = dp(52)
            maxWidth = dp(52)
            alpha = prefs.getInt("bubbleAlpha",90) / 100f
            contentDescription = "버블 디자인"
            setOnClickListener { action("버블 디자인") }
        }
        preview(icon)
        section("플로팅 버튼")
        slider("bubbleAlpha","투명도","플로팅 버튼이 표시될 때의 투명도",90,25..100 step 5,
            { (it / 100f).toString() }) { icon.alpha = it / 100f }
        choice("dockDelay","자동 축소 시간","이 시간이 지나면 플로팅 버튼이 자동으로 사이드로 축소됩니다",listOf("사용 안 함","3초","5초","10초","20초"))
        choice("edge","플로팅 버튼 고정 위치","드래그 후 플로팅 버튼이 고정될 모서리 선택",listOf("자동","왼쪽","오른쪽"))
        toggle("fixedPoint","고정된 플로팅 볼","드래그 앤 드롭 이후 번역을 릴리즈하면 플로팅 볼이 고정 위치로 돌아갑니다. 위치를 변경하려면 고정을 해제하고 가장자리로 이동하세요.")
        toggle("hideBubble","플로팅 버튼 숨기기","알림에서 다시 표시할 수 있습니다. 알림 권한이 없으면 플로팅 버튼은 계속 표시됩니다.")
        slider("bubbleSize","플로팅 버튼 크기","플로팅 버튼의 표시 크기",56,40..88)
        link("버블 디자인","플로팅 버튼의 모양을 선택합니다.")
    }

    private fun simpleStyle() {
        val defaultText = 0xffeae1db.toInt()
        val defaultBg = 0xff28231f.toInt()
        val fg = prefs.getInt("simpleForeground",defaultText)
        val bg = prefs.getInt("simpleBackground",defaultBg)
        val previewText = textLabel("어디서든지 텍스트를 번역하세요.", prefs.getInt("simpleSize",16), fg).apply {
            setPadding(dp(15),dp(10),dp(15),dp(10))
            background = shape(bg,10)
        }
        preview(previewText)
        fun swatch(key: String, title: String, summary: String, current: Int) {
            val chip = TextView(activity).apply {
                background = shape(current,16).apply { setStroke(dp(1),muted) }
                width = dp(32)
                height = dp(32)
            }
            card(title,summary,trailing = chip) {
                val colors = intArrayOf(defaultText,defaultBg,Color.BLACK,Color.WHITE,accent,
                    0xffffbe32.toInt(),0xff7db9ff.toInt(),0xff479674.toInt(),0xffeb6772.toInt())
                val grid = GridLayout(activity).apply {
                    columnCount = 3
                    setPadding(dp(20),dp(16),dp(20),dp(16))
                }
                val dialog = AlertDialog.Builder(activity).setTitle(title).setView(grid)
                    .setNegativeButton("취소",null).create()
                for (color in colors) {
                    val tile = View(activity).apply {
                        background = shape(color,28).apply { setStroke(dp(1),muted) }
                        contentDescription = "#%06X".format(color and 0xffffff)
                        setOnClickListener {
                            val result = if(key == "simpleBackground")
                                (color and 0xffffff) or (prefs.getInt(key,current) and 0xff000000.toInt()) else color
                            prefs.edit().putInt(key,result).apply()
                            dialog.dismiss()
                            action("새로고침")
                        }
                    }
                    grid.addView(tile,GridLayout.LayoutParams().apply {
                        height = dp(48)
                        width = dp(48)
                        setMargins(dp(6),dp(6),dp(6),dp(6))
                    })
                }
                dialog.show()
            }
        }
        section("텍스트")
        swatch("simpleForeground","텍스트 색상","번역 표시줄의 텍스트 색상을 설정하세요.",fg)
        slider("simpleSize","텍스트 크기","표시 중에 텍스트 크기는 화면 크기에 따라 자동으로 조정됩니다.",16,10..36) {
            previewText.textSize = it.toFloat()
        }
        section("배경")
        swatch("simpleBackground","배경 색상","번역 표시줄의 배경 색상을 설정하세요.",bg)
        slider("simpleOpacity","배경 투명도","번역 표시줄의 배경 투명도를 설정하세요.",100,0..100 step 10,
            { (it/100f).toString() }) { opacity ->
            val fill = (bg and 0xffffff) or ((opacity * 255 / 100) shl 24)
            prefs.edit().putInt("simpleBackground",fill).apply()
            previewText.background = shape(fill,10)
        }
        card("초기화","위의 설정을 지우고 기본 스타일로 복원합니다.") {
            prefs.edit().remove("simpleBackground").remove("simpleForeground")
                .remove("simpleSize").remove("simpleOpacity").apply()
            action("새로고침")
        }
    }
}
