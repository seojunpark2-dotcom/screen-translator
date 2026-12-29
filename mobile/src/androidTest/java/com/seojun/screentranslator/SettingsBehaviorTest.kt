package com.seojun.screentranslator

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

internal fun withIsolatedSettings(test: (Context, SharedPreferences) -> Unit) {
    val name = "test-settings-" + UUID.randomUUID()
    val base = InstrumentationRegistry.getInstrumentation().targetContext
    val prefs = base.getSharedPreferences(name, 0)
    val ctx = object : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(key: String, mode: Int): SharedPreferences =
            if (key == "settings") prefs else super.getSharedPreferences(key, mode)
    }
    try { test(ctx, prefs) } finally { base.deleteSharedPreferences(name) }
}

class SettingsBehaviorTest {
    private val runner = InstrumentationRegistry.getInstrumentation()

    @Test fun transparentCommonStyleLeavesSourceVisibleInAreaMode() = withIsolatedSettings { ctx, prefs ->
        runner.runOnMainSync {
            prefs.edit().putBoolean("fullTransparent",true).putBoolean("fullSmart",true).apply()
            val overlay = ResultOverlayView(ctx).apply {
                imageWidth = 640
                imageHeight = 360
                blocks = listOf(TranslationBlock("Hello", "안녕", Rect(80, 80, 560, 240)))
                samples = listOf(Color.BLACK)
                layout(0, 0, 640, 360)
            }
            val result = android.graphics.Bitmap.createBitmap(640, 360, android.graphics.Bitmap.Config.ARGB_8888)
            try {
                result.eraseColor(Color.RED)
                overlay.draw(android.graphics.Canvas(result))
                assertEquals(Color.RED, result.getPixel(105, 140))
                assertEquals(Color.RED, result.getPixel(40, 140))
            } finally { result.recycle() }
        }
    }

    @Test fun bothDragCardsUseCommonStyleUntilOverridden() = withIsolatedSettings { ctx, prefs ->
        runner.runOnMainSync {
            prefs.edit().putInt("simpleForeground", Color.CYAN).putInt("simpleBackground", Color.BLUE).apply()
            fun inspect(mode: Int, expectedBackground: Int) {
                prefs.edit().putInt("displayMode",mode).apply()
                val copied = mutableListOf<String>()
                val card = FloatingTools(ctx,listOf(TranslationBlock("Hello","안녕",Rect(10,10,90,40))),
                    500,900,500,900,FloatingTools.Mode.PHRASE,{},{copied.add(it)},{},{},{_,_->})
                val labels = ArrayList<View>()
                card.findViewsWithText(labels,"안녕",View.FIND_VIEWS_WITH_TEXT)
                val label = labels.single() as TextView
                assertEquals(if(expectedBackground == Color.BLUE) Color.CYAN else Color.BLACK,label.currentTextColor)
                val panel = label.parent as View
                assertEquals(expectedBackground,(panel.background as GradientDrawable).color?.defaultColor)
                val actions = ArrayList<View>()
                card.findViewsWithText(actions,"복사",View.FIND_VIEWS_WITH_TEXT)
                assertTrue(actions.single().performClick())
                assertEquals(listOf("안녕"),copied)
            }
            inspect(0,Color.WHITE)
            inspect(1,Color.WHITE)
            StylePrefs.initialize(prefs,StyleScope.DRAG)
            prefs.edit().putBoolean(StyleScope.DRAG.commonKey,false).apply()
            inspect(0,Color.BLUE)
            inspect(1,Color.BLUE)
            prefs.edit().putBoolean(StyleScope.DRAG.commonKey,true).apply()
            inspect(0,Color.WHITE)
        }
    }

    @Test fun editsApplyToAnExistingEngineWithoutNeedingModelsOrNetwork() = withIsolatedSettings { ctx,prefs ->
        val engine = TranslationEngine(ctx)
        try {
            for (term in listOf("기차", "열차")) {
                prefs.edit().putString("glossary",org.json.JSONObject().put("train",term).toString()).apply()
                val completed = java.util.concurrent.CountDownLatch(1)
                var result: String? = null
                engine.translate("train","en","ko", { result = it; completed.countDown() }, { completed.countDown() })
                assertTrue(completed.await(15,java.util.concurrent.TimeUnit.SECONDS))
                assertEquals(term,result)
            }
        } finally { engine.close() }
    }
}
