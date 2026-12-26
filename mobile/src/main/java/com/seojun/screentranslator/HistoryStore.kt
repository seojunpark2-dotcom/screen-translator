package com.seojun.screentranslator

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class HistoryEntry(val id: Long, val original: String, val translated: String, val source: String, val target: String, val favorite: Boolean)

class HistoryStore(context: Context, databaseName: String = "translations.db") : SQLiteOpenHelper(context, databaseName, null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE history (id INTEGER PRIMARY KEY AUTOINCREMENT, original TEXT NOT NULL, translated TEXT NOT NULL, source TEXT NOT NULL, target TEXT NOT NULL, favorite INTEGER NOT NULL DEFAULT 0, created INTEGER NOT NULL)")
    }
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) = Unit
    fun add(original: String, translated: String, source: String, target: String, saved:Boolean=false) {
        writableDatabase.insertOrThrow("history", null, ContentValues().apply {
            put("favorite",if(saved) 1 else 0)
            put("original", original); put("translated", translated); put("source", source); put("target", target); put("created", System.currentTimeMillis())
        })
    }
    fun list(favorites: Boolean = false, limit: Int? = 200, search:String=""): List<HistoryEntry> {
        val result = mutableListOf<HistoryEntry>()
        val where = (if(favorites) "favorite=1" else "1") + if(search.isBlank()) "" else " AND (instr(lower(original), lower(?))>0 OR instr(lower(translated), lower(?))>0)"
        readableDatabase.query("history", null, where, if(search.isBlank()) null else arrayOf(search,search), null, null, "id DESC", limit?.toString()).use { c ->
            while (c.moveToNext()) result.add(HistoryEntry(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getInt(5) == 1))
        }
        return result
    }
    fun favorite(id: Long, value: Boolean) { writableDatabase.update("history", ContentValues().apply { put("favorite", if (value) 1 else 0) }, "id=?", arrayOf(id.toString())) }
    fun delete(id: Long) { writableDatabase.delete("history", "id=?", arrayOf(id.toString())) }
    fun importWords(json:String):Int {
        val array=org.json.JSONArray(json)
        require(array.length()<=10000)
        val db=writableDatabase
        var added=0
        db.beginTransaction()
        try {
            for(i in 0 until array.length()){
                val row=array.getJSONObject(i)
                val word=row.getString("word").trim()
                val meaning=row.getString("meaning").trim()
                require(word.length in 1..10000 && meaning.length in 1..10000)
                val exists=db.rawQuery("SELECT 1 FROM history WHERE favorite=1 AND original=? AND translated=? LIMIT 1",arrayOf(word,meaning)).use{it.moveToFirst()}
                if(!exists){
                    add(word,meaning,row.optString("source","auto").take(12),row.optString("target","ko").take(12),true)
                    added++
                }
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        return added
    }
    fun exportWords()=org.json.JSONArray().apply{
        list(true,null).forEach { e->put(org.json.JSONObject().put("word",e.original).put("meaning",e.translated).put("source",e.source).put("target",e.target)) }
    }.toString()
    fun clear() { writableDatabase.delete("history", null, null) }
}

