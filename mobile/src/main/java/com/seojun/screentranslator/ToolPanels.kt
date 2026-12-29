package com.seojun.screentranslator

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import kotlin.math.roundToInt

/** Settings opened from the translation tool cards. The host owns the toolbar and back stack. */
internal class ToolPanels(val activity: Activity, val dark: Boolean, val action: (String) -> Unit) {
    private val prefs = activity.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val palette = Dashboard(activity, dark, action)
    private val card = palette.card
    private val ink = palette.ink
    private val muted = if (dark) 0xff9c958f.toInt() else palette.muted
    private val accent = palette.accent
    private var updateSample: () -> Unit = {}
    private lateinit var container: LinearLayout

    private fun dp(value: Int) = (value * activity.resources.displayMetrics.density).roundToInt()
    private fun shape(color: Int, radius: Int = 14) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }
    private fun textView(value: String, size: Int, color: Int = ink, heavy: Boolean = false) = TextView(activity).apply {
        text = value
        textSize = size.toFloat()
        includeFontPadding = false
        setTextColor(color)
        if (heavy) typeface = Typeface.DEFAULT_BOLD
    }

    private fun append(view: View, gap: Int = 10) {
        container.addView(view, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(gap) })
    }

    private fun heading(name: String) {
        append(textView(name, 16).apply { setPadding(0, 0, 0, dp(3)) }, 26)
    }

    private fun row(title: String, description: String, end: View? = null): LinearLayout {
        val line = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = shape(card)
            setPadding(dp(16), dp(13), dp(16), dp(13))
        }
        val labels = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(textView(title, 15, ink, true))
            addView(textView(description, 13, muted), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        line.addView(labels, LinearLayout.LayoutParams(0, -2, 1f).apply {
            if (end != null) marginEnd = dp(14)
        })
        if (end != null) line.addView(end)
        append(line)
        return labels
    }

    private fun toggle(key: String, default: Boolean, title: String, description: String): View {
        val thumb = View(activity)
        val track = FrameLayout(activity).apply {
            layoutParams = LinearLayout.LayoutParams(dp(52), dp(32))
            addView(thumb)
        }
        val line = row(title, description, track).parent as View
        var enabled = prefs.getBoolean(key, default)
        fun render() {
            track.background = if (enabled) shape((accent and 0xffffff) or 0x29000000, 16)
                else shape(if (dark) 0xff333333.toInt() else 0xffeeeeee.toInt(), 16).apply {
                    setStroke(dp(2), if (dark) 0xff666666.toInt() else 0xffaaaaaa.toInt())
                }
            val size = dp(if (enabled) 24 else 16)
            thumb.background = shape(if (enabled) accent else 0xff666666.toInt(), 16)
            thumb.layoutParams = FrameLayout.LayoutParams(size, size, Gravity.CENTER_VERTICAL or
                if (enabled) Gravity.END else Gravity.START).apply {
                if (enabled) marginEnd = dp(4) else marginStart = dp(8)
            }
            line.isSelected = enabled
        }
        render()
        line.isFocusable = true
        line.setAccessibilityDelegate(object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = "android.widget.Switch"
                info.isCheckable = true
                info.isChecked = enabled
            }
        })
        line.setOnClickListener {
            enabled = !enabled
            prefs.edit().putBoolean(key, enabled).apply()
            render()
            updateSample()
        }
        return line
    }

    private fun slider(key: String, initial: Int, range: IntProgression, unit: String, title: String,
                       description: String, reset: Int = initial) {
        val labels = row(title, description)
        val base = textView("기본값: $reset$unit", 13, ink).apply { alpha = 0.85f }
        labels.addView(base, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(9) })
        val controls = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        labels.addView(controls, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(10) })
        val result = textView("", 16).apply { gravity = Gravity.END; minWidth = dp(44) }
        val bar = SeekBar(activity).apply {
            contentDescription = title
            max = (range.last - range.first) / range.step
            progress = (prefs.getInt(key, initial).coerceIn(range.first, range.last) - range.first) / range.step
            progressTintList = android.content.res.ColorStateList.valueOf(accent)
            setPadding(dp(3), 0, dp(3), 0)
            thumb = shape(accent, 2).apply { setSize(dp(4), dp(44)) }
            tickMark = shape(accent, 3).apply { setSize(dp(4), dp(4)) }
            result.text = (range.first + progress * range.step).toString() + unit
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, user: Boolean) {
                    val chosen = range.first + value * range.step
                    result.text = chosen.toString() + unit
                    prefs.edit().putInt(key, chosen).apply()
                    updateSample()
                }
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
            })
        }
        base.setOnClickListener { bar.progress = (reset - range.first) / range.step }
        controls.addView(bar, LinearLayout.LayoutParams(0, -1, 1f))
        controls.addView(result)
    }

    private fun colorPicker(key: String, default: Int, title: String, explanation: String) {
        val dot = View(activity).apply { layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)) }
        fun refresh() {
            dot.background = shape(prefs.getInt(key, default), 16).apply { setStroke(dp(1), muted) }
        }
        refresh()
        val line = row(title, explanation, dot).parent as View
        line.setOnClickListener {
            val palette = linkedMapOf("흰색" to Color.WHITE, "검은색" to Color.BLACK,
                "짙은 회색" to 0xff222222.toInt(), "노란색" to 0xffffe265.toInt(),
                "초록색" to 0xff10b981.toInt(), "하늘색" to 0xff70c7ff.toInt(),
                "주황색" to 0xfffb963e.toInt(), "분홍색" to 0xffff8caa.toInt())
            AlertDialog.Builder(activity).setTitle(title)
                .setSingleChoiceItems(palette.keys.toTypedArray(), palette.values.indexOf(prefs.getInt(key, default))) { d, i ->
                    prefs.edit().putInt(key, palette.values.elementAt(i)).apply()
                    refresh()
                    updateSample()
                    d.dismiss()
                }.setNegativeButton("취소", null).show()
        }
    }

    private fun preview() {
        var previewDark = dark
        val original = textView("Where to?", 15).apply {
            gravity = Gravity.CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val sample = textView("어디로 갈까요?", 14).apply { gravity = Gravity.CENTER }
        val example = FrameLayout(activity).apply {
            addView(original, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            addView(sample, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        }
        val light = textView("☼", 25, accent).apply {
            gravity = Gravity.CENTER
            contentDescription = "미리보기 배경 전환"
        }
        val panel = FrameLayout(activity).apply {
            minimumHeight = dp(85)
            addView(example, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER).apply {
                marginStart = dp(12); marginEnd = dp(68)
            })
            addView(light, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.END or Gravity.BOTTOM).apply {
                marginEnd = dp(12); bottomMargin = dp(5)
            })
        }
        append(panel, 16)
        updateSample = {
            val shade = if (previewDark) 0xff333333.toInt() else 0xffeeeeee.toInt()
            panel.background = shape(shade, 12)
            val fill = Paint()
            val paint = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                density = activity.resources.displayMetrics.density
            }
            FullOverlayStyle(activity).applyTo(paint, fill, false, shade)
            original.setTextColor(if (previewDark) Color.WHITE else Color.BLACK)
            val padding = dp(prefs.getInt("fullPadding", 2).coerceIn(0, 8))
            original.setPadding(padding, padding, padding, padding)
            sample.setPadding(padding, padding, padding, padding)
            original.foreground = ColorDrawable(fill.color)
            sample.setBackgroundColor(fill.color)
            sample.setTextColor(paint.color)
            sample.setTextSize(TypedValue.COMPLEX_UNIT_PX, paint.textSize)
            sample.paint.set(paint)
            sample.requestLayout()
            sample.invalidate()
        }
        updateSample()
        light.setOnClickListener { previewDark = !previewDark; updateSample() }
    }

    private fun typography(area: Boolean) {
        val prefix = if (area) "area" else "full"
        heading("텍스트")
        colorPicker(prefix + "TextColor", if (area) Color.BLACK else Color.WHITE,
            "텍스트 색상", if (area) "디스플레이 텍스트 색상 설정" else "순백색 배경과 스마트 배경을 끄면 적용됩니다.")
        slider(prefix + "TextSize", if (area) 13 else 14, 8..21, "",
            "텍스트 크기", "번역된 텍스트의 디스플레이 크기 설정")
        toggle(prefix + "Bold", false, "굵은 텍스트 표시", "번역된 텍스트를 굵게 표시")
        heading("배경")
        colorPicker(prefix + "Background", if (area) Color.WHITE else 0xff222222.toInt(),
            "배경 색상", if (area) "번역된 텍스트의 배경 색상 설정" else "원문 가리기를 켜고 순백색 배경과 스마트 배경을 끄면 적용됩니다.")
    }

    private fun fullscreen() {
        preview()
        toggle("fullContinuous", true, "연속 번역",
            "스크롤하거나 페이지를 넘기면 자동으로 다시 번역합니다. 플로팅 버튼을 한 번 누르면 일시정지하고, 알림에서 ‘종료’를 누르면 화면 공유가 끝납니다. 끄면 현재 화면만 한 번 번역합니다.")
        heading("번역문 표시")
        val cover = toggle("fullCover", !prefs.getBoolean("fullTransparent", false), "원문 가리기",
            "번역문 뒤에 배경을 깔아 원문을 가립니다. 끄면 배경이 투명해집니다.")
        val white = toggle("fullWhite", true, "순백색 배경",
            "흰 바탕에 검은 글씨로 원문을 가립니다. 연속 번역 중엔 번역문 밖을 밀어 스크롤하고, 번역문을 눌러 원문을 잠깐 보세요. 끄면 자동 또는 직접 고른 색상을 쓰고 어디서나 스크롤할 수 있습니다.")
        val refreshPreview = updateSample
        updateSample = {
            white.isEnabled = cover.isSelected
            white.alpha = if (white.isEnabled) 1f else 0.5f
            refreshPreview()
        }
        updateSample()
        toggle("fullSharp", true, "글자 선명하게",
            "글자와 배경의 대비를 높여 작은 글자도 또렷하게 표시합니다.")
        slider("fullPadding", 2, 0..8, " dp", "배경 여백",
            "원문 가장자리가 보이면 여백을 늘리세요.")
        toggle("fullSmart", true, "스마트 배경",
            "순백색 배경을 끄면 화면에 맞춰 색상을 고릅니다. 색상을 직접 고르려면 이 설정도 끄세요.")
        typography(false)
        heading("한 번만 번역할 때의 조작")
        toggle("fullSwipe", false, "위로 밀어 닫기", "번역 화면을 위로 밀면 결과가 닫힙니다.")
        toggle("fullHideSettings", false, "설정 버튼 숨기기",
            "홈의 ‘전체 번역’ 카드에서 톱니바퀴를 눌러 설정을 열 수 있습니다.")
        toggle("fullHideClose", false, "닫기 버튼 숨기기",
            "닫기 버튼을 숨기면 빈 곳을 눌러 결과를 닫을 수 있습니다.")
        toggle("fullBlankClose", false, "빈 곳을 눌러 닫기", "번역문이 없는 곳을 누르면 결과가 닫힙니다.")
    }

    private fun automaticGlobal() {
        heading("일반")
        slider("globalMinutes", 30, 15..120 step 5, "분", "자동 중지 지속 시간",
            "자동 글로벌 번역이 자동으로 중지되기 전까지의 실행 시간을 설정하세요. 이는 배터리 절약과 의도치 않은 사용을 방지하는 데 도움이 됩니다.", 30)
        slider("globalOpacity", 100, 10..100 step 5, "%", "번역 창 불투명도",
            "번역 창의 투명도 수준을 설정하여 가독성과 배경 가시성을 조율하세요.")
        heading("컨트롤")
        row("투명성 문제 수정", "Android에서 화면 터치가 차단되지 않도록 번역 창의 최대 불투명도를 자동으로 조정합니다.")
        toggle("globalFlash", true, "가장자리 플래시 표시", "자동 번역이 콘텐츠 변경을 감지하면 부드러운 가장자리 플래시를 표시합니다.")
        slider("globalFlashStrength", 45, 5..100 step 5, "%", "가장자리 플래시 강도", "가장자리 플래시의 강도와 두께를 함께 조정합니다.")
    }

    private fun automaticArea() {
        heading("일반")
        toggle("areaHideRect", false, "선택 사각형 숨기기", "화면에 점선 상자가 더 이상 표시되지 않습니다.")
        val labels = row("자동 번역 텍스트 숨김 시간", "번역 텍스트는 텍스트에 변경이 없으면 설정한 시간 후 자동으로 숨겨집니다")
        fun label(seconds: Int) = if (seconds == 0) "숨기지 않음" else seconds.toString() + "초"
        val value = textView(label(prefs.getInt("areaHideSeconds", 5)), 13)
        labels.addView(value, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        (labels.parent as View).setOnClickListener {
            val options = listOf(0, 3, 5, 10, 15, 30, 60)
            AlertDialog.Builder(activity).setTitle("자동 번역 텍스트 숨김 시간")
                .setSingleChoiceItems(options.map(::label).toTypedArray(), options.indexOf(prefs.getInt("areaHideSeconds", 5))) { d, index ->
                    prefs.edit().putInt("areaHideSeconds", options[index]).apply()
                    value.text = label(options[index])
                    d.dismiss()
                }.setNegativeButton("취소", null).show()
        }
        slider("areaMinutes", 30, 15..120 step 5, "분", "자동 중지 지속 시간",
            "자동 지역 번역이 자동 중지되기 전에 실행되는 시간을 설정하십시오. 이는 배터리 절약 및 의도치 않은 사용을 방지하는 데 도움이 됩니다.")
        heading("자막 기록")
        toggle("areaHistory", true, "자막 기록 저장", "번역 기록이 켜져 있으면 인식한 원문과 번역문을 저장합니다.")
        typography(true)
    }

    fun show(page: String, content: LinearLayout) {
        container = content
        updateSample = {}
        when (page) {
            "전체 번역" -> fullscreen()
            "자동 글로벌 번역" -> automaticGlobal()
            "자동 지역 번역" -> automaticArea()
            else -> error("Unsupported settings page: $page")
        }
    }
}
