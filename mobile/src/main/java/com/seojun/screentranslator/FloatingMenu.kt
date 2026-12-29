package com.seojun.screentranslator

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.roundToInt

/** The host owns the window and dispatches the same action IDs as the bubble shortcuts. */
internal class FloatingMenu(context: Context, val onAction: (Int) -> Unit) : FrameLayout(context) {
    private data class Item(val id: Int, val label: String, val fill: String, val icon: Int = 0)

    private val primary = listOf(
        Item(0, "전체 번역", "#007AFC", R.drawable.ref_full),
        Item(1, "영역 번역", "#5C6BC0", R.drawable.ref_area),
        Item(10, "사진 번역", "#E52D28"),
        Item(5, "텍스트 복사", "#EC407A"),
        Item(11, "화면에\n질문하기", "#FF5722", R.drawable.ref_ai),
        Item(12, "AI 어시스턴트", "#F57F17", R.drawable.ref_ai),
        Item(3, "자동 글로벌\n번역", "#D9A473"),
        Item(13, "자동 지역\n번역", "#9C27B0")
    )
    private val secondary = listOf(
        Item(4, "결과 닫기", "#546E7A", R.drawable.ref_check),
        Item(6, "채팅 번역", "#007AFC", R.drawable.nav_chat),
        Item(7, if (context.getSharedPreferences("settings", 0).getBoolean("wordPoint", false))
            "문장 모드" else "단어 모드", "#9933FF", R.drawable.ref_dictionary),
        Item(8, "앱 열기", "#008866", R.drawable.ref_home),
        Item(15, "종료", "#E52D28")
    )

    private fun dp(n: Int) = (n * resources.displayMetrics.density).roundToInt()
    private fun background(hex: String, radius: Int) = GradientDrawable().apply {
        setColor(Color.parseColor(hex))
        cornerRadius = dp(radius).toFloat()
    }
    private val panel = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(6), dp(20), dp(6), dp(20))
        background = background("#2F2F2F", 30)
        elevation = dp(5).toFloat()
    }
    private val scroll = ScrollView(context).apply {
        isVerticalScrollBarEnabled = false
        clipToPadding = false
        setPadding(dp(5), dp(5), dp(5), dp(5))
        addView(panel, FrameLayout.LayoutParams(-1, -2))
    }
    private val side = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val grid = MenuIcon(context, -2)
    private val gear = ImageView(context)

    init {
        isFocusable = true
        setOnClickListener { onAction(-1) }
        addView(scroll, LayoutParams(dp(150), -2, Gravity.TOP or Gravity.END).apply {
            marginEnd = dp(7)
            bottomMargin = dp(6)
        })
        grid.apply {
            contentDescription = "번역 작업, 길게 누르면 추가 작업과 종료"
            isFocusable = true
            setOnClickListener { showItems(primary) }
            setOnLongClickListener { showItems(secondary); true }
        }
        side.addView(grid, dp(36), dp(52))
        side.addView(gear.apply {
            contentDescription = "빠른 설정"
            setImageResource(R.drawable.ref_settings)
            setColorFilter(Color.WHITE)
            setPadding(dp(8), dp(16), dp(8), dp(16))
            isFocusable = true
            setOnClickListener { showQuick() }
        }, LinearLayout.LayoutParams(dp(36), dp(52)).apply { topMargin = dp(10) })
        addView(side, LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { marginEnd = dp(164) })
        showItems(primary)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = MeasureSpec.getSize(heightMeasureSpec)
        val top = (h * 0.4f - dp(164)).roundToInt().coerceAtLeast(dp(8))
        (scroll.layoutParams as LayoutParams).topMargin = top - dp(5)
        (side.layoutParams as LayoutParams).topMargin = top + dp(30)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun selectPane(quick: Boolean) {
        grid.isSelected = !quick
        gear.isSelected = quick
        for (button in listOf(grid, gear)) {
            button.background = background(if (button.isSelected) "#BC916A" else "#444444", 18)
        }
        panel.removeAllViews()
        scroll.scrollTo(0, 0)
    }

    private fun showQuick() {
        selectPane(true)
        val prefs = context.getSharedPreferences("settings", 0)
        fun slot(height: Int, margin: Int, gap: Int) = LinearLayout.LayoutParams(-1, dp(height)).apply {
            marginStart = dp(margin)
            marginEnd = dp(margin)
            topMargin = dp(gap)
        }
        val shortcuts = LinearLayout(context)
        shortcuts.addView(ImageView(context).apply {
            contentDescription = "설정"
            setImageResource(R.drawable.ref_home)
            setColorFilter(Color.WHITE)
            background = background("#444444", 12)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            isFocusable = true
            setOnClickListener { onAction(14) }
        }, dp(42), dp(42))
        shortcuts.addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
        shortcuts.addView(MenuIcon(context, 16).apply {
            contentDescription = "반대쪽으로 이동"
            background = background("#444444", 12)
            isFocusable = true
            setOnClickListener { onAction(16) }
        }, dp(42), dp(42))
        panel.addView(shortcuts, slot(42, 11, 0))
        panel.addView(View(context).apply { setBackgroundColor(0xff444444.toInt()) }, slot(1, 11, 16))

        val selected = HomeRules.mode(prefs.getInt("displayMode", 0), prefs.getBoolean("wordPoint", false))
        val icons = listOf(R.drawable.ref_layers, 0, R.drawable.nav_word)
        listOf("간단", "일반", "단어").forEachIndexed { index, label ->
            val mode = LinearLayout(context).apply {
                gravity = Gravity.CENTER
                contentDescription = label
                isSelected = selected == index
                isFocusable = true
                background = background(if (isSelected) "#D9A473" else "#444444", 20)
                setOnClickListener {
                    prefs.edit().putInt("displayMode", index).putBoolean("wordPoint", index == 2).apply()
                    onAction(17)
                }
            }
            mode.addView(MenuIcon(context, if (index == 1) -3 else -4).apply {
                if (icons[index] != 0) setImageResource(icons[index])
                setColorFilter(Color.WHITE)
            }, dp(18), dp(18))
            mode.addView(TextView(context).apply {
                text = label
                textSize = 13f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(Color.WHITE)
                setPadding(dp(8), 0, 0, 0)
            })
            panel.addView(mode, slot(40, 6, 16))
        }
        val languages = LinearLayout(context).apply {
            gravity = Gravity.CENTER
            background = background("#2F2F2F", 20).apply { setStroke(dp(1), 0xff444444.toInt()) }
        }
        fun languageButton(action: Int, code: String, label: String) {
            languages.addView(TextView(context).apply {
                text = if (code == "auto") "자동" else code.uppercase()
                textSize = 13f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                contentDescription = "$label $text"
                isFocusable = true
                setOnClickListener { onAction(action) }
            }, LinearLayout.LayoutParams(0, -1, 1f))
        }
        languageButton(18, prefs.getString("source", "auto") ?: "auto", "원문 언어")
        languages.addView(TextView(context).apply {
            text = "→"
            textSize = 17f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        })
        languageButton(19, prefs.getString("target", "ko") ?: "ko", "번역 언어")
        panel.addView(languages, slot(38, 6, 16))
    }

    private fun showItems(items: List<Item>) {
        selectPane(false)
        for ((index, pair) in items.chunked(2).withIndex()) {
            val row = LinearLayout(context)
            for (item in pair) {
                val tile = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    contentDescription = item.label.replace('\n', ' ')
                    isFocusable = true
                    setOnClickListener { onAction(item.id) }
                    val symbol = MenuIcon(context, item.id).apply {
                        background = background(item.fill, 12)
                        if (item.icon != 0) setImageResource(item.icon)
                        val pad = dp(when (item.id) { 11 -> 14; 12 -> 12; else -> 9 })
                        setPadding(pad, pad, pad, pad)
                        setColorFilter(if (item.id == 12) Color.parseColor(item.fill) else Color.WHITE)
                    }
                    addView(symbol, dp(42), dp(42))
                    addView(TextView(context).apply {
                        text = item.label
                        textSize = 10.5f
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        setTextColor(Color.WHITE)
                        includeFontPadding = false
                        gravity = Gravity.CENTER
                        minimumHeight = dp(if (item.label.contains('\n')) 28 else 14)
                    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(7) })
                }
                row.addView(tile, LinearLayout.LayoutParams(0, -2, 1f))
            }
            panel.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                if (index > 0) topMargin = dp(16)
            })
        }
    }

    /** Small single-colour controls drawn in a 42 × 42 icon coordinate space. */
    private class MenuIcon(context: Context, private val idCode: Int) : View(context) {
        private var glyph: android.graphics.drawable.Drawable? = null
        fun setImageResource(id:Int) { glyph = context.getDrawable(id)?.mutate() }
        fun setColorFilter(tint:Int) { glyph?.setTint(tint) }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; strokeWidth = 2f }
        override fun onDraw(canvas: Canvas) {
            canvas.save()
            val scale = minOf(width, height) / 42f
            canvas.translate(width / 2f, height / 2f)
            canvas.scale(scale, scale)
            paint.style = Paint.Style.FILL
            when (idCode) {
                -3 -> {
                    canvas.drawRoundRect(-17f, 2f, 17f, 17f, 3f, 3f, paint)
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = 4f
                    canvas.drawRoundRect(-17f, -17f, 17f, -4f, 3f, 3f, paint)
                    paint.strokeWidth = 2f
                }
                -2 -> {
                    paint.style = Paint.Style.STROKE
                    repeat(4) {
                        canvas.drawRoundRect(2f, 2f, 7.5f, 7.5f, 1.5f, 1.5f, paint)
                        canvas.rotate(90f)
                    }
                }
                10 -> {
                    canvas.drawRoundRect(-10.5f, -7f, 10.5f, 8f, 2f, 2f, paint)
                    canvas.drawRoundRect(-5f, -10f, 5f, -5f, 2f, 2f, paint)
                    paint.color = 0xffe52d28.toInt()
                    paint.style = Paint.Style.STROKE
                    canvas.drawCircle(0f, 0f, 4.5f, paint)
                    paint.color = Color.WHITE
                }
                5 -> {
                    canvas.drawRoundRect(-9f, -8f, 9f, -4f, 1f, 1f, paint)
                    for (y in -2..6 step 4) canvas.drawRect(-9f, y.toFloat(), 9f, y + 2f, paint)
                }
                11 -> repeat(4) {
                    canvas.drawRoundRect(5f, 9f, 10f, 11f, 1f, 1f, paint)
                    canvas.drawRoundRect(9f, 5f, 11f, 11f, 1f, 1f, paint)
                    canvas.rotate(90f)
                }
                12 -> canvas.drawRoundRect(-11f, -11f, 11f, 11f, 4f, 4f, paint)
                3, 13 -> {
                    paint.style = Paint.Style.STROKE
                    for (n in 0..5) canvas.drawArc(-10f, -10f, 10f, 10f, n * 60f + 6f, 48f, false, paint)
                    paint.style = Paint.Style.FILL
                    if (idCode == 3) {
                        for (y in -4..4 step 4) canvas.drawRect(-5f, y.toFloat(), 5f, y + 2f, paint)
                    } else {
                        canvas.rotate(45f)
                        canvas.drawRect(-4f, -4f, 4f, 4f, paint)
                    }
                }
                15 -> canvas.drawRoundRect(-7f, -7f, 7f, 7f, 1f, 1f, paint)
                16 -> repeat(4) {
                    canvas.drawLine(0f, -4f, 0f, -11f, paint)
                    canvas.drawLine(-3f, -8f, 0f, -11f, paint)
                    canvas.drawLine(3f, -8f, 0f, -11f, paint)
                    canvas.rotate(90f)
                }
            }
            canvas.restore()
            glyph?.let {
                val size = minOf(width-paddingLeft-paddingRight,height-paddingTop-paddingBottom).coerceAtLeast(1)
                val x = (width-size+paddingLeft-paddingRight)/2
                val y = (height-size+paddingTop-paddingBottom)/2
                it.setBounds(x, y, x+size, y+size)
                it.draw(canvas)
            }
        }
    }
}
