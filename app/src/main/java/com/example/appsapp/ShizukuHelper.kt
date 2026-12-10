package com.example.appsapp

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.util.Log
import android.widget.Toast
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper
import java.util.concurrent.Executors

object ShizukuHelper {

    private const val TAG = "ShizukuHelper"
    private const val PREFS_NAME = "settings"
    private const val KEY_USE_SHIZUKU = "use_shizuku"
    const val REQUEST_CODE_SHIZUKU = 4091

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun isSupported(): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.N
    }

    fun isEnabledByUser(context: Context): Boolean {
        if (!isSupported()) return false
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_USE_SHIZUKU, false)
    }

    fun setEnabledByUser(context: Context, enabled: Boolean) {
        if (!isSupported()) return
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_USE_SHIZUKU, enabled)
            .apply()
    }

    fun isShizukuRunning(): Boolean {
        if (!isSupported()) return false
        return try {
            Shizuku.pingBinder()
        } catch (_: Throwable) {
            false
        }
    }

    fun hasPermission(): Boolean {
        if (!isSupported()) return false
        return try {
            if (!Shizuku.pingBinder() || Shizuku.isPreV11()) {
                false
            } else {
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun isReadyToUse(context: Context): Boolean {
        return isSupported() && isEnabledByUser(context) && hasPermission()
    }

    fun requestPermission(): Boolean {
        if (!isSupported()) return false
        return try {
            if (!Shizuku.pingBinder() || Shizuku.isPreV11()) {
                false
            } else {
                Shizuku.requestPermission(REQUEST_CODE_SHIZUKU)
                true
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to request Shizuku permission", e)
            false
        }
    }

    private fun getCurrentUserId(): Int {
        return try {
            val method = UserHandle::class.java.getMethod("getIdentifier")
            (method.invoke(Process.myUserHandle()) as? Int) ?: 0
        } catch (_: Throwable) {
            try {
                Process.myUserHandle().hashCode()
            } catch (_: Throwable) {
                0
            }
        }
    }

    fun forceStopPackage(packageName: String): Boolean {
        if (!isSupported()) return false
        return try {
            val activityBinder = SystemServiceHelper.getSystemService("activity") ?: return false
            val wrappedBinder = ShizukuBinderWrapper(activityBinder)
            val stubClass = Class.forName("android.app.IActivityManager\$Stub")
            val asInterface = stubClass.getMethod("asInterface", IBinder::class.java)
            val activityManager = asInterface.invoke(null, wrappedBinder) ?: return false
            val forceStopMethod = activityManager.javaClass.getMethod(
                "forceStopPackage",
                String::class.java,
                Int::class.javaPrimitiveType
            )
            forceStopMethod.invoke(activityManager, packageName, getCurrentUserId())
            true
        } catch (e: Throwable) {
            Log.e(TAG, "Shizuku forceStopPackage failed for $packageName", e)
            false
        }
    }

    fun forceStopPackages(
        context: Context,
        packageNames: List<String>,
        isMenuFreeze: Boolean = false,
        onComplete: ((stopped: Int, skipped: Int) -> Unit)? = null
    ) {
        val appContext = context.applicationContext
        val targets = packageNames
            .distinct()
            .filter { pkg ->
                pkg != appContext.packageName &&
                    RunningPackageHelper.isPackageInstalled(appContext, pkg) &&
                    !RunningPackageHelper.isPackageStopped(appContext, pkg)
            }

        if (targets.isEmpty()) {
            mainHandler.post {
                Toast.makeText(appContext, "No active apps to stop", Toast.LENGTH_SHORT).show()
                onComplete?.invoke(0, 0)
            }
            return
        }

        executor.execute {
            var stopped = 0
            var skipped = 0

            for (pkg in targets) {
                val ok = forceStopPackage(pkg)
                if (ok) {
                    stopped++
                    val appName = RunningPackageHelper.getApplicationLabel(appContext, pkg)
                    HistoryHelper.addHistory(appContext, appName, pkg)
                    FreezeStatusObserver.notifyPackageFrozen(pkg)
                } else {
                    skipped++
                }
            }

            mainHandler.post {
                val summary = if (skipped > 0) {
                    "Stopped $stopped apps via Shizuku (skipped $skipped)"
                } else {
                    "Stopped $stopped apps via Shizuku"
                }
                Toast.makeText(appContext, summary, Toast.LENGTH_SHORT).show()

                KillAppsWidgetProvider.updateAllWidgets(appContext)
                KillAppsTileService.requestUpdate(appContext)

                val turnOffScreen = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getBoolean("turn_off_screen", false)
                if (turnOffScreen && !isMenuFreeze && FreezeAccessibilityService.isEnabled(appContext)) {
                    FreezeAccessibilityService.lockScreen()
                }
                onComplete?.invoke(stopped, skipped)
            }
        }
    }
}
