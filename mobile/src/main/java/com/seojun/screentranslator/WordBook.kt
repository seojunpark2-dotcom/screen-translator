package com.seojun.screentranslator

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.*
import java.util.concurrent.Executors

internal class WordBook(val activity: Activity, val dark: Boolean, val action: (String) -> Unit) {
    private val palette = Dashboard(activity, dark, action)
    private val schedule = activity.getSharedPreferences("review", Activity.MODE_PRIVATE)
    private val labels = listOf("새 단어", "학습 중", "기억함")
    private val colors = listOf(0xff198dff.toInt(), 0xffed3373.toInt(), palette.accent)
    private var filter = -1
    private var query = ""
    private var pageSize = 40
    private var request = 0
    private var statsText: String? = null
    private var refresh: (() -> Unit)? = null

    private fun dp(value: Int) = (value * activity.resources.displayMetrics.density + .5f).toInt()
    private fun box(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }
    private fun label(value: String, size: Int, color: Int = palette.ink, bold: Boolean = false) =
        TextView(activity).apply {
            text = value
            textSize = size.toFloat()
            includeFontPadding = false
            setTextColor(color)
            if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
    private fun row() = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private fun weight() = LinearLayout.LayoutParams(0, -2, 1f)
    private fun wide(top: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }

    private data class Page(val counts: IntArray, val due: Int, val entries: List<HistoryEntry>, val hasMore: Boolean)

    private fun load(text: String, group: Int, limit: Int): Page {
        val counts = IntArray(3)
        val queue = DailyReview(schedule, activity.getSharedPreferences("settings", 0).getInt("dailyLimit", 10))
        val words = mutableListOf<HistoryEntry>()
        var more = false
        var due = 0
        val match = if (text.isEmpty()) "1" else
            "(instr(lower(original),lower(?))>0 OR instr(lower(translated),lower(?))>0)"
        val args = if (text.isEmpty()) null else arrayOf(text, text)
        HistoryStore(activity.applicationContext).use { history ->
            val db = history.readableDatabase
            db.rawQuery("SELECT id, $match FROM history WHERE favorite=1 ORDER BY id DESC", args).use { ids ->
                val pending = mutableListOf<Long>()
                while (ids.moveToNext()) {
                    val id = ids.getLong(0)
                    val stage = when (schedule.getInt("count_$id", -1)) {
                        -1 -> 0
                        in 0..5 -> 1
                        else -> 2 // The review schedule reaches its longest interval after six successes.
                    }
                    counts[stage]++
                    if (queue.take(id)) due++
                    if (ids.getInt(1) != 0 && (group == -1 || group == stage)) {
                        if (pending.size < limit) pending.add(id) else more = true
                    }
                }
                // Limit each query independently of the number of words the user has imported.
                for (batch in pending.chunked(40)) {
                    val placeholders = batch.joinToString(",") { "?" }
                    db.rawQuery("SELECT id, original, translated, source, target FROM history " +
                        "WHERE favorite=1 AND id IN ($placeholders) ORDER BY id DESC",
                        batch.map { it.toString() }.toTypedArray()).use { cursor ->
                        while (cursor.moveToNext()) words += HistoryEntry(cursor.getLong(0),
                            cursor.getString(1), cursor.getString(2), cursor.getString(3), cursor.getString(4), true)
                    }
                }
            }
        }
        return Page(counts, due, words, more)
    }

    fun show(content: LinearLayout) {
        val area = column()
        var worker = Executors.newSingleThreadExecutor()
        fun update() {
            val stamp = ++request
            val text = query
            val group = filter
            val size = pageSize
            if (worker.isShutdown) return
            worker.execute {
                val page = runCatching { load(text, group, size) }.getOrNull()
                activity.runOnUiThread {
                    if (request != stamp || !area.isAttachedToWindow || activity.isDestroyed) return@runOnUiThread
                    area.removeAllViews()
                    if (page == null) {
                        area.addView(label("단어장을 열 수 없습니다. 다시 시도", 15).apply {
                            setOnClickListener { update() }
                        })
                    } else render(area, page)
                }
            }
        }
        val changes = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key.startsWith("due_")) update()
        }
        area.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                if (worker.isShutdown) worker = Executors.newSingleThreadExecutor()
                refresh = ::update
                schedule.registerOnSharedPreferenceChangeListener(changes)
                update()
            }
            override fun onViewDetachedFromWindow(v: View) {
                request++
                refresh = null
                schedule.unregisterOnSharedPreferenceChangeListener(changes)
                worker.shutdownNow()
            }
        })
        content.addView(area, wide())
    }

    private fun render(area: LinearLayout, page: Page) {
        statsText = labels.indices.joinToString("\n") { "${labels[it]}   ${page.counts[it]}" } +
            "\n\n오늘 복습할 단어   ${page.due}"
        val counters = row()
        labels.forEachIndexed { i, title ->
            val card = column().apply {
                background = box(if (filter == i) palette.inner else palette.card, 14).apply {
                    if (filter == i) setStroke(dp(1), this@WordBook.colors[i])
                }
                setPadding(dp(14), dp(12), dp(14), dp(14))
                val top = row()
                top.addView(ImageView(activity).apply {
                    background = box(colors[i], 20)
                    setImageResource(listOf(R.drawable.nav_chat, R.drawable.nav_book, R.drawable.nav_star)[i])
                    setColorFilter(Color.WHITE)
                    setPadding(dp(6), dp(6), dp(6), dp(6))
                }, dp(36), dp(36))
                top.addView(label(page.counts[i].toString(), 26, palette.muted, true).apply {
                    gravity = Gravity.CENTER
                    setSingleLine()
                    setAutoSizeTextTypeUniformWithConfiguration(10, 26, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                }, weight().apply { height = dp(36) })
                addView(top)
                addView(label(title, 15, bold = true), wide(10))
                isSelected = filter == i
                setOnClickListener {
                    filter = if (filter == i) -1 else i
                    pageSize = 40
                    refresh?.invoke()
                }
            }
            counters.addView(card, weight().apply { if (i > 0) marginStart = dp(14) })
        }
        area.addView(counters)
        if (query.isNotEmpty()) area.addView(label("검색   $query    ×", 15, palette.accent).apply {
            setOnClickListener { query = ""; refresh?.invoke() }
            minimumHeight = dp(44)
            gravity = Gravity.CENTER_VERTICAL
        }, wide(12))
        if (page.entries.isEmpty()) {
            val none = page.counts.sum() == 0
            area.addView(label(if (none) "번역 기록에서 별표를 눌러 단어를 저장하세요." else "해당하는 단어가 없습니다.", 15, palette.muted).apply {
                gravity = Gravity.CENTER
                if (none) setOnClickListener { action("기록") }
            }, wide(36))
        }
        page.entries.forEachIndexed { index, entry ->
            val line = row().apply {
                background = box(palette.card, 14)
                setPadding(dp(10), dp(10), dp(6), dp(10))
                setOnClickListener { details(entry) }
            }
            val text = column()
            text.addView(label(entry.original, 18, bold = true).apply {
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
            })
            text.addView(label(entry.translated, 14, if (dark) 0xffd1c7c1.toInt() else 0xff5b524d.toInt()).apply {
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
            }, wide(4))
            line.addView(text, weight())
            line.addView(ImageButton(activity).apply {
                background = null
                setImageResource(android.R.drawable.ic_lock_silent_mode_off)
                setColorFilter(palette.accent)
                contentDescription = "발음 듣기"
                setOnClickListener { speak(entry) }
            }, dp(48), dp(48))
            area.addView(line, wide(if (index == 0 && query.isBlank()) 36 else 10))
        }
        if (page.hasMore) area.addView(label("더 보기", 16, palette.accent).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(50)
            setOnClickListener { pageSize += 40; refresh?.invoke() }
        }, wide(10))
    }

    private fun speak(entry: HistoryEntry) = action("발음:" + entry.source + ":" + entry.original)

    private fun details(entry: HistoryEntry) {
        AlertDialog.Builder(activity).setTitle("단어장")
            .setMessage(entry.original + "\n\n" + entry.translated)
            .setPositiveButton("발음 듣기") { _, _ -> speak(entry) }
            .setNeutralButton("복사") { _, _ ->
                activity.getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("단어장", entry.original))
            }.setNegativeButton("닫기", null).show()
    }

    fun search() {
        val input = EditText(activity).apply {
            hint = "원문 또는 번역 검색"
            isSingleLine = true
            setText(query)
            setSelection(query.length)
        }
        AlertDialog.Builder(activity).setTitle("단어장 검색").setView(input)
            .setNegativeButton("취소", null)
            .setNeutralButton("전체 보기") { _, _ -> query = ""; filter = -1; pageSize = 40; refresh?.invoke() }
            .setPositiveButton("검색") { _, _ -> query = input.text.toString().trim(); pageSize = 40; refresh?.invoke() }.show()
    }

    fun stats() {
        AlertDialog.Builder(activity).setTitle("학습 통계").setMessage(statsText ?: "단어장을 불러오는 중입니다.")
            .setNegativeButton("닫기", null)
            .setPositiveButton("복습 시작") { _, _ -> action("복습 시작") }.show()
    }

    fun more() {
        val choices = arrayOf("복습 시작", "단어장 관리", "기록")
        AlertDialog.Builder(activity).setItems(choices) { _, index -> action(choices[index]) }.show()
    }
}
