package com.example.appsapp

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object BackupHelper {

    fun createBackupJson(context: Context): String {
        val root = JSONObject()

        // 1. Batterify prefs (hidden packages & hidden marked packages)
        val batterifyPrefs = context.getSharedPreferences("batterify_prefs", Context.MODE_PRIVATE)
        val hiddenPackages = batterifyPrefs.getStringSet("hidden_packages", emptySet()) ?: emptySet()
        val hiddenMarked = batterifyPrefs.getStringSet("hidden_marked_packages", emptySet()) ?: emptySet()
        val showClosedHidden = batterifyPrefs.getBoolean("show_closed_hidden", false)
        val appListsStr = batterifyPrefs.getString("custom_app_lists", null)

        val batterifyObj = JSONObject().apply {
            put("hidden_packages", JSONArray(hiddenPackages))
            put("hidden_marked_packages", JSONArray(hiddenMarked))
            put("show_closed_hidden", showClosedHidden)
            if (appListsStr != null) {
                put("custom_app_lists", JSONArray(appListsStr))
            }
        }
        root.put("batterify_prefs", batterifyObj)

        // 2. Settings
        val settingsPrefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val settingsObj = JSONObject().apply {
            put("turn_off_screen", settingsPrefs.getBoolean("turn_off_screen", false))
            put("theme_mode", settingsPrefs.getInt("theme_mode", -1))
            put("last_action_time", settingsPrefs.getInt("last_action_time", 500))
            put("return_time", settingsPrefs.getInt("return_time", 300))
            put("next_time", settingsPrefs.getInt("next_time", 400))
        }
        root.put("settings", settingsObj)

        // 3. Tab filters
        val filterPrefs = context.getSharedPreferences("tab_filters", Context.MODE_PRIVATE)
        val filtersObj = JSONObject()
        filterPrefs.all.forEach { (key, value) ->
            if (value is String) {
                filtersObj.put(key, value)
            }
        }
        root.put("tab_filters", filtersObj)

        // 4. History
        val historyPrefs = context.getSharedPreferences("history_prefs", Context.MODE_PRIVATE)
        val historyStr = historyPrefs.getString("history_list", "[]") ?: "[]"
        root.put("history_list", JSONArray(historyStr))

        return root.toString(2)
    }

    fun restoreBackupJson(context: Context, jsonString: String): Boolean {
        return try {
            val root = JSONObject(jsonString)

            // 1. Batterify prefs
            if (root.has("batterify_prefs")) {
                val batterifyObj = root.getJSONObject("batterify_prefs")
                val hiddenArray = batterifyObj.optJSONArray("hidden_packages")
                val hiddenSet = mutableSetOf<String>()
                if (hiddenArray != null) {
                    for (i in 0 until hiddenArray.length()) {
                        hiddenSet.add(hiddenArray.getString(i))
                    }
                }

                val markedArray = batterifyObj.optJSONArray("hidden_marked_packages")
                val markedSet = mutableSetOf<String>()
                if (markedArray != null) {
                    for (i in 0 until markedArray.length()) {
                        markedSet.add(markedArray.getString(i))
                    }
                }

                val bEdit = context.getSharedPreferences("batterify_prefs", Context.MODE_PRIVATE).edit()
                bEdit.putStringSet("hidden_packages", hiddenSet)
                bEdit.putStringSet("hidden_marked_packages", markedSet)
                if (batterifyObj.has("show_closed_hidden")) {
                    bEdit.putBoolean("show_closed_hidden", batterifyObj.getBoolean("show_closed_hidden"))
                }
                if (batterifyObj.has("custom_app_lists")) {
                    val appListsArray = batterifyObj.getJSONArray("custom_app_lists")
                    bEdit.putString("custom_app_lists", appListsArray.toString())
                }
                bEdit.apply()
            }

            // 2. Settings
            if (root.has("settings")) {
                val settingsObj = root.getJSONObject("settings")
                val settingsEditor = context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
                if (settingsObj.has("turn_off_screen")) settingsEditor.putBoolean("turn_off_screen", settingsObj.getBoolean("turn_off_screen"))
                if (settingsObj.has("theme_mode")) settingsEditor.putInt("theme_mode", settingsObj.getInt("theme_mode"))
                if (settingsObj.has("last_action_time")) settingsEditor.putInt("last_action_time", settingsObj.getInt("last_action_time"))
                if (settingsObj.has("return_time")) settingsEditor.putInt("return_time", settingsObj.getInt("return_time"))
                if (settingsObj.has("next_time")) settingsEditor.putInt("next_time", settingsObj.getInt("next_time"))
                settingsEditor.apply()
            }

            // 3. Tab filters
            if (root.has("tab_filters")) {
                val filtersObj = root.getJSONObject("tab_filters")
                val filterEditor = context.getSharedPreferences("tab_filters", Context.MODE_PRIVATE).edit()
                filtersObj.keys().forEach { key ->
                    filterEditor.putString(key, filtersObj.getString(key))
                }
                filterEditor.apply()
            }

            // 4. History
            if (root.has("history_list")) {
                val historyArray = root.getJSONArray("history_list")
                context.getSharedPreferences("history_prefs", Context.MODE_PRIVATE)
                    .edit()
                    .putString("history_list", historyArray.toString())
                    .apply()
            }

            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }
}
