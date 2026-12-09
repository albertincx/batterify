package com.example.appsapp

import android.content.Context
import androidx.documentfile.provider.DocumentFile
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
            when (value) {
                is String -> filtersObj.put(key, value)
                is Boolean -> filtersObj.put(key, value)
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
                    val value = filtersObj.get(key)
                    when (value) {
                        is Boolean -> filterEditor.putBoolean(key, value)
                        else -> filterEditor.putString(key, value.toString())
                    }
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

    private fun getAutoBackupFiles(context: Context): List<java.io.File> {
        val files = mutableListOf<java.io.File>()
        try {
            val downloadsDir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
            if (downloadsDir != null && (downloadsDir.exists() || downloadsDir.mkdirs())) {
                files.add(java.io.File(downloadsDir, "batterify_auto_backup.json"))
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        try {
            val documentsDir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOCUMENTS)
            if (documentsDir != null && (documentsDir.exists() || documentsDir.mkdirs())) {
                files.add(java.io.File(documentsDir, "batterify_auto_backup.json"))
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        try {
            val extFilesDir = context.getExternalFilesDir(null)
            if (extFilesDir != null && (extFilesDir.exists() || extFilesDir.mkdirs())) {
                files.add(java.io.File(extFilesDir, "batterify_auto_backup.json"))
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return files
    }

    fun getPersistedUri(context: Context): android.net.Uri? {
        val prefs = context.getSharedPreferences("batterify_prefs", Context.MODE_PRIVATE)
        val uriStr = prefs.getString("saf_backup_uri", null) ?: return null
        return try {
            android.net.Uri.parse(uriStr)
        } catch (e: Exception) {
            null
        }
    }

    fun savePersistedUri(context: Context, uri: android.net.Uri) {
        try {
            context.contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            val prefs = context.getSharedPreferences("batterify_prefs", Context.MODE_PRIVATE)
            prefs.edit().putString("saf_backup_uri", uri.toString()).apply()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun saveAppListsToJsonFile(context: Context, listsJsonString: String) {
        val fileName = "batterify_app_lists.json"

        // 0. Try SAF persisted folder URI first (survives app uninstall!)
        val safUri = getPersistedUri(context)
        if (safUri != null) {
            try {
                val pickedDir = androidx.documentfile.provider.DocumentFile.fromTreeUri(context, safUri)
                val existingFile = pickedDir?.findFile(fileName) ?: pickedDir?.createFile("application/json", fileName)
                existingFile?.uri?.let { uri ->
                    context.contentResolver.openOutputStream(uri, "rwt")?.use { out ->
                        out.write(listsJsonString.toByteArray(Charsets.UTF_8))
                        android.util.Log.d("BackupHelper", "Successfully saved app lists to SAF folder: $uri")
                        return
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            try {
                val resolver = context.contentResolver
                val contentUri = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI
                val projection = arrayOf(android.provider.MediaStore.MediaColumns._ID)
                val selection = "${android.provider.MediaStore.MediaColumns.DISPLAY_NAME} = ?"
                val selectionArgs = arrayOf(fileName)

                var existingUri: android.net.Uri? = null
                resolver.query(contentUri, projection, selection, selectionArgs, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val id = cursor.getLong(cursor.getColumnIndexOrThrow(android.provider.MediaStore.MediaColumns._ID))
                        existingUri = android.content.ContentUris.withAppendedId(contentUri, id)
                    }
                }

                val uri = existingUri ?: run {
                    val values = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                        put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/json")
                        put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS)
                    }
                    resolver.insert(contentUri, values)
                }

                uri?.let {
                    resolver.openOutputStream(it, "rwt")?.use { outStream ->
                        outStream.write(listsJsonString.toByteArray(Charsets.UTF_8))
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        val targetFiles = listOf(
            java.io.File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), fileName),
            java.io.File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOCUMENTS), fileName),
            java.io.File(context.getExternalFilesDir(null), fileName)
        )
        targetFiles.forEach { file ->
            try {
                if (file.parentFile?.exists() == true || file.parentFile?.mkdirs() == true) {
                    file.writeText(listsJsonString, Charsets.UTF_8)
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun autoSaveBackup(context: Context) {
        try {
            val json = createBackupJson(context)

            // 1. MediaStore API (Android 10+ / API 29+) -> Public Downloads folder
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                try {
                    val resolver = context.contentResolver
                    val contentUri = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI
                    val projection = arrayOf(android.provider.MediaStore.MediaColumns._ID)
                    val selection = "${android.provider.MediaStore.MediaColumns.DISPLAY_NAME} = ?"
                    val selectionArgs = arrayOf("batterify_auto_backup.json")

                    var existingUri: android.net.Uri? = null
                    resolver.query(contentUri, projection, selection, selectionArgs, null)?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val id = cursor.getLong(cursor.getColumnIndexOrThrow(android.provider.MediaStore.MediaColumns._ID))
                            existingUri = android.content.ContentUris.withAppendedId(contentUri, id)
                        }
                    }

                    val uri = existingUri ?: run {
                        val values = android.content.ContentValues().apply {
                            put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, "batterify_auto_backup.json")
                            put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/json")
                            put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS)
                        }
                        resolver.insert(contentUri, values)
                    }

                    uri?.let {
                        resolver.openOutputStream(it, "rwt")?.use { outStream ->
                            outStream.write(json.toByteArray(Charsets.UTF_8))
                        }
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }

            // 2. Direct File writing to Downloads & Documents & ExternalFilesDir
            val targetFiles = getAutoBackupFiles(context)
            targetFiles.forEach { file ->
                try {
                    file.writeText(json, Charsets.UTF_8)
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun autoRestoreIfNeeded(context: Context): Boolean {
        val prefs = context.getSharedPreferences("batterify_prefs", Context.MODE_PRIVATE)
        val appListsStr = prefs.getString("custom_app_lists", null)
        if (!appListsStr.isNullOrEmpty() && appListsStr != "[]") {
            return false
        }

        // 0. Try SAF persisted folder URI first
        val safUri = getPersistedUri(context)
        if (safUri != null) {
            try {
                val pickedDir = androidx.documentfile.provider.DocumentFile.fromTreeUri(context, safUri)
                val targetFile = pickedDir?.findFile("batterify_app_lists.json") ?: pickedDir?.findFile("batterify_auto_backup.json")
                targetFile?.uri?.let { uri ->
                    val fileName = targetFile.name ?: ""
                    context.contentResolver.openInputStream(uri)?.use { inStream ->
                        val content = inStream.bufferedReader(Charsets.UTF_8).readText()
                        if (content.isNotEmpty()) {
                            if (fileName == "batterify_app_lists.json") {
                                prefs.edit().putString("custom_app_lists", content).commit()
                                android.util.Log.d("BackupHelper", "Restored app lists from SAF folder")
                                return true
                            } else if (restoreBackupJson(context, content)) {
                                android.util.Log.d("BackupHelper", "Restored backup from SAF folder")
                                return true
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        // 1. Direct File Reading from Candidate Directories
        val fileNames = listOf("batterify_app_lists.json", "batterify_auto_backup.json")
        val dirs = listOf(
            android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS),
            android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOCUMENTS),
            java.io.File("/sdcard/Download"),
            java.io.File("/sdcard/Documents"),
            java.io.File("/sdcard"),
            context.getExternalFilesDir(null)
        )

        for (fileName in fileNames) {
            for (dir in dirs) {
                if (dir != null && dir.exists()) {
                    val file = java.io.File(dir, fileName)
                    if (file.exists() && file.length() > 0) {
                        try {
                            val content = file.readText(Charsets.UTF_8)
                            if (content.isNotEmpty()) {
                                if (fileName == "batterify_app_lists.json") {
                                    prefs.edit().putString("custom_app_lists", content).commit()
                                    android.util.Log.d("BackupHelper", "Successfully auto-restored $fileName from ${file.absolutePath}")
                                    return true
                                } else if (restoreBackupJson(context, content)) {
                                    android.util.Log.d("BackupHelper", "Successfully auto-restored $fileName from ${file.absolutePath}")
                                    return true
                                }
                            }
                        } catch (e: Exception) {
                            e.printStackTrace()
                        }
                    }
                }
            }
        }

        // 2. MediaStore API (Android 10+)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            try {
                val resolver = context.contentResolver
                val contentUri = android.provider.MediaStore.Files.getContentUri("external")
                val projection = arrayOf(android.provider.MediaStore.MediaColumns._ID, android.provider.MediaStore.MediaColumns.DISPLAY_NAME)

                resolver.query(contentUri, projection, null, null, null)?.use { cursor ->
                    val idColumn = cursor.getColumnIndexOrThrow(android.provider.MediaStore.MediaColumns._ID)
                    val nameColumn = cursor.getColumnIndexOrThrow(android.provider.MediaStore.MediaColumns.DISPLAY_NAME)

                    while (cursor.moveToNext()) {
                        val name = cursor.getString(nameColumn)
                        if (name == "batterify_app_lists.json" || name == "batterify_auto_backup.json") {
                            val id = cursor.getLong(idColumn)
                            val uri = android.content.ContentUris.withAppendedId(contentUri, id)
                            resolver.openInputStream(uri)?.use { inStream ->
                                val content = inStream.bufferedReader(Charsets.UTF_8).readText()
                                if (content.isNotEmpty()) {
                                    if (name == "batterify_app_lists.json") {
                                        prefs.edit().putString("custom_app_lists", content).commit()
                                        android.util.Log.d("BackupHelper", "Successfully auto-restored $name via MediaStore")
                                        return true
                                    } else if (restoreBackupJson(context, content)) {
                                        android.util.Log.d("BackupHelper", "Successfully auto-restored $name via MediaStore")
                                        return true
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        return false
    }
}
