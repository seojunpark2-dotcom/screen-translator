package com.seojun.screentranslator

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.*
import org.json.JSONArray
import java.net.URI
import java.net.URLEncoder
import kotlin.math.roundToInt

internal object LibraryRules {
    fun viewport(width: Int, height: Int): Pair<Int, Int>? {
        if (width < 1 || height < 1) return null
        val ratio = (2048.0 / maxOf(width, height)).coerceAtMost(1.0)
        return (width * ratio).roundToInt().coerceAtLeast(1) to (height * ratio).roundToInt().coerceAtLeast(1)
    }

    fun progress(page: Int, count: Int) =
        if (count <= 0) 0 else (100.0 * (page.coerceIn(0, count - 1) + 1) / count).roundToInt()

    fun site(input: String): String? {
        val value = input.trim()
        val url = if ("://" in value) value else "https://$value"
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (uri.scheme != "https" || uri.userInfo != null || uri.host.isNullOrBlank()) return null
        if ("://" !in value && '.' !in uri.host) return null
        return uri.toASCIIString()
    }

    fun destination(input: String): String? {
        site(input)?.let { return it }
        val term = input.trim()
        if (term.isEmpty() || Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(term)) return null
        return "https://www.google.com/search?q=" + URLEncoder.encode(term, "UTF-8")
    }
}

internal class LibraryTabs(val activity: Activity, val dark: Boolean) {
    private val shelf = activity.getSharedPreferences("shelf", Activity.MODE_PRIVATE)
    private val paper = if (dark) 0xff1d1a17.toInt() else 0xfff5efeb.toInt()
    private val panel = if (dark) 0xff28231f.toInt() else 0xfffcfaf6.toInt()
    private val chip = if (dark) 0xff3a312b.toInt() else 0xfff0e8e1.toInt()
    private val ink = if (dark) 0xffeae1db.toInt() else 0xff2d2723.toInt()
    private val secondary = if (dark) 0xffd1c7c1.toInt() else 0xff5b524d.toInt()
    private val accent = if (dark) 0xffd9a473.toInt() else 0xffa66d38.toInt()
    private fun dp(n: Int) = (activity.resources.displayMetrics.density * n).roundToInt()
    private fun box(c: Int, r: Int = 20) = GradientDrawable().apply { setColor(c); cornerRadius = dp(r).toFloat() }
    private fun label(value: String, size: Int, color: Int = ink, bold: Boolean = false) =
        TextView(activity).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(color)
            if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER_VERTICAL
        }
    private fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun weight() = LinearLayout.LayoutParams(0, -2, 1f)
    private fun wide(margin: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(margin) }
    private fun icon(id: Int, color: Int, size: Int) = ImageView(activity).apply {
        setImageResource(id)
        setColorFilter(color)
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
    }

    private data class Book(val id: String, val title: String, val progress: Int = 0)
    private val recommendations = listOf(
        Book("https://www.webtoons.com/en/fantasy/tower-of-god/list?title_no=95", "Tower of God"),
        Book("https://www.webtoons.com/en/fantasy/omniscient-reader/list?title_no=2154", "Omniscient Reader"),
        Book("https://www.webtoons.com/en/romance/lore-olympus/list?title_no=1320", "Lore Olympus")
    )
    private fun saved() = shelf.getStringSet("webBooks", emptySet()).orEmpty()
    private val sampleCovers = mutableMapOf<String, android.graphics.Bitmap?>()
    private fun books(): List<Book> {
        val recent = JSONArray(shelf.getString("recent", "[]"))
        val entries = LibraryShelf.read(recent).map {
            Book(it.id, it.title, LibraryRules.progress(it.page, it.count))
        }
        return (entries + Book("sample://en", "The Last Pudding") +
            recommendations.filter { it.id in saved() }).distinctBy { it.id }
    }

    private fun open(book: Book) {
        if (book.id.startsWith("https://")) visit(book.id)
        else activity.startActivity(Intent(activity, MangaActivity::class.java).putExtra("bookId", book.id))
    }

    private fun cover(book: Book): FrameLayout {
        val frame = object : FrameLayout(activity) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val width = MeasureSpec.getSize(widthMeasureSpec)
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(width * 3 / 2, MeasureSpec.EXACTLY))
            }
        }
        frame.background = box(chip, 9)
        frame.clipToOutline = true
        frame.setOnClickListener { open(book) }
        if (book.id.startsWith("sample://")) {
            val lang = if (book.id == "sample://ja") "ja" else "en"
            val bitmap = sampleCovers.getOrPut(lang) {
                activity.assets.open("sample_manga/$lang/00.webp").use {
                    BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 2 })
                }
            }
            frame.addView(ImageView(activity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setImageBitmap(bitmap)
            }, -1, -1)
        } else {
            val colors = when (recommendations.indexOf(book)) {
                0 -> intArrayOf(0xffba361c.toInt(), 0xff052c55.toInt())
                1 -> intArrayOf(0xff53326b.toInt(), 0xff172842.toInt())
                2 -> intArrayOf(0xffb43969.toInt(), 0xff113953.toInt())
                else -> intArrayOf(chip, accent)
            }
            frame.addView(label(book.title.take(1), 48, 0xbbffffff.toInt(), true).apply {
                gravity = Gravity.CENTER
                background = GradientDrawable(GradientDrawable.Orientation.TL_BR, colors)
            }, -1, -1)
        }
        frame.addView(label(book.title, 13, Color.WHITE, true).apply {
            setPadding(dp(8), dp(30), dp(8), dp(10))
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0, 0xcd000000.toInt()))
        }, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        if (book.progress > 0) {
            frame.addView(label("${book.progress}%", 11, Color.BLACK).apply {
                setPadding(dp(7), dp(3), dp(7), dp(3))
                background = box(Color.WHITE, 12)
            }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
                marginEnd = dp(6); topMargin = dp(6)
            })
        }
        return frame
    }

    fun library(content: LinearLayout) {
        val grid = column()
        content.addView(grid, wide(4))
        fun refresh() {
            grid.removeAllViews()
            for (group in books().chunked(3)) {
                val line = row()
                repeat(3) { i ->
                    if (i > 0) line.addView(Space(activity), dp(12), 1)
                    val book = group.getOrNull(i)
                    val view = if (book == null) Space(activity) else cover(book).apply {
                        setOnLongClickListener { manage(book); true }
                    }
                    line.addView(view, weight())
                }
                grid.addView(line, wide(if (grid.childCount == 0) 0 else 12))
            }
        }
        refresh()
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "recent" || key == "webBooks") refresh()
        }
        grid.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = shelf.registerOnSharedPreferenceChangeListener(listener)
            override fun onViewDetachedFromWindow(v: View) = shelf.unregisterOnSharedPreferenceChangeListener(listener)
        })
    }

    private fun manage(book: Book) {
        if (book.id.startsWith("sample://")) {
            val samples = listOf(Book("sample://en", "The Last Pudding"), Book("sample://ja", "最後のプリン"))
            AlertDialog.Builder(activity).setTitle("샘플 만화").setItems(arrayOf("영어", "일본어")) { _, i -> open(samples[i]) }.show()
            return
        }
        AlertDialog.Builder(activity).setTitle(book.title).setMessage("라이브러리에서만 제외할까요? 원본 파일은 유지됩니다.")
            .setNegativeButton("취소", null).setPositiveButton("제외") { _, _ ->
                if (book.id in saved()) shelf.edit().putStringSet("webBooks", saved() - book.id).apply()
                else {
                    val recent = JSONArray(shelf.getString("recent", "[]"))
                    for (i in recent.length() - 1 downTo 0)
                        if (recent.getJSONObject(i).getJSONArray("uris").getString(0) == book.id) recent.remove(i)
                    shelf.edit().putString("recent", recent.toString()).apply()
                }
            }.show()
    }

    fun search() {
        val all = books()
        val query = EditText(activity).apply { hint = "제목 검색"; isSingleLine = true }
        val list = ListView(activity)
        val empty = label("검색 결과가 없습니다.", 14, secondary)
        val body = column().apply {
            setPadding(dp(16), 0, dp(16), dp(12))
            addView(query); addView(empty); addView(list)
        }
        list.emptyView = empty
        val dialog = AlertDialog.Builder(activity).setTitle("라이브러리 검색").setView(body)
            .setNegativeButton("닫기", null).create()
        fun filter(text: String) {
            val found = LibraryShelf.search(all, text) { it.title }
            list.adapter = ArrayAdapter(activity, android.R.layout.simple_list_item_1, found.map { it.title })
            list.setOnItemClickListener { _, _, index, _ -> dialog.dismiss(); open(found[index]) }
        }
        filter("")
        query.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = filter(s.toString())
            override fun afterTextChanged(s: android.text.Editable?) = Unit
        })
        dialog.show()
    }

    private fun detail(title: String, sub: String) = column().apply {
        addView(label(title, 15, ink, true))
        addView(label(sub, 13, secondary), wide(3))
    }

    fun importManga() {
        val sheet = Dialog(activity)
        sheet.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val body = column().apply {
            background = box(paper, 28)
            setPadding(dp(16), dp(20), dp(16), dp(24))
            addView(View(activity).apply { background = box(secondary, 2) },
                LinearLayout.LayoutParams(dp(32), dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL })
            addView(label("가져오기 소스 선택", 19, ink, true), wide(22))
            addView(label("만화가 위치한 곳을 선택하세요. 가져온 파일은 로컬 라이브러리에만 표시됩니다.", 13, secondary), wide(10))
        }
        fun source(kind: String, title: String, sub: String, image: Int) {
            val line = row().apply {
                background = box(panel)
                setPadding(dp(16), dp(16), dp(16), dp(16))
                addView(icon(image, accent, 44).apply {
                    background = box(chip, 12)
                    setPadding(dp(10), dp(10), dp(10), dp(10))
                })
                addView(detail(title, sub), weight().apply { marginStart = dp(14) })
                addView(icon(R.drawable.nav_arrow, secondary, 20))
                setOnClickListener {
                    sheet.dismiss()
                    activity.startActivity(Intent(activity, MangaActivity::class.java).putExtra("importType", kind))
                }
            }
            body.addView(line, wide(12))
        }
        source("archive", "아카이브", "ZIP 및 CBZ 파일", R.drawable.nav_folder)
        source("folder", "이미지 폴더", "JPG, PNG 및 WEBP", R.drawable.nav_photo)
        source("pdf", "PDF 문서", "페이지별로 가져오기", R.drawable.nav_text)
        source("all", "다른 앱", "파일 관리자 또는 클라우드 드라이브에서 선택", R.drawable.nav_download)
        sheet.setContentView(ScrollView(activity).apply { addView(body) })
        sheet.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM)
            setLayout(-1, -2)
        }
        sheet.show()
    }

    private fun visit(url: String) {
        activity.startActivity(Intent(activity, ReaderActivity::class.java).putExtra("page", url))
    }

    private val sites = listOf(
        "WEBTOON" to "https://www.webtoons.com/",
        "MANGA Plus" to "https://mangaplus.shueisha.co.jp/",
        "KADOCOMI" to "https://comic-walker.com/",
        "pixiv Comic" to "https://comic.pixiv.net/",
        "Shonen Jump+" to "https://shonenjumpplus.com/",
        "Tonari no YJ" to "https://tonarinoyj.jp/",
        "web Action" to "https://comic-action.com/",
        "Zenon Plus" to "https://comic-zenon.com/"
    )
    private fun siteAt(index: Int): Pair<String, String> {
        val (name, address) = sites[index]
        return (shelf.getString("name$index", name) ?: name) to (shelf.getString("url$index", address) ?: address)
    }

    private fun editSites(update: () -> Unit) {
        val names = sites.indices.map { siteAt(it).first }
        AlertDialog.Builder(activity).setTitle("만화 웹사이트 편집").setItems(names.toTypedArray()) { _, i ->
            val name = EditText(activity).apply { hint = "이름"; isSingleLine = true; setText(siteAt(i).first) }
            val url = EditText(activity).apply { hint = "HTTPS 주소"; isSingleLine = true; setText(siteAt(i).second) }
            val fields = column().apply { setPadding(dp(20),0,dp(20),0); addView(name); addView(url) }
            val form = AlertDialog.Builder(activity).setView(fields).setTitle("웹사이트 편집")
                .setPositiveButton("저장", null).setNegativeButton("취소", null)
                .setNeutralButton("기본값") { _, _ ->
                    shelf.edit().remove("name$i").remove("url$i").apply()
                    update()
                }.show()
            form.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val address = LibraryRules.site(url.text.toString())
                when {
                    name.text.isBlank() -> name.error = "이름을 입력하세요"
                    address == null -> url.error = "HTTPS 주소를 입력하세요"
                    else -> {
                        shelf.edit().putString("name$i", name.text.toString().trim()).putString("url$i", address).apply()
                        form.dismiss()
                        update()
                    }
                }
            }
        }.show()
    }

    fun explore(content: LinearLayout) {
        val query = EditText(activity).apply {
            hint = "만화를 검색하거나 웹 주소를 입력하세요..."
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            textSize = 14f
            setHintTextColor(secondary)
            setTextColor(ink)
            background = box(panel)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            minimumHeight = dp(52)
            setCompoundDrawablesRelativeWithIntrinsicBounds(
                activity.getDrawable(R.drawable.nav_search)?.mutate()?.apply { setTint(secondary) }, null, null, null)
            compoundDrawablePadding = dp(10)
            setOnEditorActionListener { _, action, event ->
                if (action != EditorInfo.IME_ACTION_SEARCH && event?.keyCode != android.view.KeyEvent.KEYCODE_ENTER)
                    return@setOnEditorActionListener false
                if (event == null || event.action == android.view.KeyEvent.ACTION_DOWN) {
                    val url = LibraryRules.destination(text.toString())
                    if (url != null) visit(url) else error = "검색어나 HTTPS 주소를 입력하세요"
                }
                true
            }
        }
        content.addView(query, wide(12))
        content.addView(row().apply {
            background = box(panel)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            addView(icon(R.drawable.lib_globe, accent, 40).apply {
                background = box(chip, 12)
                setPadding(dp(8), dp(8), dp(8), dp(8))
            })
            addView(detail("웹 만화 번역", "웹사이트를 선택하거나 만화를 검색하세요. 이미지는 열림 후 감지됩니다"),
                weight().apply { marginStart = dp(12) })
            setOnClickListener { activity.startActivity(Intent(activity, ReaderActivity::class.java)) }
        }, wide(16))

        val links = column().apply {
            background = box(panel)
            setPadding(dp(12), dp(14), dp(12), dp(14))
        }
        val head = row().apply {
            setPadding(dp(4), 0, 0, 0)
            addView(label("만화 웹사이트", 16, ink, true), weight())
        }
        val edit = label("편집", 14, accent).apply { gravity = Gravity.CENTER }
        val expand = label("", 14, accent).apply { gravity = Gravity.CENTER }
        head.addView(edit, dp(48), dp(48))
        head.addView(expand, dp(82), dp(48))
        links.addView(head)
        val shortcuts = column()
        links.addView(shortcuts)
        content.addView(links, wide(16))
        var expanded = false
        val badges = listOf(
            R.drawable.onboarding_app_webtoon, R.drawable.ic_manga_site_mangaplus,
            R.drawable.ic_manga_site_kadocomi, R.drawable.ic_manga_site_pixiv,
            R.drawable.ic_manga_site_jumpplus, R.drawable.ic_manga_site_tonari,
            R.drawable.ic_manga_site_action, R.drawable.ic_manga_site_zenon
        )
        fun refresh() {
            shortcuts.removeAllViews()
            expand.text = if (expanded) "접기  ⌃" else "펼치기  ⌄"
            val colors = listOf("#00C764", "#E0442F", "#151515", "#FFBC00", "#DC1E2D", "#A47E60", "#907963", "#EF5749")
            repeat(if (expanded) 2 else 1) { r ->
                val line = row().apply { gravity = Gravity.TOP }
                repeat(4) { c ->
                    val i = r * 4 + c
                    val (title, url) = siteAt(i)
                    val shortcut = column().apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                        minimumHeight = dp(96)
                        val badge = if (sites[i] == (title to url)) ImageView(activity).apply {
                            setImageResource(badges[i])
                            scaleType = ImageView.ScaleType.CENTER_CROP
                            background = box(panel, 12)
                            clipToOutline = true
                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        } else label(title.take(1), 26, Color.WHITE, true).apply {
                            background = box(Color.parseColor(colors[i]), 12)
                            gravity = Gravity.CENTER
                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        }
                        addView(badge, dp(52), dp(52))
                        addView(label(title, 13, secondary).apply {
                            gravity = Gravity.CENTER
                            maxLines = 2
                            ellipsize = TextUtils.TruncateAt.END
                        }, wide(4))
                        setOnClickListener { visit(url) }
                    }
                    line.addView(shortcut, weight())
                }
                shortcuts.addView(line, wide(if (r == 0) 14 else 12))
            }
        }
        refresh()
        edit.setOnClickListener { editSites(::refresh) }
        expand.setOnClickListener { expanded = !expanded; refresh() }

        val heading = row()
        heading.addView(label("Recommended manga", 16, ink, true), weight())
        val hide = label("", 14, accent).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
        heading.addView(hide, dp(54), dp(44))
        content.addView(heading, wide(6))
        val cards = row().apply { gravity = Gravity.TOP }
        recommendations.forEachIndexed { index, book ->
            val tile = column()
            tile.addView(cover(book), wide())
            val save = label("", 14, accent).apply { gravity = Gravity.CENTER }
            fun reflect() { save.text = if (book.id in saved()) "Saved" else "Save manga" }
            reflect()
            save.setOnClickListener {
                if (book.id in saved()) {
                    Toast.makeText(activity, "라이브러리에 저장된 작품입니다.", Toast.LENGTH_SHORT).show()
                } else {
                    shelf.edit().putStringSet("webBooks", saved() + book.id).apply()
                    reflect()
                }
            }
            tile.addView(save, -1, dp(48))
            cards.addView(tile, weight().apply { if (index != 0) marginStart = dp(12) })
        }
        content.addView(cards)
        fun showRecommendations(visible: Boolean) {
            cards.visibility = if (visible) View.VISIBLE else View.GONE
            hide.text = if (visible) "Hide" else "Show"
        }
        hide.setOnClickListener {
            val visible = cards.visibility != View.VISIBLE
            shelf.edit().putBoolean("showRecommendations", visible).apply()
            showRecommendations(visible)
        }
        showRecommendations(shelf.getBoolean("showRecommendations", true))
    }
}
