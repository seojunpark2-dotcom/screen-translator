package com.seojun.screentranslator

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

internal object LibraryShelf {
    data class Entry(val uris: List<String>, val page: Int, val count: Int, val title: String) {
        val id get() = uris.first()
    }

    fun read(recent: JSONArray): List<Entry> = (0 until recent.length()).map { i ->
        val item = recent.getJSONObject(i)
        val pages = item.getJSONArray("uris")
        val uris = (0 until pages.length()).map { pages.getString(it) }
        val title = when (val id = uris.first()) {
            "sample://en" -> "The Last Pudding"
            "sample://ja" -> "最後のプリン"
            else -> item.optString("title").ifBlank { Uri.parse(id).lastPathSegment.orEmpty().substringAfterLast('/') }
        }
        Entry(uris, item.getInt("page"), item.getInt("count"), title)
    }.distinctBy { it.id }

    fun save(recent: JSONArray, entry: Entry): JSONArray {
        val list = JSONArray().put(JSONObject().put("uris", JSONArray(entry.uris))
            .put("page", entry.page).put("count", entry.count).put("title", entry.title))
        val seen = mutableSetOf(entry.id)
        for (i in 0 until recent.length()) {
            if (list.length() >= 40) break
            val old = recent.getJSONObject(i)
            if (seen.add(old.getJSONArray("uris").getString(0))) list.put(old)
        }
        return list
    }

    fun <T> search(books: List<T>, text: String, title: (T) -> String): List<T> =
        books.filter { title(it).contains(text.trim(), ignoreCase = true) }
}
