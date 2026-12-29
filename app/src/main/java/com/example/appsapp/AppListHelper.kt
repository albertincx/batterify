package com.example.appsapp

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class AppList(
    val id: String,
    var name: String,
    val packages: MutableSet<String> = mutableSetOf()
)

object AppListHelper {
    private const val PREFS_NAME = "batterify_prefs"
    private const val KEY_APP_LISTS = "custom_app_lists"

    fun getAppLists(context: Context): List<AppList> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        var jsonStr = prefs.getString(KEY_APP_LISTS, null)
        if (jsonStr.isNullOrEmpty() || jsonStr == "[]") {
            if (BackupHelper.autoRestoreIfNeeded(context)) {
                jsonStr = prefs.getString(KEY_APP_LISTS, null)
            }
        }
        if (jsonStr.isNullOrEmpty()) return emptyList()
        val result = mutableListOf<AppList>()
        try {
            val jsonArray = JSONArray(jsonStr)
            for (i in 0 until jsonArray.length()) {
                try {
                    val obj = jsonArray.getJSONObject(i)
                    val id = obj.getString("id").trim()
                    val name = obj.getString("name").trim()
                    if (id.isEmpty() || name.isEmpty()) continue
                    val pkgArray = obj.getJSONArray("packages")
                    val pkgSet = mutableSetOf<String>()
                    for (j in 0 until pkgArray.length()) {
                        val pkg = pkgArray.getString(j)
                        if (BackupHelper.isValidPackageName(pkg)) {
                            pkgSet.add(pkg)
                        }
                    }
                    result.add(AppList(id, name, pkgSet))
                } catch (entryError: Exception) {
                    entryError.printStackTrace()
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return result
    }

    fun saveAppLists(context: Context, lists: List<AppList>) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val jsonArray = JSONArray()
        lists.forEach { list ->
            val obj = JSONObject().apply {
                put("id", list.id)
                put("name", list.name)
                put("packages", JSONArray(list.packages.toList()))
            }
            jsonArray.put(obj)
        }
        val jsonStr = jsonArray.toString()
        prefs.edit().putString(KEY_APP_LISTS, jsonStr).apply()
        BackupHelper.saveAppListsToJsonFile(context, jsonStr)
        BackupHelper.autoSaveBackup(context)
        ShortcutHelper.refreshDynamicShortcuts(context)
    }

    fun setPackagesInList(context: Context, listId: String, packages: Set<String>) {
        val lists = getAppLists(context)
        val target = lists.find { it.id == listId } ?: return
        target.packages.clear()
        target.packages.addAll(packages)
        saveAppLists(context, lists)
    }

    fun createAppList(context: Context, name: String): AppList {
        val lists = getAppLists(context).toMutableList()
        val newList = AppList(
            id = "list_" + System.currentTimeMillis(),
            name = name,
            packages = mutableSetOf()
        )
        lists.add(newList)
        saveAppLists(context, lists)
        return newList
    }

    fun deleteAppList(context: Context, id: String) {
        val lists = getAppLists(context).filter { it.id != id }
        saveAppLists(context, lists)
    }

    fun renameAppList(context: Context, id: String, newName: String) {
        val lists = getAppLists(context)
        lists.find { it.id == id }?.name = newName
        saveAppLists(context, lists)
    }

    fun addPackageToList(context: Context, listId: String, packageName: String) {
        val lists = getAppLists(context)
        lists.find { it.id == listId }?.packages?.add(packageName)
        saveAppLists(context, lists)
    }

    fun removePackageFromList(context: Context, listId: String, packageName: String) {
        val lists = getAppLists(context)
        lists.find { it.id == listId }?.packages?.remove(packageName)
        saveAppLists(context, lists)
    }

    fun togglePackageInList(context: Context, listId: String, packageName: String) {
        val lists = getAppLists(context)
        val target = lists.find { it.id == listId } ?: return
        if (target.packages.contains(packageName)) {
            target.packages.remove(packageName)
        } else {
            target.packages.add(packageName)
        }
        saveAppLists(context, lists)
    }

    fun getActivePackagesInList(context: Context, listId: String): List<String> {
        val lists = getAppLists(context)
        val list = lists.find { it.id == listId } ?: return emptyList()
        return RunningPackageHelper.filterRunningPackages(context, list.packages)
    }
}
