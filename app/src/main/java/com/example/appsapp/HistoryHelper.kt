package com.example.appsapp

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class HistoryItem(
    val appName: String,
    val packageName: String,
    val timestamp: Long,
    val stopCount: Int = 1
)

object HistoryHelper {
    private const val PREFS_NAME = "history_prefs"
    private const val KEY_HISTORY = "history_list"
    private const val KEY_STOP_COUNTS = "stop_counts"
    private const val MAX_HISTORY = 50
    private const val DEDUPE_WINDOW_MS = 2000L
    private val lock = Any()

    fun addHistory(context: Context, appName: String, packageName: String) {
        synchronized(lock) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val history = getHistoryUnlocked(context).toMutableList()
            val now = System.currentTimeMillis()

            // Deduplicate rapid duplicate notifications for the same package
            val existing = history.find { it.packageName == packageName }
            if (existing != null && (now - existing.timestamp) < DEDUPE_WINDOW_MS) {
                return
            }

            val counts = getStopCountsMap(context).toMutableMap()
            val newCount = (counts[packageName] ?: existing?.stopCount ?: 0) + 1
            counts[packageName] = newCount

            // Remove existing if same package
            history.removeAll { it.packageName == packageName }
            history.add(0, HistoryItem(appName, packageName, now, newCount))

            if (history.size > MAX_HISTORY) {
                history.removeAt(history.size - 1)
            }

            saveHistoryAndCounts(prefs, history, counts)
        }
    }

    fun getHistory(context: Context): List<HistoryItem> {
        return synchronized(lock) {
            getHistoryUnlocked(context)
        }
    }

    private fun getHistoryUnlocked(context: Context): List<HistoryItem> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val jsonString = prefs.getString(KEY_HISTORY, "[]") ?: "[]"
        val counts = getStopCountsMap(context)
        val history = mutableListOf<HistoryItem>()
        try {
            val jsonArray = JSONArray(jsonString)
            for (i in 0 until jsonArray.length()) {
                val jsonObject = jsonArray.getJSONObject(i)
                val pkg = jsonObject.getString("packageName")
                val storedCount = jsonObject.optInt("stopCount", 1)
                val totalCount = maxOf(storedCount, counts[pkg] ?: 1)
                history.add(
                    HistoryItem(
                        appName = jsonObject.getString("appName"),
                        packageName = pkg,
                        timestamp = jsonObject.getLong("timestamp"),
                        stopCount = totalCount
                    )
                )
            }
        } catch (_: Exception) {
        }
        return history
    }

    fun getTopStoppedApps(context: Context, limit: Int = 5): List<HistoryItem> {
        return getHistory(context)
            .filter { it.stopCount >= 2 }
            .sortedWith(
                compareByDescending<HistoryItem> { it.stopCount }
                    .thenByDescending { it.timestamp }
            )
            .take(limit)
    }

    fun removeHistoryItem(context: Context, packageName: String) {
        synchronized(lock) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val history = getHistoryUnlocked(context).toMutableList()
            history.removeAll { it.packageName == packageName }
            val counts = getStopCountsMap(context).toMutableMap()
            counts.remove(packageName)
            saveHistoryAndCounts(prefs, history, counts)
        }
    }

    fun clearHistory(context: Context) {
        synchronized(lock) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit()
                .remove(KEY_HISTORY)
                .remove(KEY_STOP_COUNTS)
                .apply()
        }
    }

    private fun getStopCountsMap(context: Context): Map<String, Int> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val jsonString = prefs.getString(KEY_STOP_COUNTS, "{}") ?: "{}"
        val result = mutableMapOf<String, Int>()
        try {
            val obj = JSONObject(jsonString)
            obj.keys().forEach { key ->
                val count = obj.optInt(key, 0)
                if (count > 0) {
                    result[key] = count
                }
            }
        } catch (_: Exception) {
        }
        return result
    }

    private fun saveHistoryAndCounts(
        prefs: android.content.SharedPreferences,
        history: List<HistoryItem>,
        counts: Map<String, Int>
    ) {
        val jsonArray = JSONArray()
        history.forEach {
            val jsonObject = JSONObject()
            jsonObject.put("appName", it.appName)
            jsonObject.put("packageName", it.packageName)
            jsonObject.put("timestamp", it.timestamp)
            jsonObject.put("stopCount", it.stopCount)
            jsonArray.put(jsonObject)
        }

        val countsObj = JSONObject()
        counts.forEach { (pkg, count) ->
            if (count > 0) {
                countsObj.put(pkg, count)
            }
        }

        prefs.edit()
            .putString(KEY_HISTORY, jsonArray.toString())
            .putString(KEY_STOP_COUNTS, countsObj.toString())
            .apply()
    }
}
