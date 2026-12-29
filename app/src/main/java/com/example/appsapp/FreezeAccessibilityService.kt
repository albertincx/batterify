package com.example.appsapp

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import java.util.concurrent.LinkedBlockingQueue

class FreezeAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "FreezeService"
        private const val WATCHDOG_TIMEOUT_MS = 5000L
        private const val TOKEN_RETRY = "retry_all"
        private const val TOKEN_WATCHDOG = "watchdog"
        private const val TOKEN_NEXT = "next_step"

        private val packageQueue = LinkedBlockingQueue<String>()
        private var isProcessing = false
        private var isMenuFreeze = false
        private var currentPackage: String? = null
        private var mainButtonClicked = false
        private var isWaitingForNext = false
        private var lastActionTime = 0L
        private var totalCount = 0
        private var currentIndex = 0
        private var stoppedCount = 0
        private var skippedCount = 0
        private val mainHandler = Handler(Looper.getMainLooper())
        private var instance: FreezeAccessibilityService? = null

        fun startFreezing(
            context: Context,
            packageNames: List<String>,
            isMenuFreeze1: Boolean = false
        ) {
            val filtered = packageNames
                .distinct()
                .filter { pkg ->
                    pkg != context.packageName &&
                        RunningPackageHelper.isPackageInstalled(context, pkg) &&
                        !RunningPackageHelper.isPackageStopped(context, pkg)
                }
            if (filtered.isEmpty()) {
                Toast.makeText(context, "No active apps to stop", Toast.LENGTH_SHORT).show()
                return
            }

            mainHandler.removeCallbacksAndMessages(TOKEN_RETRY)
            mainHandler.removeCallbacksAndMessages(TOKEN_WATCHDOG)
            mainHandler.removeCallbacksAndMessages(TOKEN_NEXT)

            packageQueue.clear()
            packageQueue.addAll(filtered)
            isProcessing = true
            mainButtonClicked = false
            totalCount = filtered.size
            currentIndex = 0
            stoppedCount = 0
            skippedCount = 0
            Log.d(TAG, "CALL1: $isProcessing total=$totalCount")
            isMenuFreeze = isMenuFreeze1
            processNext(context.applicationContext)
        }

        fun cancelAutomation(context: Context) {
            if (!isProcessing) return
            val stopped = stoppedCount
            val total = totalCount
            stopAutomation()
            mainHandler.post {
                Toast.makeText(
                    context,
                    context.getString(R.string.freeze_cancelled_toast, stopped, total),
                    Toast.LENGTH_SHORT
                ).show()
                KillAppsWidgetProvider.updateAllWidgets(context)
                KillAppsTileService.requestUpdate(context)
                returnToMainApp(context)
            }
        }

        private fun processNext(context: Context) {
            mainHandler.removeCallbacksAndMessages(TOKEN_WATCHDOG)
            mainHandler.removeCallbacksAndMessages(TOKEN_RETRY)

            currentPackage = packageQueue.poll()
            mainButtonClicked = false
            isWaitingForNext = false
            Log.d(TAG, "POLL: $currentPackage CTX ${context.packageName}")

            val pkg = currentPackage
            if (pkg != null) {
                if (pkg == context.packageName ||
                    !RunningPackageHelper.isPackageInstalled(context, pkg) ||
                    RunningPackageHelper.isPackageStopped(context, pkg)
                ) {
                    Log.d(TAG, "SKIP: $pkg")
                    processNext(context)
                    return
                }
                currentIndex++
                val appName = RunningPackageHelper.getApplicationLabel(context, pkg)
                mainHandler.post {
                    instance?.showProgress(currentIndex, totalCount, appName)
                }
                scheduleWatchdog(context, pkg)

                Log.d(TAG, "Starting to freeze ($currentIndex/$totalCount): $pkg")
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:$pkg")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    addFlags(Intent.FLAG_ACTIVITY_NO_HISTORY)
                    addFlags(Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
                }
                context.startActivity(intent)
            } else {
                Log.d(TAG, "Queue empty, finished. stopped=$stoppedCount skipped=$skippedCount")
                val finalStopped = stoppedCount
                val finalSkipped = skippedCount
                val menuFreeze = isMenuFreeze

                val sharedPref = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
                val turnOffScreen = sharedPref.getBoolean("turn_off_screen", false)

                stopAutomation()
                KillAppsWidgetProvider.updateAllWidgets(context)
                KillAppsTileService.requestUpdate(context)

                if (turnOffScreen && !menuFreeze) {
                    Toast.makeText(
                        context,
                        R.string.status_closing_apps_turning_off,
                        Toast.LENGTH_SHORT
                    ).show()
                    lockScreen()
                } else if (finalStopped > 0 || finalSkipped > 0) {
                    val summary = if (finalSkipped > 0) {
                        context.getString(R.string.freeze_summary_skipped_toast, finalStopped, finalSkipped)
                    } else {
                        context.getString(R.string.freeze_summary_toast, finalStopped)
                    }
                    Toast.makeText(context, summary, Toast.LENGTH_SHORT).show()
                }
                returnToMainApp(context)
            }
        }

        private fun scheduleWatchdog(context: Context, expectedPackage: String) {
            mainHandler.removeCallbacksAndMessages(TOKEN_WATCHDOG)
            mainHandler.postDelayedCompat({
                if (isProcessing && !isWaitingForNext && currentPackage == expectedPackage) {
                    Log.w(TAG, "Watchdog timeout for $expectedPackage, skipping...")
                    skippedCount++
                    isWaitingForNext = true
                    instance?.performGlobalAction(GLOBAL_ACTION_BACK)
                    mainHandler.postDelayedCompat({
                        if (isProcessing) {
                            processNext(context)
                        }
                    }, 300, TOKEN_NEXT)
                }
            }, WATCHDOG_TIMEOUT_MS, TOKEN_WATCHDOG)
        }

        private fun returnToMainApp(context: Context) {
            val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
            intent?.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NEW_TASK)
            intent?.let { context.startActivity(it) }
        }

        fun stopAutomation() {
            Log.d(TAG, "Automation stopped.")
            packageQueue.clear()
            isProcessing = false
            isMenuFreeze = false
            currentPackage = null
            mainButtonClicked = false
            isWaitingForNext = false
            totalCount = 0
            currentIndex = 0
            stoppedCount = 0
            skippedCount = 0
            mainHandler.removeCallbacksAndMessages(TOKEN_RETRY)
            mainHandler.removeCallbacksAndMessages(TOKEN_WATCHDOG)
            mainHandler.removeCallbacksAndMessages(TOKEN_NEXT)
            mainHandler.post {
                instance?.dismissProgress()
            }
        }

        fun lockScreen() {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                instance?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
            }
        }

        fun isEnabled(context: Context): Boolean {
            val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
            val enabledServices = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_GENERIC)
            return enabledServices.any { enabledService ->
                val info = enabledService.resolveInfo.serviceInfo
                info.packageName == context.packageName && info.name == FreezeAccessibilityService::class.java.name
            }
        }
    }

    private var progressOverlay: FreezeProgressOverlay? = null
    private var resolvedSettingsPackage: String? = null

    private fun getSettingsPackageName(): String? {
        resolvedSettingsPackage?.let { return it }
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:$packageName")
        }
        val pkg = packageManager.resolveActivity(intent, 0)?.activityInfo?.packageName
        resolvedSettingsPackage = pkg
        return pkg
    }

    private fun isSettingsWindow(root: AccessibilityNodeInfo): Boolean {
        val rootPkg = root.packageName?.toString() ?: return false
        if (rootPkg == packageName) return false
        val settingsPkg = getSettingsPackageName()
        return rootPkg == settingsPkg ||
            rootPkg == "com.android.settings" ||
            rootPkg == "android"
    }

    private fun showProgress(current: Int, total: Int, appName: String) {
        if (progressOverlay == null) {
            progressOverlay = FreezeProgressOverlay(this) {
                cancelAutomation(applicationContext)
            }
        }
        progressOverlay?.showOrUpdate(current, total, appName)
    }

    private fun dismissProgress() {
        progressOverlay?.dismiss()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        AccessibilityTileService.requestUpdate(this)
        KillAppsTileService.requestUpdate(this)
        FloatingButtonService.updateFloatingButtonState()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        stopAutomation()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        super.onDestroy()
        stopAutomation()
        dismissProgress()
        progressOverlay = null
        instance = null
        AccessibilityTileService.requestUpdate(this)
        KillAppsTileService.requestUpdate(this)
        FloatingButtonService.updateFloatingButtonState()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (!isProcessing || isWaitingForNext) return

        if (event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
            val source = event.source
            val nodeId = source?.viewIdResourceName
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                @Suppress("DEPRECATION")
                source?.recycle()
            }
            if (nodeId == "android:id/button2") {
                Log.d(TAG, "User clicked Cancel manually. Stopping queue.")
                stopAutomation()
                return
            }
            return
        }

        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            event.eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        ) return

        val sharedPref = getSharedPreferences("settings", Context.MODE_PRIVATE)
        val lastActionDelay = sharedPref.getInt("last_action_time", 500).toLong()

        val currentTime = System.currentTimeMillis()
        val elapsed = currentTime - lastActionTime
        if (elapsed < lastActionDelay) {
            val remainingDelay = lastActionDelay - elapsed
            mainHandler.removeCallbacksAndMessages(TOKEN_RETRY)
            mainHandler.postDelayedCompat({
                if (isProcessing && !isWaitingForNext) {
                    processActiveWindows()
                }
            }, remainingDelay, TOKEN_RETRY)
            return
        }

        if (processActiveWindows()) {
            return
        }

        mainHandler.removeCallbacksAndMessages(TOKEN_RETRY)
        mainHandler.postDelayedCompat({
            if (isProcessing && !isWaitingForNext) {
                processActiveWindows()
            }
        }, 600, TOKEN_RETRY)
    }

    private fun processActiveWindows(): Boolean {
        if (!isProcessing || isWaitingForNext) return false

        val allWindows = windows
        for (window in allWindows) {
            val root = window.root ?: continue
            if (!isSettingsWindow(root)) continue

            val handled = if (mainButtonClicked) {
                handleDialog(root)
            } else {
                handleAppInfo(root)
            }
            if (handled) {
                lastActionTime = System.currentTimeMillis()
                return true
            }
        }
        return false
    }

    private fun getLocalizedOkTexts(): List<String> {
        val result = mutableListOf("OK")
        try {
            val systemOk = getString(android.R.string.ok)
            if (systemOk.isNotBlank()) result.add(systemOk)
        } catch (_: Exception) {
        }
        return result.distinct()
    }

    private fun getLocalizedForceStopTexts(): List<String> {
        val result = mutableListOf("Force stop")
        try {
            val settingsRes = packageManager.getResourcesForApplication("com.android.settings")
            val resId = settingsRes.getIdentifier("force_stop", "string", "com.android.settings")
            if (resId != 0) {
                val systemForceStop = settingsRes.getString(resId)
                if (systemForceStop.isNotBlank()) result.add(systemForceStop)
            }
        } catch (_: Exception) {
        }
        return result.distinct()
    }

    private fun handleDialog(root: AccessibilityNodeInfo): Boolean {
        if (!mainButtonClicked) return false

        // 1. Prefer the standard AlertDialog positive button ID inside the Settings/system dialog
        val positiveButtons = root.findAccessibilityNodeInfosByViewId("android:id/button1")
        for (button in positiveButtons) {
            if (button.isVisibleToUser && button.isEnabled) {
                if (performAggressiveClick(button)) {
                    Log.d(TAG, "Confirmed dialog via android:id/button1 for $currentPackage")
                    onDialogConfirmed()
                    return true
                }
            }
        }

        // 2. Fallback: search for clickable nodes matching localized "OK" or "Force stop"
        val okTexts = getLocalizedOkTexts()
        val dialogTexts = (okTexts + getLocalizedForceStopTexts()).distinct()
        val clickableNode = recursiveSearchClickable(root, dialogTexts)
        if (clickableNode != null) {
            Log.d(TAG, "Found clickable dialog button via text: ${clickableNode.text}")
            if (performAggressiveClick(clickableNode)) {
                Log.d(TAG, "Confirmed dialog via text match for $currentPackage")
                onDialogConfirmed()
                return true
            } else {
                Log.d(TAG, "TRY CLICK FALSE")
                return false
            }
        }

        // If we found "Force stop?" (the title) but no button yet, dump the window to help debug
        val titleMatch = root.findAccessibilityNodeInfosByText("Force stop?")
        if (!titleMatch.isNullOrEmpty()) {
            Log.d(
                TAG,
                "Dialog title 'Force stop?' detected, but button not found yet. Dumping window..."
            )
            dumpNodes(root, 0)
        }

        return false
    }

    private fun onDialogConfirmed() {
        mainHandler.removeCallbacksAndMessages(TOKEN_WATCHDOG)
        stoppedCount++
        currentPackage?.let { pkg ->
            val appName = RunningPackageHelper.getApplicationLabel(this, pkg)
            HistoryHelper.addHistory(this, appName, pkg)
            FreezeStatusObserver.notifyPackageFrozen(pkg)
        }
        isWaitingForNext = true
        goBackAndContinue()
    }

    private fun handleAppInfo(root: AccessibilityNodeInfo): Boolean {
        if (mainButtonClicked) return false

        val ids = listOf(
            "com.android.settings:id/force_stop_button",
            "com.android.settings:id/right_button",
            "com.android.settings:id/action_button"
        )
        val texts = getLocalizedForceStopTexts()

        for (id in ids) {
            val nodes = root.findAccessibilityNodeInfosByViewId(id)
            for (node in nodes) {
                if (node.isVisibleToUser) {
                    if (node.isEnabled) {
                        if (performAggressiveClick(node)) {
                            Log.d(TAG, "Clicked main Force Stop (ID: $id) for $currentPackage")
                            mainButtonClicked = true
                            return true
                        }
                    } else {
                        Log.d(TAG, "Main button disabled, skipping $currentPackage")
                        mainHandler.removeCallbacksAndMessages(TOKEN_WATCHDOG)
                        skippedCount++
                        currentPackage?.let { FreezeStatusObserver.notifyPackageFrozen(it) }
                        isWaitingForNext = true
                        goBackAndContinue()
                        return true
                    }
                }
            }
        }

        val nodeByText = recursiveSearchClickable(root, texts)
        if (nodeByText != null) {
            // Ensure it's not the dialog button by checking ID
            if (nodeByText.viewIdResourceName != "android:id/button1") {
                if (nodeByText.isEnabled) {
                    if (performAggressiveClick(nodeByText)) {
                        Log.d(TAG, "Clicked main Force Stop (Text) for $currentPackage")
                        mainButtonClicked = true
                        return true
                    }
                } else {
                    Log.d(TAG, "Main button (Text) disabled, skipping $currentPackage")
                    mainHandler.removeCallbacksAndMessages(TOKEN_WATCHDOG)
                    skippedCount++
                    currentPackage?.let { FreezeStatusObserver.notifyPackageFrozen(it) }
                    isWaitingForNext = true
                    goBackAndContinue()
                    return true
                }
            }
        }
        return false
    }

    private fun performAggressiveClick(node: AccessibilityNodeInfo): Boolean {
        if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            Log.d(TAG, "CLICK FIRST CLICKABLE")
            return true
        }
        var parent = node.parent
        while (parent != null) {
            if (parent.isClickable && parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                Log.d(TAG, "CLICK WHILE TRUE")
                return true
            }
            parent = parent.parent
        }

        if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            Log.d(TAG, "CLICK NODE !!! TRUE")
            return true
        }
        Log.d(TAG, "CLICK NODE FAILED")
        return false
    }

    private fun recursiveSearchClickable(
        node: AccessibilityNodeInfo,
        texts: List<String>
    ): AccessibilityNodeInfo? {
        val nodeText = node.text?.toString()?.uppercase() ?: ""
        val contentDesc = node.contentDescription?.toString()?.uppercase() ?: ""

        for (text in texts) {
            val target = text.uppercase()
            // Strict match for text to avoid matching titles like "Force stop?"
            val matches =
                nodeText == target || nodeText.startsWith("$target ") || contentDesc == target

            if (matches) {
                // Check if this node or any parent is clickable
                if (node.isClickable || isAnyParentClickable(node)) {
                    return node
                }
            }
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val result = recursiveSearchClickable(child, texts)
            if (result != null) return result
        }
        return null
    }

    private fun isAnyParentClickable(node: AccessibilityNodeInfo): Boolean {
        var p = node.parent
        while (p != null) {
            if (p.isClickable) return true
            p = p.parent
        }
        return false
    }

    private fun dumpNodes(node: AccessibilityNodeInfo, depth: Int) {
        if (depth > 20) return // Safety
        val indent = "  ".repeat(depth)
        Log.d(
            TAG,
            "${indent}Text: ${node.text} | ID: ${node.viewIdResourceName} | Clickable: ${node.isClickable} | Visible: ${node.isVisibleToUser}"
        )
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            dumpNodes(child, depth + 1)
        }
    }

    private fun goBackAndContinue() {
        val sharedPref = getSharedPreferences("settings", Context.MODE_PRIVATE)
        val returnTime = sharedPref.getInt("return_time", 300).toLong()
        val nextTime = sharedPref.getInt("next_time", 400).toLong()

        mainHandler.postDelayedCompat({
            if (!isProcessing) return@postDelayedCompat
            performGlobalAction(GLOBAL_ACTION_BACK)
            returnToMainApp(this)
            mainHandler.postDelayedCompat({
                if (isProcessing) {
                    processNext(this)
                }
            }, nextTime, TOKEN_NEXT)
        }, returnTime, TOKEN_NEXT)
    }

    override fun onInterrupt() {}
}

fun Handler.postDelayedCompat(runnable: Runnable, delayMillis: Long, token: Any? = "") {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        postDelayed(runnable, token, delayMillis)
    } else {
        val message = Message.obtain(this, runnable)
        message.obj = token
        sendMessageDelayed(message, delayMillis)
    }
}
