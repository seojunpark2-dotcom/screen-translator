package com.seojun.screentranslator

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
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
    companion object {
        const val STYLE_MENU = "번역문 표시 스타일"
        val stylePages = StyleScope.values().associateBy {
            if (it == StyleScope.COMMON) it.title else it.title + " 스타일"
        }
    }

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

    private fun toggle(key: String, default: Boolean, title: String, description: String,
                       onChanged: (() -> Unit)? = null): View {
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
            if (onChanged == null) updateSample() else onChanged()
        }
        return line
    }

    private fun slider(key: String, initial: Int, range: IntProgression, unit: String, title: String,
                       description: String, reset: Int = initial): View {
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
        return labels.parent as View
    }

    private fun colorPicker(key: String, default: Int, title: String, explanation: String): View {
        val dot = View(activity).apply { layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)) }
        fun refresh() {
            dot.background = shape(prefs.getInt(key, default), 16).apply { setStroke(dp(1), muted) }
        }
        refresh()
        val line = row(title, explanation, dot).parent as View
        line.isFocusable = true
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
        return line
    }

    private fun preview(scope: StyleScope) {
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
            val style = FullOverlayStyle(activity, scope)
            style.applyTo(paint, fill, shade)
            original.setTextColor(if (previewDark) Color.WHITE else Color.BLACK)
            val padding = style.padding.roundToInt()
            original.setPadding(padding, padding, padding, padding)
            sample.setPadding(padding, padding, padding, padding)
            original.measure(0, 0)
            sample.minimumWidth = original.measuredWidth
            sample.minimumHeight = original.measuredHeight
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

    private fun link(title: String, detail: String, page: String) {
        val arrow = textView("›", 26, accent)
        val item = row(title, detail, arrow).parent as View
        item.isFocusable = true
        item.setOnClickListener { action(page) }
    }

    private fun styleLink(scope: StyleScope) {
        val source = if (prefs.getBoolean(scope.commonKey, true)) "공통 스타일" else "개별 스타일"
        link(STYLE_MENU, "${scope.title}에 ${source}을 사용합니다. 글자와 배경을 조절하세요.", STYLE_MENU)
    }

    private fun styles() {
        preview(StyleScope.COMMON)
        link(StyleScope.COMMON.title, "글자 크기와 색상, 원문 가리기, 배경을 한 번에 설정합니다.", StyleScope.COMMON.title)
        heading("번역 방식별 설정")
        for ((page, scope) in stylePages) {
            if (scope == StyleScope.COMMON) continue
            val shared = prefs.getBoolean(scope.commonKey, true)
            link(scope.title, if (shared) "공통 스타일 사용" else "개별 스타일 사용", page)
        }
    }

    private fun editor(scope: StyleScope) {
        val shared = scope != StyleScope.COMMON && prefs.getBoolean(scope.commonKey, true)
        if (scope != StyleScope.COMMON && !shared) StylePrefs.initialize(prefs, scope)
        preview(scope)
        if (scope != StyleScope.COMMON) {
            toggle(scope.commonKey, true, "공통 스타일 사용",
                "끄면 ${scope.title}의 글자와 배경을 따로 설정할 수 있습니다. 다시 켜도 개별 설정은 남습니다.") {
                action("새로고침")
            }
            if (shared) {
                link("공통 스타일 편집", "공통 스타일을 사용하는 모든 번역에 적용됩니다.", StyleScope.COMMON.title)
                return
            }
        }

        val prefix = scope.prefix
        heading("번역문 표시")
        val cover = toggle(prefix + "Cover", !prefs.getBoolean("fullTransparent", false), "원문 가리기",
            "번역문 뒤에 배경을 깔아 원문을 가립니다. 끄면 배경이 투명해집니다.")
        val white = toggle(prefix + "White", true, "순백색 배경",
            "흰 바탕에 검은 글씨로 표시합니다. 배경색과 불투명도를 바꾸려면 끄세요.")
        toggle(prefix + "Sharp", true, "글자 선명하게",
            "작은 글자도 또렷하게 표시합니다. 배경과 대비가 낮으면 글자색을 보정합니다.")
        val padding = slider(prefix + "Padding", 2, 0..8, " dp", "배경 여백",
            "원문 가장자리가 보이면 여백을 늘리세요.")
        val smart = toggle(prefix + "Smart", true, "스마트 배경",
            "화면에 맞춰 색상을 고릅니다. 직접 색상을 고르려면 끄세요.")
        heading("텍스트")
        val foreground = colorPicker(prefix + "TextColor", Color.WHITE, "텍스트 색상",
            "순백색 배경과 스마트 배경을 끄면 적용됩니다.")
        slider(prefix + "TextSize", 14, 8..36, "", "텍스트 크기", "공간이 좁으면 글자 크기가 자동으로 줄어듭니다.")
        toggle(prefix + "Bold", false, "굵은 텍스트 표시", "번역된 글자를 굵게 표시합니다.")
        heading("배경")
        val background = colorPicker(prefix + "Background", 0xff222222.toInt(), "배경 색상",
            "원문 가리기를 켜고 순백색 배경과 스마트 배경을 끄면 적용됩니다.")
        val opacity = slider(prefix + "Opacity", 100, 0..100, "%", "배경 불투명도",
            "낮출수록 원문이 비쳐 보입니다. 순백색 배경은 항상 불투명합니다.")

        // Disable the sliders themselves as well as the enclosing cards.
        fun enable(view: View, enabled: Boolean) {
            view.isEnabled = enabled
            if (view is android.view.ViewGroup) {
                for (i in 0 until view.childCount) enable(view.getChildAt(i), enabled)
            }
        }
        fun View.available(enabled: Boolean) {
            enable(this, enabled)
            alpha = if (enabled) 1f else 0.5f
        }
        val refreshPreview = updateSample
        updateSample = {
            val pure = cover.isSelected && white.isSelected
            val manual = !pure && !smart.isSelected
            white.available(cover.isSelected)
            padding.available(cover.isSelected)
            smart.available(!pure)
            foreground.available(manual)
            background.available(cover.isSelected && manual)
            opacity.available(cover.isSelected && !pure)
            refreshPreview()
        }
        updateSample()
    }

    private fun fullscreen() {
        toggle("fullContinuous", true, "연속 번역",
            "스크롤하거나 페이지를 넘기면 자동으로 다시 번역합니다. 플로팅 버튼을 누르면 잠시 멈춥니다. 알림에서 ‘종료’를 누르면 화면 공유가 끝납니다.")
        styleLink(StyleScope.SCREEN)
        append(textView("연속 번역 중 순백색 배경을 쓰면 번역문 밖을 밀어 스크롤하세요. 번역문을 누르면 원문이 잠깐 보입니다.", 13, muted))
        heading("한 번만 번역할 때의 조작")
        toggle("fullSwipe", false, "위로 밀어 닫기", "번역 화면을 위로 밀면 결과가 닫힙니다.")
        toggle("fullHideSettings", false, "설정 버튼 숨기기",
            "홈의 ‘전체 번역’ 카드에서 톱니바퀴를 눌러 설정을 열 수 있습니다.")
        toggle("fullHideClose", false, "닫기 버튼 숨기기",
            "닫기 버튼을 숨기면 빈 곳을 눌러 결과를 닫을 수 있습니다.")
        toggle("fullBlankClose", false, "빈 곳을 눌러 닫기", "번역문이 없는 곳을 누르면 결과가 닫힙니다.")
    }

    private fun automaticGlobal() {
        styleLink(StyleScope.SCREEN)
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
        styleLink(StyleScope.AREA)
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
    }

    fun show(page: String, content: LinearLayout) {
        container = content
        updateSample = {}
        when (page) {
            STYLE_MENU -> styles()
            in stylePages -> editor(stylePages.getValue(page))
            "전체 번역" -> fullscreen()
            "자동 글로벌 번역" -> automaticGlobal()
            "자동 지역 번역" -> automaticArea()
            else -> error("Unsupported settings page: $page")
        }
    }
}
