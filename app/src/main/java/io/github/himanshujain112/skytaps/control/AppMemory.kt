package io.github.himanshujain112.skytaps.control

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Persistent on-device memory per app package name (saved spots, notes, and learned error lessons).
 * Survives app restarts and can be exported/imported as JSON via Settings. */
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
        if (note.isNotBlank()) entry.put("note", note.trim().take(180))
        filtered.put(entry)
        trimAndSave(context, cleanPkg, filtered)
    }

    /** Automatically record a short lesson from a failed or recovered action so the agent avoids repeating it. */
    fun recordLesson(context: Context, appPackage: String, lesson: String) {
        val clean = lesson.trim().take(160)
        if (clean.isBlank()) return
        val cleanPkg = appPackage.ifBlank { "global" }
        val arr = loadArray(context, cleanPkg)
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            if (item.optString("type") == "lesson" && item.optString("note") == clean) return
        }
        val entry = JSONObject()
            .put("name", "lesson_${arr.length() + 1}")
            .put("type", "lesson")
            .put("note", clean)
        arr.put(entry)
        trimAndSave(context, cleanPkg, arr)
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

    fun exportAllJson(context: Context): String {
        val root = JSONObject()
        val all = prefs(context).all
        for ((pkg, value) in all) {
            if (value is String) {
                runCatching { JSONArray(value) }.getOrNull()?.let { root.put(pkg, it) }
            }
        }
        return JSONObject()
            .put("format", "skytaps-memory-v1")
            .put("apps", root)
            .toString(2)
    }

    /** Merge imported JSON memory into existing device memory. Returns count of apps merged. */
    fun importAllJson(context: Context, rawJson: String): Int {
        val cleaned = rawJson.trimStart('\uFEFF').trim()
        val jsonText = if (cleaned.startsWith("{")) cleaned else {
            val s = cleaned.indexOf('{')
            val e = cleaned.lastIndexOf('}')
            if (s >= 0 && e > s) cleaned.substring(s, e + 1) else return 0
        }
        val parsed = runCatching { JSONObject(jsonText) }.getOrNull() ?: return 0
        val apps = parsed.optJSONObject("apps") ?: parsed
        var mergedApps = 0
        val keys = apps.keys()
        while (keys.hasNext()) {
            val pkg = keys.next()
            val incoming = apps.optJSONArray(pkg) ?: continue
            val current = loadArray(context, pkg)
            val byName = LinkedHashMap<String, JSONObject>()
            for (i in 0 until current.length()) {
                val obj = current.optJSONObject(i) ?: continue
                val key = obj.optString("name").lowercase().ifBlank { "item_$i" }
                byName[key] = obj
            }
            for (i in 0 until incoming.length()) {
                val obj = incoming.optJSONObject(i) ?: continue
                val key = obj.optString("name").lowercase().ifBlank { "in_$i" }
                byName[key] = obj
            }
            val merged = JSONArray()
            byName.values.forEach { merged.put(it) }
            trimAndSave(context, pkg, merged)
            mergedApps++
        }
        return mergedApps
    }

    fun totalEntries(context: Context): Int {
        var total = 0
        for ((_, value) in prefs(context).all) {
            if (value is String) {
                total += runCatching { JSONArray(value).length() }.getOrDefault(0)
            }
        }
        return total
    }

    private fun trimAndSave(context: Context, pkg: String, arr: JSONArray) {
        val trimmed = JSONArray()
        val start = (arr.length() - 60).coerceAtLeast(0)
        for (i in start until arr.length()) trimmed.put(arr.get(i))
        prefs(context).edit().putString(pkg, trimmed.toString()).apply()
    }
}
