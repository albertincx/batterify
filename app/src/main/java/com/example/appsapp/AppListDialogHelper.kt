package com.example.appsapp

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.NestedScrollView
import com.google.android.material.dialog.MaterialAlertDialogBuilder

object AppListDialogHelper {

    fun showAppListsManagerDialog(context: Context, onUpdated: (() -> Unit)? = null) {
        val lists = AppListHelper.getAppLists(context)
        if (lists.isEmpty()) {
            val emptyDialog = MaterialAlertDialogBuilder(context)
                .setTitle("App Lists")
                .setMessage("No app lists created yet. You can create lists to group apps and stop them all at once.")
                .setPositiveButton("+ Create List") { _, _ ->
                    showCreateListDialog(context) {
                        showAppListsManagerDialog(context, onUpdated)
                    }
                }
                .setNegativeButton("Close", null)
                .create()
            showWithFabVerticalSync(context, emptyDialog)
            return
        }

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (8 * context.resources.displayMetrics.density).toInt()
            setPadding(0, padding, 0, padding)
        }

        val scrollView = NestedScrollView(context).apply {
            addView(container)
        }

        var dialog: AlertDialog? = null

        lists.forEach { list ->
            val activePackages = AppListHelper.getActivePackagesInList(context, list.id)
            val itemView = LayoutInflater.from(context).inflate(R.layout.item_app_list_dialog, container, false)
            val listTitleTextView = itemView.findViewById<TextView>(R.id.listTitleTextView)
            val btnViewList = itemView.findViewById<View>(R.id.btnViewList)
            val btnKillAll = itemView.findViewById<View>(R.id.btnKillAll)

            listTitleTextView.text = "${list.name} (${activePackages.size} active / ${list.packages.size} total)"

            itemView.setOnClickListener {
                dialog?.dismiss()
                showListActionsDialog(context, list, onUpdated)
            }
            btnViewList.setOnClickListener {
                dialog?.dismiss()
                showViewListDialog(context, list, onUpdated)
            }
            if (activePackages.isEmpty()) {
                btnKillAll.visibility = View.GONE
            }
            btnKillAll.setOnClickListener {
                val currentActive = AppListHelper.getActivePackagesInList(context, list.id)
                if (startFreezingActiveList(context, list, currentActive)) {
                    dialog?.dismiss()
                }
            }

            container.addView(itemView)
        }

        dialog = MaterialAlertDialogBuilder(context)
            .setTitle("App Lists")
            .setView(scrollView)
            .setPositiveButton("+ New List") { _, _ ->
                showCreateListDialog(context) {
                    showAppListsManagerDialog(context, onUpdated)
                }
            }
            .setNegativeButton("Close", null)
            .create()

        showWithFabVerticalSync(context, dialog)
    }

    fun showListActionsDialog(context: Context, appList: AppList, onUpdated: (() -> Unit)? = null) {
        val currentList = AppListHelper.getAppLists(context).find { it.id == appList.id } ?: appList
        val activePackages = AppListHelper.getActivePackagesInList(context, currentList.id)
        val actions = mutableListOf<Pair<String, () -> Unit>>(
            "View Apps (${currentList.packages.size})" to {
                showViewListDialog(context, currentList, onUpdated)
            },
            "Edit Apps (Multi-Select)" to {
                showEditListAppsDialog(context, currentList, onUpdated)
            },
            "Force Stop Active (${activePackages.size})" to {
                val currentActive = AppListHelper.getActivePackagesInList(context, currentList.id)
                startFreezingActiveList(context, currentList, currentActive)
            },
            "Rename List" to {
                showRenameListDialog(context, currentList, onUpdated)
            }
        )
        if (ShortcutHelper.isPinShortcutSupported(context)) {
            actions.add("Pin Shortcut to Home" to {
                ShortcutHelper.pinAppListShortcut(context, currentList)
            })
        }
        actions.add("Delete List" to {
            AppListHelper.deleteAppList(context, currentList.id)
            Toast.makeText(context, "Deleted list '${currentList.name}'", Toast.LENGTH_SHORT).show()
            onUpdated?.invoke()
        })

        val options = actions.map { it.first }.toTypedArray()

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(currentList.name)
            .setItems(options) { _, which ->
                actions[which].second.invoke()
            }
            .setNegativeButton("Back") { _, _ ->
                showAppListsManagerDialog(context, onUpdated)
            }
            .create()
        showWithFabVerticalSync(context, dialog)
    }

    fun showRenameListDialog(context: Context, appList: AppList, onUpdated: (() -> Unit)? = null) {
        val editText = EditText(context).apply {
            setText(appList.name)
            setSelection(appList.name.length)
            hint = "List name"
            setSingleLine()
        }
        val container = FrameLayout(context).apply {
            val padding = (16 * context.resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, padding)
            addView(editText)
        }

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle("Rename List")
            .setView(container)
            .setPositiveButton("Save") { _, _ ->
                val newName = editText.text.toString().trim()
                if (newName.isNotEmpty() && newName != appList.name) {
                    AppListHelper.renameAppList(context, appList.id, newName)
                    Toast.makeText(context, "Renamed list to '$newName'", Toast.LENGTH_SHORT).show()
                    onUpdated?.invoke()
                }
                showAppListsManagerDialog(context, onUpdated)
            }
            .setNegativeButton("Cancel") { _, _ ->
                showListActionsDialog(context, appList, onUpdated)
            }
            .create()
        showWithFabVerticalSync(context, dialog)
    }

    fun showEditListAppsDialog(context: Context, appList: AppList, onUpdated: (() -> Unit)? = null) {
        val currentList = AppListHelper.getAppLists(context).find { it.id == appList.id } ?: appList
        val selectedPackages = currentList.packages.toMutableSet()

        val installedApps = RunningPackageHelper.getAllUserPackages(context)
            .map { it.packageName to it.appName }
            .toMutableList()
        val installedSet = installedApps.map { it.first }.toSet()
        // Include any packages already in the list that weren't in user packages
        selectedPackages.forEach { pkg ->
            if (pkg !in installedSet) {
                installedApps.add(pkg to RunningPackageHelper.getApplicationLabel(context, pkg))
            }
        }

        val sortedApps = installedApps.sortedWith(
            compareByDescending<Pair<String, String>> { it.first in selectedPackages }
                .thenBy { it.second.lowercase() }
        )

        if (sortedApps.isEmpty()) {
            Toast.makeText(context, "No apps available", Toast.LENGTH_SHORT).show()
            return
        }

        val labels = sortedApps.map { (pkg, name) -> "$name\n$pkg" }.toTypedArray()
        val checkedItems = BooleanArray(sortedApps.size) { index ->
            sortedApps[index].first in selectedPackages
        }

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle("Edit '${currentList.name}'")
            .setMultiChoiceItems(labels, checkedItems) { _, which, isChecked ->
                val pkg = sortedApps[which].first
                if (isChecked) {
                    selectedPackages.add(pkg)
                } else {
                    selectedPackages.remove(pkg)
                }
            }
            .setPositiveButton("Save") { _, _ ->
                AppListHelper.setPackagesInList(context, currentList.id, selectedPackages)
                Toast.makeText(
                    context,
                    "Saved ${selectedPackages.size} apps in '${currentList.name}'",
                    Toast.LENGTH_SHORT
                ).show()
                onUpdated?.invoke()
                showViewListDialog(context, currentList.copy(packages = selectedPackages), onUpdated)
            }
            .setNegativeButton("Cancel") { _, _ ->
                showViewListDialog(context, currentList, onUpdated)
            }
            .create()
        showWithFabVerticalSync(context, dialog)
    }

    fun showViewListDialog(context: Context, appList: AppList, onUpdated: (() -> Unit)? = null) {
        val currentList = AppListHelper.getAppLists(context).find { it.id == appList.id } ?: appList
        val activeSet = AppListHelper.getActivePackagesInList(context, currentList.id).toSet()

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (8 * context.resources.displayMetrics.density).toInt()
            setPadding(0, padding, 0, padding)
        }

        val emptyTextView = TextView(context).apply {
            text = "No apps in this list."
            val padding = (16 * context.resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, padding)
            visibility = if (currentList.packages.isEmpty()) View.VISIBLE else View.GONE
        }
        container.addView(emptyTextView)

        val sortedPackages = currentList.packages
            .map { pkg -> pkg to RunningPackageHelper.getApplicationLabel(context, pkg) }
            .sortedBy { it.second.lowercase() }

        sortedPackages.forEach { (pkg, appName) ->
            val itemView = LayoutInflater.from(context).inflate(R.layout.item_app_list_package, container, false)
            val appNameTextView = itemView.findViewById<TextView>(R.id.appNameTextView)
            val packageNameTextView = itemView.findViewById<TextView>(R.id.packageNameTextView)
            val btnRemove = itemView.findViewById<View>(R.id.btnRemoveFromList)

            val status = when {
                !RunningPackageHelper.isPackageInstalled(context, pkg) -> "Not installed"
                activeSet.contains(pkg) -> "Running"
                else -> "Stopped"
            }

            appNameTextView.text = appName
            packageNameTextView.text = "$pkg • $status"

            btnRemove.setOnClickListener {
                AppListHelper.removePackageFromList(context, currentList.id, pkg)
                container.removeView(itemView)
                val remaining = AppListHelper.getAppLists(context).find { it.id == currentList.id }?.packages?.size ?: 0
                if (remaining == 0) {
                    emptyTextView.visibility = View.VISIBLE
                }
                Toast.makeText(context, "Removed '$appName' from '${currentList.name}'", Toast.LENGTH_SHORT).show()
                onUpdated?.invoke()
            }

            container.addView(itemView)
        }

        val scrollView = NestedScrollView(context).apply {
            addView(container)
        }

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle("${currentList.name} (${currentList.packages.size})")
            .setView(scrollView)
            .setPositiveButton("Kill All") { _, _ ->
                val currentActive = AppListHelper.getActivePackagesInList(context, currentList.id)
                startFreezingActiveList(context, currentList, currentActive)
            }
            .setNeutralButton("Edit Apps") { _, _ ->
                showEditListAppsDialog(context, currentList, onUpdated)
            }
            .setNegativeButton("Back") { _, _ ->
                showAppListsManagerDialog(context, onUpdated)
            }
            .create()
        showWithFabVerticalSync(context, dialog)
    }

    private fun startFreezingActiveList(context: Context, appList: AppList, activePackages: List<String>): Boolean {
        if (activePackages.isEmpty()) {
            Toast.makeText(context, "No active apps in '${appList.name}'", Toast.LENGTH_SHORT).show()
            return false
        }
        return FreezeManager.startFreezing(
            context = context,
            packageNames = activePackages,
            startToastMessage = "Stopping ${activePackages.size} apps in '${appList.name}'..."
        )
    }

    fun showCreateListDialog(context: Context, onCreated: ((AppList) -> Unit)? = null) {
        val editText = EditText(context).apply {
            hint = "List name (e.g. Games, Work)"
            setSingleLine()
        }
        val container = FrameLayout(context).apply {
            val padding = (16 * context.resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, padding)
            addView(editText)
        }

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle("Create App List")
            .setView(container)
            .setPositiveButton("Create & Pick Apps") { _, _ ->
                val name = editText.text.toString().trim()
                if (name.isNotEmpty()) {
                    val newList = AppListHelper.createAppList(context, name)
                    Toast.makeText(context, "Created list '${newList.name}'", Toast.LENGTH_SHORT).show()
                    showEditListAppsDialog(context, newList) {
                        onCreated?.invoke(newList)
                    }
                }
            }
            .setNeutralButton("Create Empty") { _, _ ->
                val name = editText.text.toString().trim()
                if (name.isNotEmpty()) {
                    val newList = AppListHelper.createAppList(context, name)
                    Toast.makeText(context, "Created list '${newList.name}'", Toast.LENGTH_SHORT).show()
                    onCreated?.invoke(newList)
                }
            }
            .setNegativeButton("Cancel", null)
            .create()
        showWithFabVerticalSync(context, dialog)
    }

    fun showAddToListDialog(context: Context, packageName: String, appName: String, onDone: (() -> Unit)? = null) {
        val lists = AppListHelper.getAppLists(context)
        val options = mutableListOf<String>()
        options.add("+ Create new list")
        lists.forEach { options.add(it.name) }

        val checkedItems = BooleanArray(options.size)
        for (i in lists.indices) {
            checkedItems[i + 1] = lists[i].packages.contains(packageName)
        }

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle("Add '$appName' to list")
            .setMultiChoiceItems(options.toTypedArray(), checkedItems) { dialog, which, _ ->
                if (which == 0) {
                    (dialog as AlertDialog).dismiss()
                    showCreateListDialog(context) { newList ->
                        AppListHelper.addPackageToList(context, newList.id, packageName)
                        Toast.makeText(context, "Added to '${newList.name}'", Toast.LENGTH_SHORT).show()
                        onDone?.invoke()
                    }
                } else {
                    val targetList = lists[which - 1]
                    AppListHelper.togglePackageInList(context, targetList.id, packageName)
                }
            }
            .setPositiveButton("Done") { _, _ ->
                onDone?.invoke()
            }
            .create()
        showWithFabVerticalSync(context, dialog)
    }

    private fun showWithFabVerticalSync(context: Context, dialog: AlertDialog) {
        val offsetY = getFabVerticalOffset(context)
        if (offsetY != null) {
            dialog.window?.let { window ->
                val params = window.attributes
                params.gravity = Gravity.CENTER
                params.y = offsetY
                window.attributes = params
            }
        }
        dialog.show()
    }

    private fun getFabVerticalOffset(context: Context): Int? {
        val fab = findActivity(context)?.findViewById<View>(R.id.fabAppLists)
        val parent = fab?.parent as? View
        if (fab != null && parent != null && fab.visibility == View.VISIBLE && fab.height > 0 && parent.height > 0) {
            val fabCenterY = fab.y + fab.height / 2f
            val parentCenterY = parent.height / 2f
            return (fabCenterY - parentCenterY).toInt()
        }
        val prefs = context.getSharedPreferences("batterify_prefs", Context.MODE_PRIVATE)
        return if (prefs.contains("in_app_lists_button_offset_y")) {
            prefs.getInt("in_app_lists_button_offset_y", 0)
        } else {
            null
        }
    }

    private tailrec fun findActivity(context: Context): Activity? = when (context) {
        is Activity -> context
        is ContextWrapper -> findActivity(context.baseContext)
        else -> null
    }
}
