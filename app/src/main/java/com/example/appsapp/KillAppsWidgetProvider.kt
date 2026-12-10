package com.example.appsapp

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.widget.RemoteViews

class KillAppsWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (widgetId in appWidgetIds) {
            updateWidget(context, appWidgetManager, widgetId)
        }
    }

    companion object {
        fun updateAllWidgets(context: Context) {
            try {
                val manager = AppWidgetManager.getInstance(context)
                val component = ComponentName(context, KillAppsWidgetProvider::class.java)
                val ids = manager.getAppWidgetIds(component)
                for (id in ids) {
                    updateWidget(context, manager, id)
                }
            } catch (_: Throwable) {
            }
        }

        private fun updateWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int
        ) {
            val activeCount = try {
                RunningPackageHelper.getRunningPackages(context)
                    .count { !it.isFrozen && !it.isHidden }
            } catch (_: Throwable) {
                0
            }

            val views = RemoteViews(context.packageName, R.layout.widget_kill_apps)
            views.setTextViewText(R.id.widget_title, context.getString(R.string.widget_kill_active_title))
            views.setTextViewText(
                R.id.widget_count,
                if (activeCount > 0) {
                    context.getString(R.string.tile_kill_active_count, activeCount)
                } else {
                    context.getString(R.string.tile_kill_active_none)
                }
            )

            val intent = QuickKillActivity.createKillAllIntent(context)
            val pendingIntent = PendingIntent.getActivity(
                context,
                appWidgetId,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            views.setOnClickPendingIntent(R.id.widget_root, pendingIntent)

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }
}
