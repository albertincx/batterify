package com.example.appsapp

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Base64
import android.util.Log
import android.widget.Toast
import java.security.MessageDigest
import java.security.SecureRandom

class QuickKillActivity : Activity() {

    companion object {
        private const val TAG = "QuickKillActivity"
        private const val AUTH_PREFS = "quick_kill_auth"
        private const val KEY_CALLER_TOKEN = "caller_token"
        private const val EXTRA_CALLER_TOKEN = "extra_caller_token"

        const val ACTION_KILL_ALL_ACTIVE = "dev.safiullin.batterify.ACTION_KILL_ALL_ACTIVE"
        const val ACTION_KILL_LIST = "dev.safiullin.batterify.ACTION_KILL_LIST"
        const val EXTRA_LIST_ID = "extra_list_id"

        @Synchronized
        private fun getOrCreateCallerToken(context: Context): String {
            val prefs = context.applicationContext.getSharedPreferences(AUTH_PREFS, Context.MODE_PRIVATE)
            val existing = prefs.getString(KEY_CALLER_TOKEN, null)
            if (!existing.isNullOrEmpty()) {
                return existing
            }
            val bytes = ByteArray(32)
            SecureRandom().nextBytes(bytes)
            val token = Base64.encodeToString(bytes, Base64.NO_WRAP or Base64.URL_SAFE)
            prefs.edit().putString(KEY_CALLER_TOKEN, token).apply()
            return token
        }

        private fun hasValidCallerToken(context: Context, intent: Intent?): Boolean {
            val provided = intent?.getStringExtra(EXTRA_CALLER_TOKEN) ?: return false
            val expected = getOrCreateCallerToken(context)
            return MessageDigest.isEqual(
                provided.toByteArray(Charsets.UTF_8),
                expected.toByteArray(Charsets.UTF_8)
            )
        }

        fun createKillAllIntent(context: Context): Intent {
            return Intent(context, QuickKillActivity::class.java).apply {
                action = ACTION_KILL_ALL_ACTIVE
                putExtra(EXTRA_CALLER_TOKEN, getOrCreateCallerToken(context))
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        }

        fun createKillListIntent(context: Context, listId: String): Intent {
            return Intent(context, QuickKillActivity::class.java).apply {
                action = ACTION_KILL_LIST
                putExtra(EXTRA_LIST_ID, listId)
                putExtra(EXTRA_CALLER_TOKEN, getOrCreateCallerToken(context))
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (!hasValidCallerToken(this, intent)) {
            Log.w(TAG, "Rejected unauthorized QuickKillActivity intent: action=${intent?.action}")
            finish()
            return
        }

        when (intent?.action) {
            ACTION_KILL_LIST -> {
                val listId = intent.getStringExtra(EXTRA_LIST_ID)
                val appList = listId?.let { id ->
                    AppListHelper.getAppLists(this).find { it.id == id }
                }
                if (appList == null) {
                    Toast.makeText(this, "App list not found", Toast.LENGTH_SHORT).show()
                } else {
                    val active = AppListHelper.getActivePackagesInList(this, appList.id)
                    if (active.isEmpty()) {
                        Toast.makeText(this, "No active apps in '${appList.name}'", Toast.LENGTH_SHORT).show()
                    } else {
                        FreezeManager.startFreezing(
                            context = this,
                            packageNames = active,
                            startToastMessage = "Stopping ${active.size} apps in '${appList.name}'..."
                        )
                    }
                }
            }
            ACTION_KILL_ALL_ACTIVE -> {
                val activePackages = RunningPackageHelper.getRunningPackages(this)
                    .filter { !it.isFrozen && !it.isHidden }
                    .map { it.packageName }
                if (activePackages.isEmpty()) {
                    Toast.makeText(this, "No active apps to stop", Toast.LENGTH_SHORT).show()
                } else {
                    FreezeManager.startFreezing(
                        context = this,
                        packageNames = activePackages,
                        startToastMessage = "Stopping ${activePackages.size} apps..."
                    )
                }
            }
            else -> {
                Log.w(TAG, "Ignoring unknown QuickKillActivity action: ${intent?.action}")
            }
        }

        finish()
    }
}
