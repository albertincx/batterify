package com.example.appsapp

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder

object AppListDialogHelper {

    fun showAppListsManagerDialog(context: Context, onUpdated: (() -> Unit)? = null) {
        val lists = AppListHelper.getAppLists(context)
        if (lists.isEmpty()) {
            MaterialAlertDialogBuilder(context)
                .setTitle("App Lists")
                .setMessage("No app lists created yet. You can create lists to group apps and stop them all at once.")
                .setPositiveButton("+ Create List") { _, _ ->
                    showCreateListDialog(context) {
                        showAppListsManagerDialog(context, onUpdated)
                    }
                }
                .setNegativeButton("Close", null)
                .show()
            return
        }

        val items = lists.map { list ->
            val active = AppListHelper.getActivePackagesInList(context, list.id)
            "${list.name} (${active.size} active / ${list.packages.size} total)"
        }.toTypedArray()

        MaterialAlertDialogBuilder(context)
            .setTitle("App Lists")
            .setItems(items) { _, which ->
                val selectedList = lists[which]
                showListActionsDialog(context, selectedList, onUpdated)
            }
            .setPositiveButton("+ New List") { _, _ ->
                showCreateListDialog(context) {
                    showAppListsManagerDialog(context, onUpdated)
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    fun showListActionsDialog(context: Context, appList: AppList, onUpdated: (() -> Unit)? = null) {
        val activePackages = AppListHelper.getActivePackagesInList(context, appList.id)
        val options = arrayOf(
            "Force Stop Active (${activePackages.size})",
            "Delete List"
        )

        MaterialAlertDialogBuilder(context)
            .setTitle(appList.name)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        if (activePackages.isEmpty()) {
                            Toast.makeText(context, "No active apps in '${appList.name}'", Toast.LENGTH_SHORT).show()
                        } else {
                            if (!FreezeAccessibilityService.isEnabled(context)) {
                                Toast.makeText(context, "Please enable Accessibility Service first", Toast.LENGTH_LONG).show()
                                val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                context.startActivity(intent)
                            } else {
                                Toast.makeText(context, "Stopping ${activePackages.size} apps in '${appList.name}'...", Toast.LENGTH_SHORT).show()
                                FreezeAccessibilityService.startFreezing(context, activePackages)
                            }
                        }
                    }
                    1 -> {
                        AppListHelper.deleteAppList(context, appList.id)
                        Toast.makeText(context, "Deleted list '${appList.name}'", Toast.LENGTH_SHORT).show()
                        onUpdated?.invoke()
                    }
                }
            }
            .setNegativeButton("Back") { _, _ ->
                showAppListsManagerDialog(context, onUpdated)
            }
            .show()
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

        MaterialAlertDialogBuilder(context)
            .setTitle("Create App List")
            .setView(container)
            .setPositiveButton("Create") { _, _ ->
                val name = editText.text.toString().trim()
                if (name.isNotEmpty()) {
                    val newList = AppListHelper.createAppList(context, name)
                    Toast.makeText(context, "Created list '${newList.name}'", Toast.LENGTH_SHORT).show()
                    onCreated?.invoke(newList)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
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

        MaterialAlertDialogBuilder(context)
            .setTitle("Add '$appName' to list")
            .setMultiChoiceItems(options.toTypedArray(), checkedItems) { dialog, which, _ ->
                if (which == 0) {
                    (dialog as androidx.appcompat.app.AlertDialog).dismiss()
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
            .show()
    }
}
