package com.example.appsapp

import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat

object ShortcutHelper {

    const val EXTRA_OPEN_HISTORY = "extra_open_history"

    fun isDynamicShortcutsSupported(): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1
    }

    fun isPinShortcutSupported(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        return try {
            ShortcutManagerCompat.isRequestPinShortcutSupported(context)
        } catch (_: Throwable) {
            false
        }
    }

    fun refreshDynamicShortcuts(context: Context) {
        if (!isDynamicShortcutsSupported()) return
        try {
            val shortcuts = mutableListOf<ShortcutInfoCompat>()

            // 1. Kill All Active
            shortcuts.add(
                ShortcutInfoCompat.Builder(context, "shortcut_kill_all")
                    .setShortLabel(context.getString(R.string.shortcut_kill_all))
                    .setLongLabel(context.getString(R.string.shortcut_kill_all))
                    .setIcon(IconCompat.createWithResource(context, R.drawable.ic_battery_full))
                    .setIntent(QuickKillActivity.createKillAllIntent(context))
                    .build()
            )

            // 2. Up to 2 custom App Lists
            val lists = AppListHelper.getAppLists(context).take(2)
            lists.forEach { list ->
                val label = context.getString(R.string.shortcut_kill_list, list.name)
                shortcuts.add(
                    ShortcutInfoCompat.Builder(context, "shortcut_list_${list.id}")
                        .setShortLabel(label)
                        .setLongLabel(label)
                        .setIcon(IconCompat.createWithResource(context, R.drawable.ic_battery_full))
                        .setIntent(QuickKillActivity.createKillListIntent(context, list.id))
                        .build()
                )
            }

            // 3. History
            val historyIntent = Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                putExtra(EXTRA_OPEN_HISTORY, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            shortcuts.add(
                ShortcutInfoCompat.Builder(context, "shortcut_history")
                    .setShortLabel(context.getString(R.string.shortcut_history))
                    .setLongLabel(context.getString(R.string.shortcut_history))
                    .setIcon(IconCompat.createWithResource(context, R.drawable.ic_history))
                    .setIntent(historyIntent)
                    .build()
            )

            ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts)
        } catch (_: Throwable) {
        }
    }

    fun pinAppListShortcut(context: Context, appList: AppList) {
        if (!isPinShortcutSupported(context)) {
            Toast.makeText(
                context,
                context.getString(R.string.shortcut_pin_unsupported),
                Toast.LENGTH_LONG
            ).show()
            return
        }

        val shortcut = ShortcutInfoCompat.Builder(context, "pin_list_${appList.id}")
            .setShortLabel(appList.name)
            .setLongLabel(context.getString(R.string.shortcut_kill_list, appList.name))
            .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
            .setIntent(QuickKillActivity.createKillListIntent(context, appList.id))
            .build()

        val requested = ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
        if (requested) {
            Toast.makeText(
                context,
                context.getString(R.string.shortcut_pin_success),
                Toast.LENGTH_SHORT
            ).show()
        }
    }
}
