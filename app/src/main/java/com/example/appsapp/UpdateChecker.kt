package com.example.appsapp

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object UpdateChecker {
    private const val PREFS_NAME = "batterify_prefs"
    private const val KEY_LAST_CHECK = "last_update_check_time"
    private const val CHECK_INTERVAL_MS = 24 * 60 * 60 * 1000L
    private const val RELEASES_API_URL = "https://api.github.com/repos/albertincx/batterify/releases/latest"
    private const val RELEASES_PAGE_URL = "https://github.com/albertincx/batterify/releases"

    fun checkForUpdatesIfNeeded(activity: AppCompatActivity) {
        val prefs = activity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val lastCheck = prefs.getLong(KEY_LAST_CHECK, 0L)
        if (now - lastCheck < CHECK_INTERVAL_MS) return

        activity.lifecycleScope.launch(Dispatchers.IO) {
            try {
                val release = fetchLatestRelease() ?: return@launch
                prefs.edit().putLong(KEY_LAST_CHECK, System.currentTimeMillis()).apply()

                val remoteVersion = release.tagName.removePrefix("v").removePrefix("V")
                if (isNewerVersion(remoteVersion, BuildConfig.VERSION_NAME)) {
                    withContext(Dispatchers.Main) {
                        if (!activity.isFinishing && !activity.isDestroyed) {
                            showUpdateDialog(activity, release)
                        }
                    }
                }
            } catch (_: Exception) {
                // Ignore network errors silently during background check
            }
        }
    }

    fun checkForUpdatesManually(activity: AppCompatActivity, onFinished: () -> Unit = {}) {
        val prefs = activity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        activity.lifecycleScope.launch(Dispatchers.IO) {
            try {
                val release = fetchLatestRelease()
                if (release == null) {
                    withContext(Dispatchers.Main) {
                        if (!activity.isFinishing && !activity.isDestroyed) {
                            Toast.makeText(activity, R.string.update_check_failed, Toast.LENGTH_SHORT).show()
                        }
                    }
                    return@launch
                }

                prefs.edit().putLong(KEY_LAST_CHECK, System.currentTimeMillis()).apply()
                val remoteVersion = release.tagName.removePrefix("v").removePrefix("V")
                withContext(Dispatchers.Main) {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        if (isNewerVersion(remoteVersion, BuildConfig.VERSION_NAME)) {
                            showUpdateDialog(activity, release)
                        } else {
                            Toast.makeText(
                                activity,
                                activity.getString(R.string.update_up_to_date, BuildConfig.VERSION_NAME),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        Toast.makeText(activity, R.string.update_check_failed, Toast.LENGTH_SHORT).show()
                    }
                }
            } finally {
                withContext(Dispatchers.Main) {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        onFinished()
                    }
                }
            }
        }
    }

    private data class ReleaseInfo(
        val tagName: String,
        val htmlUrl: String
    )

    private fun fetchLatestRelease(): ReleaseInfo? {
        val connection = (URL(RELEASES_API_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "Batterify-Android")
        }
        return try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val tagName = json.optString("tag_name", "").trim()
            if (tagName.isEmpty()) return null
            val htmlUrl = json.optString("html_url", RELEASES_PAGE_URL).ifBlank { RELEASES_PAGE_URL }
            ReleaseInfo(tagName, htmlUrl)
        } finally {
            connection.disconnect()
        }
    }

    internal fun isNewerVersion(remote: String, current: String): Boolean {
        val remoteParts = remote.split(".").map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val currentParts = current.split(".").map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val maxLen = maxOf(remoteParts.size, currentParts.size)
        for (i in 0 until maxLen) {
            val r = remoteParts.getOrElse(i) { 0 }
            val c = currentParts.getOrElse(i) { 0 }
            if (r != c) return r > c
        }
        return false
    }

    private fun showUpdateDialog(activity: AppCompatActivity, release: ReleaseInfo) {
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.update_available_title)
            .setMessage(
                activity.getString(
                    R.string.update_available_message,
                    release.tagName,
                    BuildConfig.VERSION_NAME
                )
            )
            .setPositiveButton(R.string.update_download) { _, _ ->
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(release.htmlUrl))
                activity.startActivity(intent)
            }
            .setNegativeButton(R.string.update_later, null)
            .show()
    }
}
