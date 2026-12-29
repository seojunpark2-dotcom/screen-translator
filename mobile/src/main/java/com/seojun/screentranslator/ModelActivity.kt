package com.seojun.screentranslator

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.Configuration
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Bundle
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams as Params
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.WindowCompat

class ModelActivity : Activity() {
    private var dark = false
    private var pickerModel: String? = null
    private lateinit var content: LinearLayout
    private lateinit var usage: TextView
    private lateinit var current: TextView
    private lateinit var useBasic: Button
    private val cards = ArrayList<ModelCard>()
    private val oldFiles = ArrayList<CleanupCard>()
    private lateinit var cleanupTitle: TextView
    private val ink get() = color(0xEAE1DB, 0x2D2723)
    private val muted get() = color(0xC6BBB4, 0x6A6059)
    private val accent get() = color(0xD9A473, 0x925126)
    private fun color(night: Int, day: Int) = (if (dark) night else day) or Color.BLACK
    private fun dp(size: Int) = (size * resources.displayMetrics.density + 0.5f).toInt()
    private fun bytes(size: Long) = Formatter.formatShortFileSize(this, size)
    private fun shape(fill: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(16).toFloat()
    }

    private fun label(value: String, size: Int, tone: Int = ink, bold: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(tone)
            if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }

    private fun action(title: String, primary: Boolean = false, click: () -> Unit) =
        Button(this).apply {
            text = title
            isAllCaps = false
            textSize = 14f
            setTextColor(if (primary) color(0x281B10, 0xFFFFFF) else ink)
            background = shape(if (primary) accent else color(0x3B332E, 0xEDE4DB))
            setPadding(dp(14), 0, dp(14), 0)
            minWidth = dp(68)
            minimumWidth = dp(68)
            minHeight = dp(44)
            setOnClickListener { click() }
        }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun LinearLayout.append(view: View, space: Int = 0) =
        addView(view, Params(-1, -2).apply { topMargin = dp(space) })

    override fun onCreate(state: Bundle?) {
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        dark = getSharedPreferences("settings", MODE_PRIVATE).getBoolean("dark", night)
        setTheme(if (dark) R.style.AppThemeDark else R.style.AppTheme)
        super.onCreate(state)
        pickerModel = state?.getString("picker")
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
        val root = column().apply {
            fitsSystemWindows = true
            setBackgroundColor(color(0x1D1A17, 0xF6F0EA))
        }
        root.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(label("‹", 34).apply {
                gravity = Gravity.CENTER
                contentDescription = "뒤로"
                setOnClickListener { finish() }
                isFocusable = true
            }, Params(dp(52), dp(54)))
            addView(label("AI 모델", 20, bold = true))
        }, Params(-1, -2))
        content = column().apply { setPadding(dp(16), dp(8), dp(16), dp(32)) }
        current = label("", 17, accent, true)
        usage = label("", 13, muted)
        content.append(current)
        content.append(usage, 5)
        content.append(label("첫 설치 때만 모델을 자동 선택합니다. 이후에는 ML Kit를 포함한 현재 선택을 유지합니다. PC 연결 없이 기기에서 번역합니다.", 14, muted), 8)
        for (model in ModelStore.models) cards.add(ModelCard(model))
        useBasic = action("ML Kit 기본 번역 사용") { ModelStore.select(this, null); refresh() }
        content.append(useBasic, 18)
        content.append(label("ML Kit는 언어팩을 사용하며 AI 문체 설정을 적용하지 않습니다.", 13, muted), 10)
        content.append(label("모델 파일은 Hugging Face에서 받습니다. Wi-Fi를 권장합니다. 앱이 종료되면 이 화면에서 이어받을 수 있습니다.", 13, muted), 18)
        cleanupTitle = label("이전 버전의 모델 파일 정리", 16, bold = true)
        content.append(cleanupTitle, 20)
        for (legacy in ModelStore.retired.filter { it.hasFiles(this) }) oldFiles.add(CleanupCard(legacy))
        root.addView(ScrollView(this).apply { addView(content) }, Params(-1, 0, 1f))
        setContentView(root)
    }

    private val update = object : Runnable {
        override fun run() {
            refresh()
            content.postDelayed(this, if (ModelStore.status?.busy == true) 350L else 1200L)
        }
    }

    override fun onResume() {
        super.onResume()
        ModelStore.measure(this)
        update.run()
    }

    override fun onPause() {
        content.removeCallbacks(update)
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("picker", pickerModel)
        super.onSaveInstanceState(outState)
    }

    private fun refresh() {
        val active = ModelStore.selection(this)
        current.text = "사용 중 · " + active.label
        useBasic.visibility = if (active.file == null) View.GONE else View.VISIBLE
        val status = ModelStore.status
        val oldBytes = oldFiles.sumOf { it.update(status) }
        cleanupTitle.visibility = if (oldFiles.any { it.visible }) View.VISIBLE else View.GONE
        val total = oldBytes + cards.sumOf { it.update(active.file?.name, status) }
        usage.text = "모델 및 캐시 ${bytes(total)}  ·  남은 공간 ${bytes(filesDir.usableSpace)}"
    }

    private fun removeButton(model: ModelArtifact) = action("삭제") {
        AlertDialog.Builder(this).setTitle("${model.name} 삭제")
            .setMessage("이 모델과 부분 다운로드, 임시 파일, 실행 캐시를 기기에서 삭제합니다. 선택한 모델이면 ML Kit로 전환합니다.")
            .setNegativeButton("취소", null).setPositiveButton("삭제") { _, _ ->
                ModelStore.delete(this, model)
                refresh()
            }.show()
    }

    private inner class CleanupCard(val model: ModelArtifact) {
        private val remove = removeButton(model)
        private val title = label("", 14, muted)
        private val panel = LinearLayout(this@ModelActivity).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(title, Params(0, -2, 1f))
            addView(remove)
        }
        val visible get() = panel.visibility == View.VISIBLE

        init { content.append(panel, 8) }

        fun update(state: ModelLibrary.Status?): Long {
            val own = state?.takeIf { it.model == model }
            panel.visibility = if (model.hasFiles(this@ModelActivity) || own?.busy == true) View.VISIBLE else View.GONE
            if (!visible) return 0L
            val used = model.related(this@ModelActivity).filter { it.isFile }.sumOf { it.length() } +
                (ModelStore.cacheSizes[model] ?: 0L)
            val detail = own?.stage ?: "사용 지원 종료"
            title.text = "${model.name}  ·  ${bytes(used)}\n$detail"
            remove.isEnabled = state?.busy != true
            return used
        }
    }

    private inner class ModelCard(val model: ModelSpec) {
        private val panel = column().apply { setPadding(dp(16), dp(14), dp(16), dp(14)) }
        private val summary = label("", 13, muted)
        private val indicator = ProgressBar(this@ModelActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = ColorStateList.valueOf(accent)
        }
        private val remove = removeButton(model)
        private val open = action("가져오기") { importFile(model) }
        private val mainAction = action("다운로드", true) {
            if (ModelStore.status?.busy == true) ModelStore.cancel(model)
            else if (model.installed(this@ModelActivity)) ModelStore.select(this@ModelActivity, model)
            else confirmDownload(model)
            refresh()
        }
        private var wasSelected: Boolean? = null

        init {
            content.append(panel, 14)
            panel.append(label("${model.name}  ·  ${bytes(model.bytes)}", 17, bold = true))
            panel.append(label(model.description, 14, muted), 4)
            if (model.translationOnly) panel.append(label("AI 질문과 요약은 지원하지 않습니다.", 13, muted), 3)
            panel.append(summary, 6)
            panel.append(indicator, 6)
            val buttons = LinearLayout(this@ModelActivity).apply {
                gravity = Gravity.END
                addView(remove, Params(-2, -2))
                addView(open, Params(-2, -2).apply { marginStart = dp(6) })
                addView(mainAction, Params(-2, -2).apply { marginStart = dp(6) })
            }
            panel.append(buttons, 10)
        }

        fun update(active: String?, state: ModelLibrary.Status?): Long {
            val ctx = this@ModelActivity
            val selected = active == model.filename
            val installed = model.installed(ctx)
            val partial = model.partial(ctx).length()
            val stale = model.importing(ctx).length()
            val used = model.file(ctx).length() + partial + stale + (ModelStore.cacheSizes[model] ?: 0L)
            val own = state?.takeIf { it.model == model }
            val busy = state?.busy == true
            val transfer = own?.busy == true && own.stage != "모델과 캐시 삭제 중"
            val percent = ((own?.bytes ?: 0L) * 100 / model.bytes).coerceIn(0, 100).toInt()
            if (wasSelected != selected) {
                panel.background = shape(color(0x28231F, 0xFCFAF6)).apply { if (selected) setStroke(dp(2), accent) }
                wasSelected = selected
            }
            summary.text = when {
                transfer -> "${own?.stage} $percent% · ${bytes(own?.bytes ?: 0L)}"
                own != null -> own.stage + if (used > 0) " · ${bytes(used)}" else ""
                selected -> "선택됨 · ${bytes(used)} 사용"
                installed -> "설치됨 · ${bytes(used)} 사용"
                partial > 0 -> "일시정지됨 · ${bytes(used)} 사용"
                model.hasFiles(ctx) -> "남은 파일 · ${bytes(used)}"
                else -> "설치 전"
            }
            indicator.visibility = if (transfer) View.VISIBLE else View.GONE
            indicator.progress = percent
            remove.visibility = if (!busy && model.hasFiles(ctx)) View.VISIBLE else View.GONE
            open.visibility = if (!busy && !installed) View.VISIBLE else View.GONE
            mainAction.visibility = if (selected || busy && !transfer) View.GONE else View.VISIBLE
            mainAction.text = when {
                transfer -> if (own?.stage == "가져오는 중") "취소" else "일시정지"
                installed -> "선택"
                partial > 0 -> "이어받기"
                else -> "다운로드"
            }
            return used
        }
    }

    private fun confirmDownload(model: ModelSpec) {
        val metered = getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered
        val detail = if (metered) "데이터 요금이 발생할 수 있습니다." else "데이터 요금이 부과되는 연결로 바뀌면 일시정지합니다."
        AlertDialog.Builder(this).setTitle("${model.name} 다운로드")
            .setMessage("Hugging Face에서 ${bytes(model.bytes)} 모델을 다운로드합니다. $detail\n\n배포처 · ${model.repository}\n이용 조건 · ${model.license}\n\n번역할 내용은 이 서버에 보내지 않습니다.")
            .setNeutralButton("모델 정보") { _, _ ->
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://huggingface.co/${model.repository}")))
                } catch (_: android.content.ActivityNotFoundException) {
                    Toast.makeText(this, "브라우저를 열 수 없습니다.", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("취소", null).setPositiveButton("다운로드") { _, _ ->
                ModelStore.start(this, model, metered)
                refresh()
            }.show()
    }

    private fun importFile(model: ModelSpec) {
        AlertDialog.Builder(this).setTitle("모델 파일 가져오기")
            .setMessage("아래 배포 파일을 선택하세요. 크기와 SHA-256이 일치한 경우에만 설치합니다.\n\n배포처 · ${model.repository}\n이용 조건 · ${model.license}\n\n${model.filename}\n${model.bytes} 바이트")
            .setNegativeButton("취소", null).setPositiveButton("파일 선택") { _, _ ->
                pickerModel = model.filename
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }
                try {
                    startActivityForResult(intent, 1)
                } catch (_: android.content.ActivityNotFoundException) {
                    Toast.makeText(this, "파일 선택기를 열 수 없습니다.", Toast.LENGTH_SHORT).show()
                }
            }.show()
    }

    @Deprecated("Framework file picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 1) return
        val model = ModelStore.models.firstOrNull { it.filename == pickerModel } ?: return
        pickerModel = null
        val uri = data?.data ?: return
        if (resultCode == RESULT_OK) ModelStore.start(this, model, uri = uri)
    }
}
