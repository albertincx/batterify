package com.example.appsapp

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

class QuickKillActivity : Activity() {

    companion object {
        const val ACTION_KILL_ALL_ACTIVE = "dev.safiullin.batterify.ACTION_KILL_ALL_ACTIVE"
        const val ACTION_KILL_LIST = "dev.safiullin.batterify.ACTION_KILL_LIST"
        const val EXTRA_LIST_ID = "extra_list_id"

        fun createKillAllIntent(context: Context): Intent {
            return Intent(context, QuickKillActivity::class.java).apply {
                action = ACTION_KILL_ALL_ACTIVE
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        }

        fun createKillListIntent(context: Context, listId: String): Intent {
            return Intent(context, QuickKillActivity::class.java).apply {
                action = ACTION_KILL_LIST
                putExtra(EXTRA_LIST_ID, listId)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        when (intent?.action) {
            ACTION_KILL_LIST -> {
                val listId = intent.getStringExtra(EXTRA_LIST_ID)
                val appList = listId?.let { id ->
                    AppListHelper.getAppLists(this).find { it.id == id }
                }
                if (appList == null) {
                    Toast.makeText(this, "App list not found", Toast.LENGTH_SHORT).show()
                } else {
                    val active = AppListHelper.getActivePackagesInList(this, appList.id)
                    if (active.isEmpty()) {
                        Toast.makeText(this, "No active apps in '${appList.name}'", Toast.LENGTH_SHORT).show()
                    } else {
                        FreezeManager.startFreezing(
                            context = this,
                            packageNames = active,
                            startToastMessage = "Stopping ${active.size} apps in '${appList.name}'..."
                        )
                    }
                }
            }
            else -> {
                val activePackages = RunningPackageHelper.getRunningPackages(this)
                    .filter { !it.isFrozen && !it.isHidden }
                    .map { it.packageName }
                if (activePackages.isEmpty()) {
                    Toast.makeText(this, "No active apps to stop", Toast.LENGTH_SHORT).show()
                } else {
                    FreezeManager.startFreezing(
                        context = this,
                        packageNames = activePackages,
                        startToastMessage = "Stopping ${activePackages.size} apps..."
                    )
                }
            }
        }

        finish()
    }
}
