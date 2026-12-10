package com.example.appsapp.ui.running

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.appsapp.FreezeAccessibilityService
import com.example.appsapp.FreezeStatusObserver
import com.example.appsapp.RunningPackageHelper
import com.example.appsapp.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class RunningPackagesFragment : Fragment() {

    private lateinit var recyclerView: RecyclerView
    private lateinit var refreshButton: Button
    private lateinit var freezeButton: Button
    private lateinit var copyButton: Button
    private lateinit var listsButton: Button
    private lateinit var accessibilityButton: Button
    private lateinit var usageStatsButton: Button
    private lateinit var appInfoButton: Button
    private lateinit var selectAllCheckBox: CheckBox
    private lateinit var tabLayout: TabLayout
    private lateinit var filterEditText: EditText
    private lateinit var filterButton: Button
    private lateinit var hideGoogleCheckBox: CheckBox
    private lateinit var nonPlayStoreCheckBox: CheckBox
    private lateinit var adapter: RunningPackagesAdapter
    private var isInitialLoad = true
    private var isUpdatingFilterUi = false

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        val root = inflater.inflate(R.layout.fragment_running_packages, container, false)

        recyclerView = root.findViewById(R.id.runningPackagesRecyclerView)
        refreshButton = root.findViewById(R.id.refresh_button)
        freezeButton = root.findViewById(R.id.freeze_button)
        copyButton = root.findViewById(R.id.copy_selected_button)
        listsButton = root.findViewById(R.id.lists_button)
        accessibilityButton = root.findViewById(R.id.accessibility_button)
        usageStatsButton = root.findViewById(R.id.usage_stats_button)
        appInfoButton = root.findViewById(R.id.app_info_button)
        selectAllCheckBox = root.findViewById(R.id.selectAllCheckBox)
        tabLayout = root.findViewById(R.id.tabLayout)
        filterEditText = root.findViewById(R.id.filterEditText)
        filterButton = root.findViewById(R.id.filter_button)
        hideGoogleCheckBox = root.findViewById(R.id.hideGoogleCheckBox)
        nonPlayStoreCheckBox = root.findViewById(R.id.nonPlayStoreCheckBox)

        listsButton.setOnClickListener {
            com.example.appsapp.AppListDialogHelper.showAppListsManagerDialog(requireContext())
        }
        updateListsButtonVisibility()

        recyclerView.layoutManager = LinearLayoutManager(context)

        refreshButton.setOnClickListener {
            loadRunningPackages()
        }

        freezeButton.setOnClickListener {
            freezeSelectedPackages()
        }

        copyButton.setOnClickListener {
            copySelectedPackages()
        }

        filterButton.setOnClickListener {
            applyCurrentFilter()
        }

        hideGoogleCheckBox.setOnCheckedChangeListener { _, isChecked ->
            if (!isUpdatingFilterUi && ::adapter.isInitialized) {
                val currentTab = tabLayout.selectedTabPosition
                saveHideGoogleForTab(currentTab, isChecked)
                adapter.setHideGoogle(isChecked)
            }
        }

        nonPlayStoreCheckBox.setOnCheckedChangeListener { _, isChecked ->
            if (!isUpdatingFilterUi && ::adapter.isInitialized) {
                val currentTab = tabLayout.selectedTabPosition
                saveNonPlayStoreForTab(currentTab, isChecked)
                adapter.setNonPlayStoreOnly(isChecked)
            }
        }

        accessibilityButton.setOnClickListener {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            startActivity(intent)
        }

        usageStatsButton.setOnClickListener {
            val intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
            startActivity(intent)
        }

        appInfoButton.setOnClickListener {
            openAppInfo(requireContext().packageName)
        }

        selectAllCheckBox.setOnCheckedChangeListener { _, isChecked ->
            if (::adapter.isInitialized) {
                adapter.selectAll(isChecked)
            }
        }

        tabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab?) {
                if (::adapter.isInitialized) {
                    val position = tab?.position ?: 0
                    adapter.updateFilter(position)
                    
                    val filterLayout = root.findViewById<View>(R.id.filter_layout)
                    if (position == 2) {
                        val savedFilter = getSavedFilterForTab(position)
                        val savedHideGoogle = getSavedHideGoogleForTab(position)
                        val savedNonPlayStore = getSavedNonPlayStoreForTab(position)
                        filterEditText.setText(savedFilter)
                        isUpdatingFilterUi = true
                        hideGoogleCheckBox.isChecked = savedHideGoogle
                        nonPlayStoreCheckBox.isChecked = savedNonPlayStore
                        isUpdatingFilterUi = false
                        adapter.setFilter(savedFilter, savedHideGoogle, savedNonPlayStore)
                        filterLayout.visibility = View.VISIBLE
                    } else {
                        adapter.setFilter("", false, false)
                        filterLayout.visibility = View.GONE
                    }

                    root.findViewById<View>(R.id.controls_layout).visibility = View.VISIBLE
                    root.findViewById<View>(R.id.bottom_buttons).visibility = View.VISIBLE
                    selectAllCheckBox.visibility = if (position == 1) View.GONE else View.VISIBLE
                    if (position == 1 || position == 2) { // Hidden or Installed
                        loadAllUserPackages()
                    }
                    updateFreezeButtonVisibility()
                }
            }
            override fun onTabUnselected(tab: TabLayout.Tab?) {}
            override fun onTabReselected(tab: TabLayout.Tab?) {}
        })

        loadRunningPackages()
        updatePermissionStatuses()
        observeFreezeStatus()

        return root
    }

    private fun applyCurrentFilter() {
        if (::adapter.isInitialized) {
            val filter = filterEditText.text.toString()
            val hideGoogle = hideGoogleCheckBox.isChecked
            val nonPlayStoreOnly = nonPlayStoreCheckBox.isChecked
            val currentTab = tabLayout.selectedTabPosition
            saveFilterForTab(currentTab, filter)
            saveHideGoogleForTab(currentTab, hideGoogle)
            saveNonPlayStoreForTab(currentTab, nonPlayStoreOnly)
            adapter.setFilter(filter, hideGoogle, nonPlayStoreOnly)
        }
    }

    private fun saveFilterForTab(tabIndex: Int, filter: String) {
        val prefs = requireContext().getSharedPreferences("tab_filters", Context.MODE_PRIVATE)
        prefs.edit().putString("filter_tab_$tabIndex", filter).apply()
    }

    private fun getSavedFilterForTab(tabIndex: Int): String {
        val prefs = requireContext().getSharedPreferences("tab_filters", Context.MODE_PRIVATE)
        return prefs.getString("filter_tab_$tabIndex", "") ?: ""
    }

    private fun saveHideGoogleForTab(tabIndex: Int, hideGoogle: Boolean) {
        val prefs = requireContext().getSharedPreferences("tab_filters", Context.MODE_PRIVATE)
        prefs.edit().putBoolean("hide_google_tab_$tabIndex", hideGoogle).apply()
    }

    private fun getSavedHideGoogleForTab(tabIndex: Int): Boolean {
        val prefs = requireContext().getSharedPreferences("tab_filters", Context.MODE_PRIVATE)
        return prefs.getBoolean("hide_google_tab_$tabIndex", false)
    }

    private fun saveNonPlayStoreForTab(tabIndex: Int, nonPlayStoreOnly: Boolean) {
        val prefs = requireContext().getSharedPreferences("tab_filters", Context.MODE_PRIVATE)
        prefs.edit().putBoolean("non_play_store_tab_$tabIndex", nonPlayStoreOnly).apply()
    }

    private fun getSavedNonPlayStoreForTab(tabIndex: Int): Boolean {
        val prefs = requireContext().getSharedPreferences("tab_filters", Context.MODE_PRIVATE)
        return prefs.getBoolean("non_play_store_tab_$tabIndex", false)
    }

    private fun observeFreezeStatus() {
        viewLifecycleOwner.lifecycleScope.launch {
            FreezeStatusObserver.frozenPackages.collectLatest { packageName ->
                if (::adapter.isInitialized) {
                    val pos = adapter.updatePackageFrozen(packageName)
                    if (pos != -1) {
                        android.util.Log.d("RunningPackages", "Marked $packageName as frozen in UI")
                    }
                    updateFreezeButtonVisibility()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        updatePermissionStatuses()
        updateListsButtonVisibility()
    }

    private fun updateListsButtonVisibility() {
        val prefs = requireContext().getSharedPreferences("batterify_prefs", Context.MODE_PRIVATE)
        val inAppButtonEnabled = prefs.getBoolean("show_in_app_lists_button", true)
        listsButton.visibility = if (inAppButtonEnabled) View.GONE else View.VISIBLE
    }

    private fun updatePermissionStatuses() {
        val accessibilityEnabled = FreezeAccessibilityService.isEnabled(requireContext())
        if (accessibilityEnabled) {
            accessibilityButton.text = "Access On"
            accessibilityButton.setTextColor(resources.getColor(android.R.color.holo_green_dark, null))
        } else {
            accessibilityButton.text = "Access Off"
            accessibilityButton.setTextColor(resources.getColor(android.R.color.holo_red_dark, null))
        }

        val usageStatsEnabled = RunningPackageHelper.hasUsageStatsPermission(requireContext())
        if (usageStatsEnabled) {
            usageStatsButton.text = "Stats On"
            usageStatsButton.setTextColor(resources.getColor(android.R.color.holo_green_dark, null))
        } else {
            usageStatsButton.text = "Stats Off"
            usageStatsButton.setTextColor(resources.getColor(android.R.color.holo_red_dark, null))
        }
    }

    private fun loadRunningPackages() {
        val runningPackages = RunningPackageHelper.getRunningPackages(requireContext()).toMutableList()
        adapter = RunningPackagesAdapter(
            requireContext(), 
            runningPackages,
            onKillClick = { runningPackage ->
                runningPackage.isSelected = true
                adapter.notifyDataSetChanged()
                updateFreezeButtonVisibility()
                freezeSelectedPackages(true)
            },
            onInfoClick = { runningPackage ->
                openAppInfo(runningPackage.packageName)
            },
            onSelectionChanged = {
                updateFreezeButtonVisibility()
            }
        )
        recyclerView.adapter = adapter
        val currentTab = tabLayout.selectedTabPosition
        selectAllCheckBox.visibility = if (currentTab == 1) View.GONE else View.VISIBLE
        adapter.updateFilter(currentTab)
        
        // Re-apply saved filter for Installed tab only (other tabs don't show the filter UI)
        if (currentTab == 2) {
            val savedFilter = getSavedFilterForTab(currentTab)
            val savedHideGoogle = getSavedHideGoogleForTab(currentTab)
            val savedNonPlayStore = getSavedNonPlayStoreForTab(currentTab)
            filterEditText.setText(savedFilter)
            isUpdatingFilterUi = true
            hideGoogleCheckBox.isChecked = savedHideGoogle
            nonPlayStoreCheckBox.isChecked = savedNonPlayStore
            isUpdatingFilterUi = false
            adapter.setFilter(savedFilter, savedHideGoogle, savedNonPlayStore)
        } else {
            adapter.setFilter("", false, false)
        }
        updateFreezeButtonVisibility()
        
        if (currentTab == 1 || currentTab == 2) {
            loadAllUserPackages()
        }

        if (isInitialLoad) {
            if (!adapter.hasActivePackages()) {
                showNoActiveAppsDialog()
            }
            isInitialLoad = false
        }
    }

    private fun loadAllUserPackages() {
        viewLifecycleOwner.lifecycleScope.launch {
            val ctx = context ?: return@launch
            val userPackages = withContext(Dispatchers.IO) {
                RunningPackageHelper.getAllUserPackages(ctx)
            }
            if (::adapter.isInitialized) {
                adapter.setUserPackages(userPackages)
                updateFreezeButtonVisibility()
            }
        }
    }

    private fun updateFreezeButtonVisibility() {
        if (::adapter.isInitialized) {
            val selectedCount = adapter.getSelectedPackages().size
            val hasSelected = selectedCount > 0
            freezeButton.visibility = if (hasSelected) View.VISIBLE else View.GONE
            freezeButton.text = if (hasSelected) "⚡ Kill ($selectedCount)" else "Force Kill"
            copyButton.visibility = if (hasSelected) View.VISIBLE else View.GONE
        }
    }

    private fun showNoActiveAppsDialog() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("No Active Apps")
            .setMessage("All applications are already optimized. There are no active processes to stop.")
            .setPositiveButton("Close App") { _, _ ->
                requireActivity().finish()
            }
            .setNegativeButton("Continue") { dialog, _ ->
                dialog.dismiss()
            }
            .setCancelable(false)
            .show()
    }

    private fun freezeSelectedPackages(isMenuFreeze: Boolean = false) {
        val selected = adapter.getSelectedPackages()
        if (selected.isEmpty()) {
            Toast.makeText(context, "No apps selected", Toast.LENGTH_SHORT).show()
            return
        }

        val packageNames = selected.map { it.packageName }
        com.example.appsapp.FreezeManager.startFreezing(
            context = requireContext(),
            packageNames = packageNames,
            isMenuFreeze = isMenuFreeze,
            startToastMessage = "Stopping ${selected.size} apps..."
        )
    }

    private fun openAppInfo(packageName: String) {
        try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = android.net.Uri.parse("package:$packageName")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            requireContext().startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(context, "Could not open app info", Toast.LENGTH_SHORT).show()
        }
    }

    private fun copySelectedPackages() {
        if (::adapter.isInitialized) {
            val selected = adapter.getSelectedPackages()
            if (selected.isNotEmpty()) {
                val packageNames = selected.joinToString("\n") { it.packageName }
                val textToCopy = "Tell me which of these packages are safe to force stop:\n$packageNames"
                val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                val clip = android.content.ClipData.newPlainText("package names", textToCopy)
                clipboard.setPrimaryClip(clip)
                Toast.makeText(context, "Copied ${selected.size} package names", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
