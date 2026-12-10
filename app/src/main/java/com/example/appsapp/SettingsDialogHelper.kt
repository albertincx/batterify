package com.example.appsapp

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import com.example.appsapp.databinding.DialogSettingsBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import rikka.shizuku.Shizuku

object SettingsDialogHelper {

    private const val DEFAULT_LAST_ACTION_TIME = 500
    private const val DEFAULT_RETURN_TIME = 300
    private const val DEFAULT_NEXT_TIME = 400

    private val LAST_ACTION_OPTIONS = intArrayOf(100, 200, 300, 400, 500)
    private val RETURN_TIME_OPTIONS = intArrayOf(100, 150, 200, 250, 300)
    private val NEXT_TIME_OPTIONS = intArrayOf(100, 200, 300, 400)

    fun show(
        activity: AppCompatActivity,
        onInAppListsButtonChanged: (Boolean) -> Unit,
        onExportRequested: () -> Unit,
        onImportRequested: () -> Unit
    ) {
        val binding = DialogSettingsBinding.inflate(activity.layoutInflater)
        val settingsPrefs = activity.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val batterifyPrefs = activity.getSharedPreferences("batterify_prefs", Context.MODE_PRIVATE)

        val initialShowClosedHidden = batterifyPrefs.getBoolean("show_closed_hidden", false)
        var showClosedHiddenChanged = false

        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.action_settings)
            .setView(binding.root)
            .setPositiveButton(R.string.settings_done, null)
            .create()

        // 1. Theme selector
        val currentTheme = settingsPrefs.getInt("theme_mode", AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        val checkedThemeButtonId = when (currentTheme) {
            AppCompatDelegate.MODE_NIGHT_NO -> R.id.btnThemeLight
            AppCompatDelegate.MODE_NIGHT_YES -> R.id.btnThemeDark
            else -> R.id.btnThemeSystem
        }
        binding.themeToggleGroup.check(checkedThemeButtonId)
        binding.themeToggleGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val selectedMode = when (checkedId) {
                R.id.btnThemeLight -> AppCompatDelegate.MODE_NIGHT_NO
                R.id.btnThemeDark -> AppCompatDelegate.MODE_NIGHT_YES
                else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            }
            if (settingsPrefs.getInt("theme_mode", AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM) != selectedMode) {
                settingsPrefs.edit().putInt("theme_mode", selectedMode).apply()
                AppCompatDelegate.setDefaultNightMode(selectedMode)
            }
        }

        // 2. Lock screen after stopping (Android 9+ / API 28+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            binding.rowTurnOffScreen.visibility = View.VISIBLE
            binding.switchTurnOffScreen.isChecked = settingsPrefs.getBoolean("turn_off_screen", false)
            binding.rowTurnOffScreen.setOnClickListener {
                val newValue = !binding.switchTurnOffScreen.isChecked
                binding.switchTurnOffScreen.isChecked = newValue
                settingsPrefs.edit().putBoolean("turn_off_screen", newValue).apply()
            }
        } else {
            binding.rowTurnOffScreen.visibility = View.GONE
        }

        // 3. Show closed & hidden apps
        binding.switchShowClosedHidden.isChecked = initialShowClosedHidden
        binding.rowShowClosedHidden.setOnClickListener {
            val newValue = !binding.switchShowClosedHidden.isChecked
            binding.switchShowClosedHidden.isChecked = newValue
            batterifyPrefs.edit().putBoolean("show_closed_hidden", newValue).apply()
            showClosedHiddenChanged = (newValue != initialShowClosedHidden)
        }

        // 3b. Shizuku mode (Android 7.0+ / API 24+)
        var shizukuPermissionListener: Shizuku.OnRequestPermissionResultListener? = null
        if (ShizukuHelper.isSupported()) {
            binding.rowShizuku.visibility = View.VISIBLE
            fun refreshShizukuRow() {
                val running = ShizukuHelper.isShizukuRunning()
                val granted = ShizukuHelper.hasPermission()
                val enabled = ShizukuHelper.isEnabledByUser(activity)
                binding.switchShizuku.isChecked = enabled && granted
                binding.textShizukuDesc.setText(
                    when {
                        !running -> R.string.settings_shizuku_desc_unavailable
                        !granted -> R.string.settings_shizuku_desc_permission
                        enabled -> R.string.settings_shizuku_desc_on
                        else -> R.string.settings_shizuku_desc_off
                    }
                )
            }
            val listener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
                if (requestCode == ShizukuHelper.REQUEST_CODE_SHIZUKU) {
                    if (grantResult == PackageManager.PERMISSION_GRANTED) {
                        ShizukuHelper.setEnabledByUser(activity, true)
                        Toast.makeText(activity, "Shizuku mode enabled", Toast.LENGTH_SHORT).show()
                    } else {
                        ShizukuHelper.setEnabledByUser(activity, false)
                        Toast.makeText(activity, "Shizuku permission denied", Toast.LENGTH_SHORT).show()
                    }
                    activity.runOnUiThread { refreshShizukuRow() }
                }
            }
            shizukuPermissionListener = listener
            try {
                Shizuku.addRequestPermissionResultListener(listener)
            } catch (_: Throwable) {
            }
            refreshShizukuRow()
            binding.rowShizuku.setOnClickListener {
                if (!ShizukuHelper.isShizukuRunning()) {
                    Toast.makeText(activity, "Start Shizuku app first", Toast.LENGTH_LONG).show()
                    refreshShizukuRow()
                } else if (!ShizukuHelper.hasPermission()) {
                    ShizukuHelper.requestPermission()
                } else {
                    val newValue = !ShizukuHelper.isEnabledByUser(activity)
                    ShizukuHelper.setEnabledByUser(activity, newValue)
                    refreshShizukuRow()
                }
            }
        } else {
            binding.rowShizuku.visibility = View.GONE
        }

        // 4. Overlay floating button
        fun refreshFloatingButtonRow() {
            val hasPermission = FloatingButtonService.isOverlayPermissionGranted(activity)
            val isRunning = FloatingButtonService.isRunning(activity)
            binding.switchFloatingButton.isChecked = isRunning
            binding.textFloatingButtonDesc.setText(
                when {
                    !hasPermission -> R.string.settings_floating_button_desc_permission
                    isRunning -> R.string.settings_floating_button_desc_on
                    else -> R.string.settings_floating_button_desc_off
                }
            )
        }
        refreshFloatingButtonRow()
        binding.rowFloatingButton.setOnClickListener {
            val hasPermission = FloatingButtonService.isOverlayPermissionGranted(activity)
            if (!hasPermission) {
                Toast.makeText(
                    activity,
                    "Grant Overlay permission for floating button",
                    Toast.LENGTH_LONG
                ).show()
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:${activity.packageName}")
                )
                dialog.dismiss()
                activity.startActivity(intent)
            } else {
                val isRunning = FloatingButtonService.isRunning(activity)
                if (isRunning) {
                    FloatingButtonService.stopService(activity)
                    binding.switchFloatingButton.isChecked = false
                    binding.textFloatingButtonDesc.setText(R.string.settings_floating_button_desc_off)
                    Toast.makeText(activity, "Floating button stopped", Toast.LENGTH_SHORT).show()
                } else {
                    FloatingButtonService.startService(activity)
                    binding.switchFloatingButton.isChecked = true
                    binding.textFloatingButtonDesc.setText(R.string.settings_floating_button_desc_on)
                    Toast.makeText(activity, "Floating button started", Toast.LENGTH_SHORT).show()
                }
            }
        }

        // 5. In-app Lists shortcut
        binding.switchInAppListsButton.isChecked = batterifyPrefs.getBoolean("show_in_app_lists_button", true)
        binding.rowInAppListsButton.setOnClickListener {
            val newValue = !binding.switchInAppListsButton.isChecked
            binding.switchInAppListsButton.isChecked = newValue
            batterifyPrefs.edit().putBoolean("show_in_app_lists_button", newValue).apply()
            onInAppListsButtonChanged(newValue)
        }

        // 6. Automation timing delays
        fun refreshDelayValues() {
            val lastAction = settingsPrefs.getInt("last_action_time", DEFAULT_LAST_ACTION_TIME)
            val returnTime = settingsPrefs.getInt("return_time", DEFAULT_RETURN_TIME)
            val nextTime = settingsPrefs.getInt("next_time", DEFAULT_NEXT_TIME)
            binding.valueLastActionTime.text = activity.getString(R.string.settings_ms_value, lastAction)
            binding.valueReturnTime.text = activity.getString(R.string.settings_ms_value, returnTime)
            binding.valueNextTime.text = activity.getString(R.string.settings_ms_value, nextTime)
        }
        refreshDelayValues()

        binding.rowLastActionTime.setOnClickListener {
            showDelayPickerDialog(
                activity = activity,
                titleRes = R.string.settings_last_action_time,
                key = "last_action_time",
                defaultValue = DEFAULT_LAST_ACTION_TIME,
                values = LAST_ACTION_OPTIONS,
                onSelected = { refreshDelayValues() }
            )
        }

        binding.rowReturnTime.setOnClickListener {
            showDelayPickerDialog(
                activity = activity,
                titleRes = R.string.settings_return_time,
                key = "return_time",
                defaultValue = DEFAULT_RETURN_TIME,
                values = RETURN_TIME_OPTIONS,
                onSelected = { refreshDelayValues() }
            )
        }

        binding.rowNextTime.setOnClickListener {
            showDelayPickerDialog(
                activity = activity,
                titleRes = R.string.settings_next_time,
                key = "next_time",
                defaultValue = DEFAULT_NEXT_TIME,
                values = NEXT_TIME_OPTIONS,
                onSelected = { refreshDelayValues() }
            )
        }

        binding.btnResetTiming.setOnClickListener {
            settingsPrefs.edit()
                .putInt("last_action_time", DEFAULT_LAST_ACTION_TIME)
                .putInt("return_time", DEFAULT_RETURN_TIME)
                .putInt("next_time", DEFAULT_NEXT_TIME)
                .apply()
            refreshDelayValues()
            Toast.makeText(activity, R.string.settings_delays_reset_toast, Toast.LENGTH_SHORT).show()
        }

        // 7. Lists & Backup
        val listCount = AppListHelper.getAppLists(activity).size
        binding.textAppListsDesc.text = when (listCount) {
            0 -> activity.getString(R.string.settings_app_lists_desc_empty)
            1 -> activity.getString(R.string.settings_app_lists_desc_one)
            else -> activity.getString(R.string.settings_app_lists_desc_count, listCount)
        }
        binding.rowAppLists.setOnClickListener {
            dialog.dismiss()
            AppListDialogHelper.showAppListsManagerDialog(activity)
        }

        binding.btnExportConfig.setOnClickListener {
            dialog.dismiss()
            onExportRequested()
        }

        binding.btnImportConfig.setOnClickListener {
            dialog.dismiss()
            onImportRequested()
        }

        // 8. Version footer
        binding.textVersionInfo.text = activity.getString(
            R.string.settings_version_info,
            BuildConfig.VERSION_NAME,
            BuildConfig.BUILD_TIME
        )

        binding.btnCheckUpdates.setOnClickListener {
            binding.btnCheckUpdates.isEnabled = false
            binding.btnCheckUpdates.setText(R.string.settings_checking_updates)
            UpdateChecker.checkForUpdatesManually(activity) {
                binding.btnCheckUpdates.isEnabled = true
                binding.btnCheckUpdates.setText(R.string.settings_check_updates)
            }
        }

        dialog.setOnDismissListener {
            shizukuPermissionListener?.let { listener ->
                try {
                    Shizuku.removeRequestPermissionResultListener(listener)
                } catch (_: Throwable) {
                }
            }
            if (showClosedHiddenChanged) {
                activity.recreate()
            }
        }

        dialog.show()
    }

    private fun showDelayPickerDialog(
        activity: AppCompatActivity,
        titleRes: Int,
        key: String,
        defaultValue: Int,
        values: IntArray,
        onSelected: () -> Unit
    ) {
        val prefs = activity.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val currentValue = prefs.getInt(key, defaultValue)
        val currentIndex = values.indexOf(currentValue).coerceAtLeast(0)
        val labels = values.map { value ->
            if (value == defaultValue) {
                activity.getString(R.string.settings_ms_default_option, value)
            } else {
                activity.getString(R.string.settings_ms_value, value)
            }
        }.toTypedArray()

        MaterialAlertDialogBuilder(activity)
            .setTitle(titleRes)
            .setSingleChoiceItems(labels, currentIndex) { pickerDialog, which ->
                prefs.edit().putInt(key, values[which]).apply()
                onSelected()
                pickerDialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
