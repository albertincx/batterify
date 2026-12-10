package com.example.appsapp

import android.annotation.SuppressLint
import android.content.Intent
import android.content.res.Resources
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
import com.example.appsapp.databinding.ActivityMainBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class MainActivity : AppCompatActivity() {

    private lateinit var appBarConfiguration: AppBarConfiguration
    private lateinit var binding: ActivityMainBinding
    private var wrappedResources: Resources? = null
    private var mainContentInitialized = false

    override fun getResources(): Resources {
        val base = super.getResources()
        val current = wrappedResources
        if (current != null) return current
        return LocalTranslationManager.wrapResources(base).also { wrappedResources = it }
    }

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
        LocalTranslationManager.installViewTranslationFactory(this)
        super.onCreate(savedInstanceState)
        BackupHelper.autoRestoreIfNeeded(this)

        if (LocalTranslationManager.shouldPrepareTranslations(this)) {
            setContentView(R.layout.layout_translation_loading)
            LocalTranslationManager.prepareTranslationsIfSupported(this) {
                if (!isFinishing && !isDestroyed) {
                    initMainContent()
                }
            }
        } else {
            initMainContent()
        }
    }

    private fun initMainContent() {
        if (mainContentInitialized) return
        mainContentInitialized = true

        if (isFirstLaunch()) {
            showFirstLaunchDialog()
        } else {
            showWhatsNewIfNeeded()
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
        ShortcutHelper.refreshDynamicShortcuts(this)
        KillAppsWidgetProvider.updateAllWidgets(this)
        UpdateChecker.checkForUpdatesIfNeeded(this)

        if (intent?.getBooleanExtra(ShortcutHelper.EXTRA_OPEN_HISTORY, false) == true) {
            intent.removeExtra(ShortcutHelper.EXTRA_OPEN_HISTORY)
            HistoryDialogHelper.show(this)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(ShortcutHelper.EXTRA_OPEN_HISTORY, false)) {
            intent.removeExtra(ShortcutHelper.EXTRA_OPEN_HISTORY)
            if (mainContentInitialized) {
                HistoryDialogHelper.show(this)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupFloatingListsButton() {
        val fab = binding.appBarMain.fabAppLists
        val prefs = getSharedPreferences("batterify_prefs", MODE_PRIVATE)
        val isEnabled = prefs.getBoolean("show_in_app_lists_button", true)
        fab.visibility = if (isEnabled) View.VISIBLE else View.GONE

        fab.post {
            val parentHeight = (fab.parent as? View)?.height ?: 0
            val savedY = prefs.getFloat("in_app_lists_button_y", -1f)
            if (savedY >= 0f) {
                val minY = binding.appBarMain.toolbar.bottom.toFloat()
                val maxY = parentHeight - fab.height.toFloat()
                if (maxY > minY) {
                    fab.y = savedY.coerceIn(minY, maxY)
                }
            }
            if (parentHeight > 0 && fab.height > 0) {
                val offsetY = ((fab.y + fab.height / 2f) - (parentHeight / 2f)).toInt()
                prefs.edit().putInt("in_app_lists_button_offset_y", offsetY).apply()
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
                        val parentHeight = (view.parent as? View)?.height ?: 0
                        val editor = prefs.edit().putFloat("in_app_lists_button_y", view.y)
                        if (parentHeight > 0 && view.height > 0) {
                            val offsetY = ((view.y + view.height / 2f) - (parentHeight / 2f)).toInt()
                            editor.putInt("in_app_lists_button_offset_y", offsetY)
                        }
                        editor.apply()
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
                showWhatsNewIfNeeded()
            }
            .setNeutralButton("Privacy Policy") { _, _ ->
                showPrivacyPolicyDialog {
                    showFirstLaunchDialog()
                }
            }
            .setNegativeButton("Cancel") { _, _ ->
                finish()
            }
            .setCancelable(false)
            .show()
    }

    private fun shouldShowWhatsNew(): Boolean {
        val sharedPref = getPreferences(MODE_PRIVATE)
        val lastSeenVersion = sharedPref.getString("last_seen_changelog_version", null)
        return lastSeenVersion != BuildConfig.VERSION_NAME
    }

    private fun markWhatsNewSeen() {
        val sharedPref = getPreferences(MODE_PRIVATE)
        sharedPref.edit()
            .putString("last_seen_changelog_version", BuildConfig.VERSION_NAME)
            .apply()
    }

    private fun showWhatsNewIfNeeded() {
        if (!shouldShowWhatsNew()) return

        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.whats_new_title, BuildConfig.VERSION_NAME))
            .setMessage(getString(R.string.whats_new_body))
            .setPositiveButton(R.string.whats_new_ok) { dialog, _ ->
                markWhatsNewSeen()
                dialog.dismiss()
            }
            .setCancelable(false)
            .show()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.main, menu)
        LocalTranslationManager.translateMenu(
            this,
            menu,
            mapOf(
                R.id.action_history to R.string.menu_history,
                R.id.action_settings to R.string.action_settings,
                R.id.action_permission_info to R.string.menu_permission_info,
                R.id.action_policy to R.string.privacy_policy_title
            )
        )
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
                HistoryDialogHelper.show(this)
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
                showPrivacyPolicyDialog()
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

    private fun showPrivacyPolicyDialog(onDismiss: (() -> Unit)? = null) {
        val view = layoutInflater.inflate(R.layout.dialog_privacy_policy, null)
        val btnOpenSourceCode = view.findViewById<View>(R.id.btnOpenSourceCode)

        btnOpenSourceCode.setOnClickListener {
            try {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(getString(R.string.privacy_policy_source_url)))
                startActivity(intent)
            } catch (e: Exception) {
                Toast.makeText(this, "Unable to open browser", Toast.LENGTH_SHORT).show()
            }
        }

        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.privacy_policy_title)
            .setView(view)
            .setPositiveButton("Close", null)

        if (onDismiss != null) {
            builder.setOnDismissListener { onDismiss() }
        }

        builder.show()
    }

    private fun showSettingsDialog() {
        SettingsDialogHelper.show(
            activity = this,
            onInAppListsButtonChanged = { isChecked ->
                binding.appBarMain.fabAppLists.visibility = if (isChecked) View.VISIBLE else View.GONE
                findViewById<View>(R.id.lists_button)?.visibility = if (isChecked) View.GONE else View.VISIBLE
            },
            onExportRequested = {
                exportConfigLauncher.launch("batterify-settings.json")
            },
            onImportRequested = {
                importConfigLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
            }
        )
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

    override fun onSupportNavigateUp(): Boolean {
        if (!mainContentInitialized) return super.onSupportNavigateUp()
        val navController = findNavController(R.id.nav_host_fragment_content_main)
        return navController.navigateUp(appBarConfiguration) || super.onSupportNavigateUp()
    }
}