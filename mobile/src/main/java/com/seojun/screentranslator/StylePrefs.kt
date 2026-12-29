package com.seojun.screentranslator

import android.content.SharedPreferences
import android.graphics.Color

enum class StyleScope(val prefix: String, val title: String) {
    // The previous full-screen preferences are the shared values, including future edits.
    COMMON("full", "공통 스타일"),
    SCREEN("screen", "전체 번역"),
    DRAG("drag", "드래그 번역"),
    AREA("area", "영역 번역"),
    MANGA("manga", "만화 번역"),
    PHOTO("photo", "사진 번역");

    val commonKey get() = prefix + "UseCommon"
}

internal object StylePrefs {
    private val defaults = mapOf(
        "Cover" to true, "White" to true, "Smart" to true, "Sharp" to true,
        "Padding" to 2, "TextColor" to Color.WHITE, "TextSize" to 14,
        "Bold" to false, "Background" to 0xff222222.toInt(), "Opacity" to 100
    )

    fun prefix(prefs: SharedPreferences, mode: StyleScope): String =
        if (mode == StyleScope.COMMON || prefs.getBoolean(mode.commonKey, true))
            StyleScope.COMMON.prefix else mode.prefix

    fun affects(prefs: SharedPreferences, mode: StyleScope, key: String?): Boolean {
        val prefix = prefix(prefs, mode)
        return key == mode.commonKey || key != null && key.startsWith(prefix) &&
            key.substring(prefix.length) in defaults
    }

    /** Copy once when opting out. Keeping a private set avoids destroying edits on re-link. */
    fun initialize(prefs: SharedPreferences, mode: StyleScope) {
        if (mode == StyleScope.COMMON || prefs.getBoolean(mode.prefix + "StyleInitialized", false)) return
        val existing = prefs.all
        val previousDrag = mode == StyleScope.DRAG &&
            listOf("simpleForeground", "simpleBackground", "simpleSize", "simpleOpacity").any(existing::containsKey)
        val previousArea = mode == StyleScope.AREA &&
            listOf("areaBackground", "areaTextColor", "areaTextSize", "areaBold").any(existing::containsKey)
        val seed = defaults.toMutableMap()
        for (suffix in defaults.keys) existing["full" + suffix]?.let { seed[suffix] = it }
        if (!existing.containsKey("fullCover")) seed["Cover"] = !prefs.getBoolean("fullTransparent", false)
        if (previousDrag || previousArea) {
            seed["White"] = false
            seed["Smart"] = false
            seed["Cover"] = true
            seed["Opacity"] = 100
            if (previousDrag) {
                val bg = prefs.getInt("simpleBackground", 0xff28231f.toInt())
                seed["Background"] = bg or Color.BLACK
                seed["Opacity"] = prefs.getInt("simpleOpacity", (Color.alpha(bg) * 100 + 127) / 255)
                seed["TextColor"] = prefs.getInt("simpleForeground", 0xffeae1db.toInt())
                seed["TextSize"] = prefs.getInt("simpleSize", 16)
            } else {
                seed["Background"] = Color.WHITE
                seed["TextColor"] = Color.BLACK
                seed["TextSize"] = 13
            }
        }
        val editor = prefs.edit()
        for ((suffix, value) in seed) {
            val key = mode.prefix + suffix
            if (existing.containsKey(key)) continue
            when (value) {
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
            }
        }
        editor.putBoolean(mode.prefix + "StyleInitialized", true).apply()
    }
}
