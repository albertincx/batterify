package com.example.appsapp

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.TextView

class FreezeProgressOverlay(
    private val service: AccessibilityService,
    private val onCancel: () -> Unit
) {
    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var statusText: TextView? = null

    fun showOrUpdate(current: Int, total: Int, appName: String) {
        val text = service.getString(R.string.freeze_progress_text, current, total, appName)
        if (overlayView != null) {
            statusText?.text = text
            return
        }

        val layoutType = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O -> {
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            }
            Settings.canDrawOverlays(service) -> {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            }
            else -> return
        }

        try {
            val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val view = LayoutInflater.from(service).inflate(R.layout.layout_freeze_progress, null)
            val status = view.findViewById<TextView>(R.id.progressStatusText)
            val cancelBtn = view.findViewById<View>(R.id.btnCancelFreeze)

            status.text = text
            cancelBtn.setOnClickListener {
                onCancel()
            }

            val topMarginPx = (56 * service.resources.displayMetrics.density).toInt()
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                layoutType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = topMarginPx
            }

            wm.addView(view, params)
            windowManager = wm
            overlayView = view
            statusText = status
        } catch (_: Throwable) {
            overlayView = null
            statusText = null
        }
    }

    fun dismiss() {
        val view = overlayView ?: return
        try {
            windowManager?.removeView(view)
        } catch (_: Throwable) {
        } finally {
            overlayView = null
            statusText = null
            windowManager = null
        }
    }
}
