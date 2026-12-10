package com.example.appsapp

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast

object FreezeManager {

    fun canFreeze(context: Context): Boolean {
        return ShizukuHelper.isReadyToUse(context) || FreezeAccessibilityService.isEnabled(context)
    }

    fun startFreezing(
        context: Context,
        packageNames: List<String>,
        isMenuFreeze: Boolean = false,
        startToastMessage: String? = null
    ): Boolean {
        val targets = packageNames.distinct().filter { it != context.packageName }
        if (targets.isEmpty()) {
            Toast.makeText(context, "No active apps to stop", Toast.LENGTH_SHORT).show()
            return false
        }

        if (ShizukuHelper.isReadyToUse(context)) {
            if (!startToastMessage.isNullOrEmpty()) {
                Toast.makeText(context, startToastMessage, Toast.LENGTH_SHORT).show()
            }
            ShizukuHelper.forceStopPackages(context, targets, isMenuFreeze)
            return true
        }

        if (FreezeAccessibilityService.isEnabled(context)) {
            if (!startToastMessage.isNullOrEmpty()) {
                Toast.makeText(context, startToastMessage, Toast.LENGTH_SHORT).show()
            }
            FreezeAccessibilityService.startFreezing(context, targets, isMenuFreeze)
            return true
        }

        val msg = if (ShizukuHelper.isSupported()) {
            "Please enable Accessibility Service or Shizuku first"
        } else {
            "Please enable Accessibility Service first"
        }
        Toast.makeText(
            context,
            msg,
            Toast.LENGTH_LONG
        ).show()
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return false
    }
}
