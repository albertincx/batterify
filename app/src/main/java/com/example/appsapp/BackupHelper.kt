package com.example.appsapp

import android.content.Context
import androidx.documentfile.provider.DocumentFile
import org.json.JSONArray
import org.json.JSONObject

object BackupHelper {
    private const val MAX_BACKUP_BYTES = 512 * 1024
    private const val MAX_LIST_FIELD_LENGTH = 128
    private val PACKAGE_NAME_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$")
    private val VALID_THEME_MODES = setOf(-1, 1, 2)

    fun isValidPackageName(packageName: String): Boolean {
        return packageName.length <= 255 && PACKAGE_NAME_REGEX.matches(packageName)
    }

    fun validateAndSanitizeAppListsJson(jsonString: String, allowEmpty: Boolean = true): String? {
        if (jsonString.isBlank() || jsonString.length > MAX_BACKUP_BYTES) return null
        return try {
            val rawArray = JSONArray(jsonString)
            val sanitized = JSONArray()
            for (i in 0 until rawArray.length()) {
                val obj = rawArray.getJSONObject(i)
                val id = obj.getString("id").trim()
                val name = obj.getString("name").trim()
                if (id.isEmpty() || id.length > MAX_LIST_FIELD_LENGTH) return null
                if (name.isEmpty() || name.length > MAX_LIST_FIELD_LENGTH) return null

                val pkgArray = obj.getJSONArray("packages")
                val cleanPkgs = JSONArray()
                val seen = mutableSetOf<String>()
                for (j in 0 until pkgArray.length()) {
                    val pkg = pkgArray.getString(j)
                    if (isValidPackageName(pkg) && seen.add(pkg)) {
                        cleanPkgs.put(pkg)
                    }
                }
                sanitized.put(
                    JSONObject().apply {
                        put("id", id)
                        put("name", name)
                        put("packages", cleanPkgs)
                    }
                )
            }
            if (!allowEmpty && sanitized.length() == 0) return null
            sanitized.toString()
        } catch (_: Exception) {
            null
        }
    }

    fun createBackupJson(context: Context): String {
        val root = JSONObject()

        // 1. Batterify prefs (hidden packages & hidden marked packages)
        val batterifyPrefs = context.getSharedPreferences("batterify_prefs", Context.MODE_PRIVATE)
        val hiddenPackages = RunningPackageHelper.getHiddenPackages(context)
        val hiddenMarked = RunningPackageHelper.getHiddenMarkedPackages(context)
        val showClosedHidden = batterifyPrefs.getBoolean("show_closed_hidden", false)
        val showInAppListsButton = batterifyPrefs.getBoolean("show_in_app_lists_button", true)
        val appListsStr = batterifyPrefs.getString("custom_app_lists", null)

        val batterifyObj = JSONObject().apply {
            put("hidden_packages", JSONArray(hiddenPackages.sorted()))
            put("hidden_marked_packages", JSONArray(hiddenMarked.sorted()))
            put("show_closed_hidden", showClosedHidden)
            put("show_in_app_lists_button", showInAppListsButton)
            if (appListsStr != null) {
                put("custom_app_lists", JSONArray(appListsStr))
            }
        }
        root.put("batterify_prefs", batterifyObj)

        // 2. Settings
        val settingsPrefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val settingsObj = JSONObject().apply {
            put("turn_off_screen", settingsPrefs.getBoolean("turn_off_screen", false))
            put("use_shizuku", settingsPrefs.getBoolean("use_shizuku", false))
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

        return root.toString(2)
    }

    fun restoreBackupJson(context: Context, jsonString: String): Boolean {
        if (jsonString.isBlank() || jsonString.length > MAX_BACKUP_BYTES) return false
        return try {
            val root = JSONObject(jsonString)
            if (!root.has("batterify_prefs") && !root.has("settings") && !root.has("tab_filters")) {
                return false
            }

            // Phase 1: Parse and validate everything in memory before mutating any SharedPreferences
            var parsedHiddenPackages: Set<String>? = null
            var parsedMarkedPackages: Set<String>? = null
            var parsedShowClosedHidden: Boolean? = null
            var parsedShowInAppListsButton: Boolean? = null
            var parsedAppListsJson: String? = null

            if (root.has("batterify_prefs")) {
                val batterifyObj = root.getJSONObject("batterify_prefs")

                val hiddenArray = batterifyObj.optJSONArray("hidden_packages")
                if (hiddenArray != null) {
                    val hiddenSet = mutableSetOf<String>()
                    for (i in 0 until hiddenArray.length()) {
                        val pkg = hiddenArray.getString(i)
                        if (isValidPackageName(pkg)) hiddenSet.add(pkg)
                    }
                    parsedHiddenPackages = hiddenSet
                }

                val markedArray = batterifyObj.optJSONArray("hidden_marked_packages")
                if (markedArray != null) {
                    val markedSet = mutableSetOf<String>()
                    for (i in 0 until markedArray.length()) {
                        val pkg = markedArray.getString(i)
                        if (isValidPackageName(pkg)) markedSet.add(pkg)
                    }
                    parsedMarkedPackages = markedSet
                }

                if (batterifyObj.has("show_closed_hidden")) {
                    parsedShowClosedHidden = batterifyObj.getBoolean("show_closed_hidden")
                }
                if (batterifyObj.has("show_in_app_lists_button")) {
                    parsedShowInAppListsButton = batterifyObj.getBoolean("show_in_app_lists_button")
                }
                if (batterifyObj.has("custom_app_lists")) {
                    val appListsArray = batterifyObj.getJSONArray("custom_app_lists")
                    parsedAppListsJson = validateAndSanitizeAppListsJson(appListsArray.toString(), allowEmpty = true)
                        ?: return false
                }
            }

            var parsedTurnOffScreen: Boolean? = null
            var parsedUseShizuku: Boolean? = null
            var parsedThemeMode: Int? = null
            var parsedLastActionTime: Int? = null
            var parsedReturnTime: Int? = null
            var parsedNextTime: Int? = null

            if (root.has("settings")) {
                val settingsObj = root.getJSONObject("settings")
                if (settingsObj.has("turn_off_screen")) parsedTurnOffScreen = settingsObj.getBoolean("turn_off_screen")
                if (settingsObj.has("use_shizuku")) parsedUseShizuku = settingsObj.getBoolean("use_shizuku")
                if (settingsObj.has("theme_mode")) {
                    val mode = settingsObj.getInt("theme_mode")
                    if (mode in VALID_THEME_MODES) parsedThemeMode = mode
                }
                if (settingsObj.has("last_action_time")) {
                    parsedLastActionTime = settingsObj.getInt("last_action_time").coerceIn(50, 10000)
                }
                if (settingsObj.has("return_time")) {
                    parsedReturnTime = settingsObj.getInt("return_time").coerceIn(50, 10000)
                }
                if (settingsObj.has("next_time")) {
                    parsedNextTime = settingsObj.getInt("next_time").coerceIn(50, 10000)
                }
            }

            val parsedFilters = mutableMapOf<String, Any>()
            var hasTabFilters = false
            if (root.has("tab_filters")) {
                hasTabFilters = true
                val filtersObj = root.getJSONObject("tab_filters")
                filtersObj.keys().forEach { key ->
                    val value = filtersObj.get(key)
                    when (value) {
                        is Boolean -> parsedFilters[key] = value
                        is String -> parsedFilters[key] = value
                    }
                }
            }

            // Phase 2: Apply validated changes atomically per preference file
            if (root.has("batterify_prefs")) {
                val bEdit = context.getSharedPreferences("batterify_prefs", Context.MODE_PRIVATE).edit()
                parsedHiddenPackages?.let { bEdit.putStringSet("hidden_packages", it) }
                parsedMarkedPackages?.let { bEdit.putStringSet("hidden_marked_packages", it) }
                parsedShowClosedHidden?.let { bEdit.putBoolean("show_closed_hidden", it) }
                parsedShowInAppListsButton?.let { bEdit.putBoolean("show_in_app_lists_button", it) }
                parsedAppListsJson?.let { bEdit.putString("custom_app_lists", it) }
                bEdit.apply()
            }

            if (root.has("settings")) {
                val settingsEditor = context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
                parsedTurnOffScreen?.let { settingsEditor.putBoolean("turn_off_screen", it) }
                parsedUseShizuku?.let { settingsEditor.putBoolean("use_shizuku", it) }
                parsedThemeMode?.let { settingsEditor.putInt("theme_mode", it) }
                parsedLastActionTime?.let { settingsEditor.putInt("last_action_time", it) }
                parsedReturnTime?.let { settingsEditor.putInt("return_time", it) }
                parsedNextTime?.let { settingsEditor.putInt("next_time", it) }
                settingsEditor.apply()
            }

            if (hasTabFilters) {
                val filterEditor = context.getSharedPreferences("tab_filters", Context.MODE_PRIVATE).edit()
                parsedFilters.forEach { (key, value) ->
                    when (value) {
                        is Boolean -> filterEditor.putBoolean(key, value)
                        is String -> filterEditor.putString(key, value)
                    }
                }
                filterEditor.apply()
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

        // Only auto-restore from trusted, user-authorized (SAF) or app-private storage.
        // Public shared directories (/sdcard/Download, MediaStore) are not trusted for silent auto-restore
        // and must be imported explicitly by the user via the file picker.

        // 0. Try SAF persisted folder URI first
        val safUri = getPersistedUri(context)
        if (safUri != null) {
            try {
                val pickedDir = DocumentFile.fromTreeUri(context, safUri)
                val targetFile = pickedDir?.findFile("batterify_app_lists.json")
                    ?: pickedDir?.findFile("batterify_auto_backup.json")
                targetFile?.uri?.let { uri ->
                    val fileName = targetFile.name ?: ""
                    context.contentResolver.openInputStream(uri)?.use { inStream ->
                        val content = inStream.bufferedReader(Charsets.UTF_8).readText()
                        if (applyValidatedRestore(context, prefs, fileName, content)) {
                            android.util.Log.d("BackupHelper", "Restored $fileName from SAF folder")
                            return true
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        // 1. App-private external files directory
        val appPrivateDir = context.getExternalFilesDir(null)
        if (appPrivateDir != null && appPrivateDir.exists()) {
            val fileNames = listOf("batterify_app_lists.json", "batterify_auto_backup.json")
            for (fileName in fileNames) {
                val file = java.io.File(appPrivateDir, fileName)
                if (file.exists() && file.length() in 1..MAX_BACKUP_BYTES) {
                    try {
                        val content = file.readText(Charsets.UTF_8)
                        if (applyValidatedRestore(context, prefs, fileName, content)) {
                            android.util.Log.d("BackupHelper", "Successfully auto-restored $fileName from app storage")
                            return true
                        }
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }
            }
        }

        return false
    }

    private fun applyValidatedRestore(
        context: Context,
        prefs: android.content.SharedPreferences,
        fileName: String,
        content: String
    ): Boolean {
        if (content.isBlank() || content.length > MAX_BACKUP_BYTES) return false
        return if (fileName == "batterify_app_lists.json") {
            val sanitized = validateAndSanitizeAppListsJson(content, allowEmpty = false) ?: return false
            prefs.edit().putString("custom_app_lists", sanitized).commit()
            true
        } else {
            restoreBackupJson(context, content)
        }
    }
}
