package com.andri.thermalprint

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object Recents {
    class Item(val kind: Int, val name: String, val uri: String, val time: Long)

    private fun prefs(c: Context) = c.getSharedPreferences("struk", Context.MODE_PRIVATE)

    fun list(c: Context): MutableList<Item> {
        val out = mutableListOf<Item>()
        try {
            val a = JSONArray(prefs(c).getString("recents", "[]"))
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                out.add(Item(o.optInt("k"), o.optString("n"), o.optString("u"), o.optLong("t")))
            }
        } catch (_: Exception) {
        }
        return out
    }

    private fun save(c: Context, l: List<Item>) {
        val a = JSONArray()
        for (it in l) a.put(JSONObject().put("k", it.kind).put("n", it.name).put("u", it.uri).put("t", it.time))
        prefs(c).edit().putString("recents", a.toString()).apply()
    }

    fun add(c: Context, kind: Int, name: String, uri: String) {
        val l = list(c)
        l.removeAll { it.kind == kind && it.name == name && it.uri == uri }
        l.add(0, Item(kind, name, uri, System.currentTimeMillis()))
        save(c, l.take(50))
    }

    fun remove(c: Context, item: Item) {
        val l = list(c)
        l.removeAll { it.kind == item.kind && it.name == item.name && it.uri == item.uri && it.time == item.time }
        save(c, l)
    }

    fun clear(c: Context) {
        prefs(c).edit().putString("recents", "[]").apply()
    }

    fun logPrint(c: Context) {
        val p = prefs(c)
        val old = p.getString("plog", "") ?: ""
        val list = old.split(",").filter { it.isNotBlank() }.takeLast(299).toMutableList()
        list.add(System.currentTimeMillis().toString())
        p.edit().putString("plog", list.joinToString(",")).apply()
    }

    fun printedSince(c: Context, days: Int): Int {
        val old = prefs(c).getString("plog", "") ?: ""
        val limit = System.currentTimeMillis() - days * 86400000L
        return old.split(",").mapNotNull { it.toLongOrNull() }.count { it >= limit }
    }
}
