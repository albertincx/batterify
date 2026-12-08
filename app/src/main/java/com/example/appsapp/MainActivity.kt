package com.example.appsapp

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.Toast
import kotlin.math.abs
import androidx.activity.result.contract.ActivityResultContracts
import androidx.navigation.findNavController
import androidx.navigation.ui.AppBarConfiguration
import androidx.navigation.ui.navigateUp
import androidx.navigation.ui.setupActionBarWithNavController
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import com.example.appsapp.databinding.ActivityMainBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : AppCompatActivity() {

    private lateinit var appBarConfiguration: AppBarConfiguration
    private lateinit var binding: ActivityMainBinding

    private val exportConfigLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        uri?.let { exportConfiguration(it) }
    }

    private val importConfigLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { importConfiguration(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        BackupHelper.autoRestoreIfNeeded(this)

        if (isFirstLaunch()) {
            showFirstLaunchDialog()
        }

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.appBarMain.toolbar)

        val navController = findNavController(R.id.nav_host_fragment_content_main)
        // Passing each menu ID as a set of Ids because each
        // menu should be considered as top level destinations.
        appBarConfiguration = AppBarConfiguration(
            setOf(
                R.id.nav_running_packages
            )
        )
        setupActionBarWithNavController(navController, appBarConfiguration)
        setupFloatingListsButton()
        UpdateChecker.checkForUpdatesIfNeeded(this)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupFloatingListsButton() {
        val fab = binding.appBarMain.fabAppLists
        val prefs = getSharedPreferences("batterify_prefs", MODE_PRIVATE)
        val isEnabled = prefs.getBoolean("show_in_app_lists_button", true)
        fab.visibility = if (isEnabled) View.VISIBLE else View.GONE

        fab.post {
            val savedY = prefs.getFloat("in_app_lists_button_y", -1f)
            if (savedY >= 0f) {
                val minY = binding.appBarMain.toolbar.bottom.toFloat()
                val maxY = ((fab.parent as? View)?.height ?: 0) - fab.height.toFloat()
                if (maxY > minY) {
                    fab.y = savedY.coerceIn(minY, maxY)
                }
            }
        }

        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var startRawY = 0f
        var startViewY = 0f
        var isDragging = false

        fab.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startRawY = event.rawY
                    startViewY = view.y
                    isDragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = event.rawY - startRawY
                    if (!isDragging && abs(dy) > touchSlop) {
                        isDragging = true
                    }
                    if (isDragging) {
                        val minY = binding.appBarMain.toolbar.bottom.toFloat()
                        val maxY = ((view.parent as? View)?.height ?: 0) - view.height.toFloat()
                        if (maxY > minY) {
                            view.y = (startViewY + dy).coerceIn(minY, maxY)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (isDragging) {
                        prefs.edit().putFloat("in_app_lists_button_y", view.y).apply()
                    } else {
                        AppListDialogHelper.showAppListsManagerDialog(this)
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun isFirstLaunch(): Boolean {
        val sharedPref = getPreferences(MODE_PRIVATE)
        return sharedPref.getBoolean("first_launch", true)
    }

    private fun setFirstLaunchDone() {
        val sharedPref = getPreferences(MODE_PRIVATE)
        with(sharedPref.edit()) {
            putBoolean("first_launch", false)
            apply()
        }
    }

    private fun showFirstLaunchDialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Permissions Required")
            .setMessage("To function correctly, Batterify requires Accessibility and Usage Access permissions.\n\n" +
                    "This app is open-source and respects your privacy. Its ONLY purpose is to force-stop background applications to save your battery.\n\n" +
                    "You can verify the source code and build it yourself for proof: https://github.com/albertincx/batterify\n\n" +
                    "Your data is under your control. Do you accept these terms and want to proceed?")
            .setPositiveButton("I Accept") { dialog, _ ->
                setFirstLaunchDone()
                dialog.dismiss()
            }
            .setNeutralButton("Privacy Policy") { _, _ ->
                startActivity(Intent(this, PolicyActivity::class.java))
            }
            .setNegativeButton("Cancel") { _, _ ->
                finish()
            }
            .setCancelable(false)
            .show()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.main, menu)
        // Show permission info when the app starts
        //showPermissionInfoDialog()
        return true
    }

//    override fun onCloseOptionsMenu(menu: Menu, itemId: Int): Boolean {
        // Hide permission info when the window is closed
  //      if (itemId == R.id.action_permission_info) {
    //        showPermissionInfoDialog()
      //  }
        //return true
    //}

//    override fun onWindowClosed() {
        // Hide permission info when the window is closed
  //      showPermissionInfoDialog()
    //    super.onWindowClosed()
    //}

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_history -> {
                showHistoryDialog()
                true
            }
            R.id.action_settings -> {
                showSettingsDialog()
                true
            }
            R.id.action_permission_info -> {
                showPermissionInfoDialog()
                true
            }
            R.id.action_policy -> {
                startActivity(Intent(this, PolicyActivity::class.java))
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun showPermissionInfoDialog() {
        val view = layoutInflater.inflate(R.layout.dialog_permission_info, null)
        val guideTextView = view.findViewById<android.widget.TextView>(R.id.permissionGuideText)
        val btnAccessibility = view.findViewById<android.view.View>(R.id.btnAccessibilitySettings)
        val btnUsageAccess = view.findViewById<android.view.View>(R.id.btnUsageAccessSettings)
        val btnAppInfo = view.findViewById<android.view.View>(R.id.btnAppInfoSettings)

        guideTextView.text = "Batterify requires specific permissions to detect and force-stop background apps to save battery:\n\n" +
                "1. Accessibility Service (Required)\n" +
                "• Purpose: Automates force-stopping background apps.\n" +
                "• How to enable: Tap 'Open Accessibility Settings' below -> Find 'Batterify Access' -> Turn switch ON.\n" +
                "• Restricted Settings (Android 13+ / MIUI / ColorOS / Samsung): If grayed out, tap 'Open App Info' below -> tap 3 dots (top-right corner) -> select 'Allow restricted settings'. Then return to Accessibility settings.\n\n" +
                "2. Usage Access (Required)\n" +
                "• Purpose: Detects running apps and active background processes.\n" +
                "• How to enable: Tap 'Open Usage Access Settings' below -> Find 'Batterify' -> Turn switch ON.\n\n" +
                "3. Draw Over Other Apps / Special Permissions (Optional)\n" +
                "• Purpose: Enables floating quick-kill button on screen.\n" +
                "• How to enable: Go to Settings -> Floating Button -> Allow permission."

        btnAccessibility.setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } catch (e: Exception) {
                Toast.makeText(this, "Unable to open Accessibility Settings", Toast.LENGTH_SHORT).show()
            }
        }

        btnUsageAccess.setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            } catch (e: Exception) {
                Toast.makeText(this, "Unable to open Usage Access Settings", Toast.LENGTH_SHORT).show()
            }
        }

        btnAppInfo.setOnClickListener {
            try {
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(intent)
            } catch (e: Exception) {
                Toast.makeText(this, "Unable to open App Info", Toast.LENGTH_SHORT).show()
            }
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.permission_guide_title)
            .setView(view)
            .setPositiveButton("Close", null)
            .show()
    }

    private fun showSettingsDialog() {
        val versionInfo = getString(R.string.settings_version_info, BuildConfig.VERSION_NAME, BuildConfig.BUILD_TIME)
        val options = arrayOf(
            getString(R.string.settings_turn_off_screen),
            getString(R.string.settings_show_closed_hidden),
            getString(R.string.settings_floating_button),
            getString(R.string.settings_in_app_lists_button),
            getString(R.string.settings_theme),
            getString(R.string.settings_last_action_time),
            getString(R.string.settings_return_time),
            getString(R.string.settings_next_time),
            getString(R.string.settings_app_lists),
            getString(R.string.settings_export_config),
            getString(R.string.settings_import_config),
            versionInfo
        )

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.action_settings)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showTurnOffScreenSetting()
                    1 -> showShowClosedHiddenSetting()
                    2 -> showFloatingButtonSetting()
                    3 -> showInAppListsButtonSetting()
                    4 -> showThemeSelectionDialog()
                    5 -> showNumericSettingDialog(R.string.settings_last_action_time, "last_action_time", 500, arrayOf("100", "200", "300", "400", "500"))
                    6 -> showNumericSettingDialog(R.string.settings_return_time, "return_time", 300, arrayOf("100", "150", "200", "250", "300"))
                    7 -> showNumericSettingDialog(R.string.settings_next_time, "next_time", 400, arrayOf("100", "200", "300", "400"))
                    8 -> AppListDialogHelper.showAppListsManagerDialog(this)
                    9 -> exportConfigLauncher.launch("batterify-settings.json")
                    10 -> importConfigLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                }
            }
            .setPositiveButton("OK", null)
            .show()
    }

    private fun exportConfiguration(uri: Uri) {
        try {
            val json = BackupHelper.createBackupJson(this)
            contentResolver.openOutputStream(uri)?.use { outputStream ->
                outputStream.write(json.toByteArray(Charsets.UTF_8))
            }
            Toast.makeText(this, "Settings & Backup exported", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Export failed: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun importConfiguration(uri: Uri) {
        try {
            val content = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
                it.readText()
            } ?: return

            if (BackupHelper.restoreBackupJson(this, content)) {
                Toast.makeText(this, "Settings imported successfully", Toast.LENGTH_LONG).show()
                recreate()
            } else {
                Toast.makeText(this, "Import failed: Invalid format", Toast.LENGTH_LONG).show()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Import failed: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun showNumericSettingDialog(titleRes: Int, key: String, defaultValue: Int, options: Array<String>) {
        val sharedPref = getSharedPreferences("settings", MODE_PRIVATE)
        val currentValue = sharedPref.getInt(key, defaultValue)
        val currentIndex = options.indexOf(currentValue.toString()).coerceAtLeast(0)

        MaterialAlertDialogBuilder(this)
            .setTitle(titleRes)
            .setSingleChoiceItems(options, currentIndex) { dialog, which ->
                sharedPref.edit().putInt(key, options[which].toInt()).apply()
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showTurnOffScreenSetting() {
        val sharedPref = getSharedPreferences("settings", MODE_PRIVATE)
        val currentSetting = sharedPref.getBoolean("turn_off_screen", false)
        val options = arrayOf(getString(R.string.settings_turn_off_screen))
        val checkedItems = booleanArrayOf(currentSetting)

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.settings_turn_off_screen)
            .setMultiChoiceItems(options, checkedItems) { _, which, isChecked ->
                if (which == 0) {
                    sharedPref.edit().putBoolean("turn_off_screen", isChecked).apply()
                }
            }
            .setPositiveButton("OK", null)
            .show()
    }

    private fun showShowClosedHiddenSetting() {
        val prefs = getSharedPreferences("batterify_prefs", MODE_PRIVATE)
        val currentSetting = prefs.getBoolean("show_closed_hidden", false)
        val options = arrayOf(getString(R.string.settings_show_closed_hidden))
        val checkedItems = booleanArrayOf(currentSetting)

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.settings_show_closed_hidden)
            .setMultiChoiceItems(options, checkedItems) { _, which, isChecked ->
                if (which == 0) {
                    prefs.edit().putBoolean("show_closed_hidden", isChecked).apply()
                }
            }
            .setPositiveButton("OK") { _, _ ->
                recreate()
            }
            .show()
    }

    private fun showInAppListsButtonSetting() {
        val prefs = getSharedPreferences("batterify_prefs", MODE_PRIVATE)
        val currentSetting = prefs.getBoolean("show_in_app_lists_button", true)
        val options = arrayOf(getString(R.string.settings_in_app_lists_button))
        val checkedItems = booleanArrayOf(currentSetting)

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.settings_in_app_lists_button)
            .setMultiChoiceItems(options, checkedItems) { _, which, isChecked ->
                if (which == 0) {
                    prefs.edit().putBoolean("show_in_app_lists_button", isChecked).apply()
                    binding.appBarMain.fabAppLists.visibility = if (isChecked) View.VISIBLE else View.GONE
                    findViewById<View>(R.id.lists_button)?.visibility = if (isChecked) View.GONE else View.VISIBLE
                }
            }
            .setPositiveButton("OK", null)
            .show()
    }

    private fun showFloatingButtonSetting() {
        val overlayPermission = FloatingButtonService.isOverlayPermissionGranted(this)
        val overlayRunning = FloatingButtonService.isRunning(this)

        val statusText = when {
            overlayRunning -> "Status: Active (On)"
            overlayPermission -> "Status: Inactive (Off)"
            else -> "Status: Permission required"
        }

        val actionText = when {
            overlayRunning -> "Turn Off Floating Button"
            overlayPermission -> "Turn On Floating Button"
            else -> "Grant Overlay Permission"
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.settings_floating_button)
            .setMessage("$statusText\n\nEnable floating button over other apps for quick force stop.")
            .setPositiveButton(actionText) { _, _ ->
                if (!overlayPermission) {
                    Toast.makeText(this, "Grant Overlay permission for floating button", Toast.LENGTH_LONG).show()
                    val intent = Intent(
                        android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                    startActivity(intent)
                } else {
                    if (overlayRunning) {
                        FloatingButtonService.stopService(this)
                        Toast.makeText(this, "Floating button stopped", Toast.LENGTH_SHORT).show()
                    } else {
                        FloatingButtonService.startService(this)
                        Toast.makeText(this, "Floating button started", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showHistoryDialog() {
        val history = HistoryHelper.getHistory(this)
        if (history.isEmpty()) {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.menu_history)
                .setMessage("No history recorded yet.")
                .setPositiveButton("OK", null)
                .show()
            return
        }

        val dateFormat = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault())
        val items = history.map { item ->
            val dateStr = dateFormat.format(java.util.Date(item.timestamp))
            "${item.appName}\n${item.packageName}\nStopped: $dateStr"
        }.toTypedArray()

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.menu_history)
            .setItems(items) { _, which ->
                val selectedItem = history[which]
                val options = arrayOf("Copy Package", "Open App Info")
                MaterialAlertDialogBuilder(this)
                    .setTitle(selectedItem.appName)
                    .setItems(options) { _, optionWhich ->
                        when (optionWhich) {
                            0 -> {
                                val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                val clip = android.content.ClipData.newPlainText("package name", selectedItem.packageName)
                                clipboard.setPrimaryClip(clip)
                                Toast.makeText(this, "Copied: ${selectedItem.packageName}", Toast.LENGTH_SHORT).show()
                            }
                            1 -> {
                                try {
                                    val intent = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                        data = Uri.parse("package:${selectedItem.packageName}")
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                    startActivity(intent)
                                } catch (e: Exception) {
                                    Toast.makeText(this, "Could not open app info", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }
                    .show()
            }
            .setNeutralButton("Clear History") { _, _ ->
                HistoryHelper.clearHistory(this)
                Toast.makeText(this, "History cleared", Toast.LENGTH_SHORT).show()
            }
            .setPositiveButton("Close", null)
            .show()
    }

    private fun showThemeSelectionDialog() {
        val sharedPref = getSharedPreferences("settings", MODE_PRIVATE)
        val currentTheme = sharedPref.getInt("theme_mode", AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        
        val themes = arrayOf(
            getString(R.string.theme_light),
            getString(R.string.theme_dark),
            getString(R.string.theme_system)
        )
        
        val themeModes = intArrayOf(
            AppCompatDelegate.MODE_NIGHT_NO,
            AppCompatDelegate.MODE_NIGHT_YES,
            AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        )
        
        var checkedItem = themeModes.indexOf(currentTheme)
        if (checkedItem == -1) checkedItem = 2 // Default to system

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.settings_theme)
            .setSingleChoiceItems(themes, checkedItem) { dialog, which ->
                val selectedMode = themeModes[which]
                sharedPref.edit().putInt("theme_mode", selectedMode).apply()
                AppCompatDelegate.setDefaultNightMode(selectedMode)
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    override fun onSupportNavigateUp(): Boolean {
        val navController = findNavController(R.id.nav_host_fragment_content_main)
        return navController.navigateUp(appBarConfiguration) || super.onSupportNavigateUp()
    }
}