package io.github.himanshujain112.skytaps.control

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Persistent on-device memory per app package name (saved button coordinates & short notes). */
internal object AppMemory {
    private const val PREFS = "app_memory"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun saveSpot(context: Context, appPackage: String, name: String, x: Int, y: Int, note: String) {
        val cleanPkg = appPackage.ifBlank { "global" }
        val cleanName = name.trim().take(48)
        if (cleanName.isBlank()) return
        val arr = loadArray(context, cleanPkg)
        val filtered = JSONArray()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            if (!item.optString("name").equals(cleanName, ignoreCase = true)) filtered.put(item)
        }
        val entry = JSONObject().put("name", cleanName)
        if (x in 0..1000 && y in 0..1000) {
            entry.put("x", x).put("y", y)
        }
        if (note.isNotBlank()) entry.put("note", note.trim().take(160))
        filtered.put(entry)
        // Keep last 40 entries per app so payloads stay fast and tiny.
        val trimmed = JSONArray()
        val start = (filtered.length() - 40).coerceAtLeast(0)
        for (i in start until filtered.length()) trimmed.put(filtered.get(i))
        prefs(context).edit().putString(cleanPkg, trimmed.toString()).apply()
    }

    fun deleteSpot(context: Context, appPackage: String, name: String): Boolean {
        val cleanPkg = appPackage.ifBlank { "global" }
        val cleanName = name.trim()
        val arr = loadArray(context, cleanPkg)
        val kept = JSONArray()
        var removed = false
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            if (item.optString("name").equals(cleanName, ignoreCase = true)) removed = true
            else kept.put(item)
        }
        if (removed) prefs(context).edit().putString(cleanPkg, kept.toString()).apply()
        return removed
    }

    fun loadArray(context: Context, appPackage: String): JSONArray {
        val raw = prefs(context).getString(appPackage.ifBlank { "global" }, null) ?: return JSONArray()
        return runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
    }
}
