package com.example.appsapp

import android.app.Application
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import org.lsposed.hiddenapibypass.HiddenApiBypass

class AppsApp : Application() {
    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                HiddenApiBypass.addHiddenApiExemptions("")
            } catch (_: Throwable) {
            }
        }
        BackupHelper.autoRestoreIfNeeded(this)
        LocalTranslationManager.initFromCache(this)
        applyTheme()
    }

    fun applyTheme() {
        val sharedPref = getSharedPreferences("settings", MODE_PRIVATE)
        val theme = sharedPref.getInt("theme_mode", AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        AppCompatDelegate.setDefaultNightMode(theme)
    }
}