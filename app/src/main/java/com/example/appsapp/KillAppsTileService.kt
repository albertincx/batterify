package com.example.appsapp

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi

@RequiresApi(Build.VERSION_CODES.N)
class KillAppsTileService : TileService() {

    override fun onTileAdded() {
        super.onTileAdded()
        updateTileState()
    }

    override fun onStartListening() {
        super.onStartListening()
        updateTileState()
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) {
            unlockAndRun { triggerQuickKill() }
        } else {
            triggerQuickKill()
        }
    }

    private fun updateTileState() {
        val tile = qsTile ?: return
        val activeCount = try {
            RunningPackageHelper.getRunningPackages(this)
                .count { !it.isFrozen && !it.isHidden }
        } catch (_: Throwable) {
            0
        }
        val ready = FreezeManager.canFreeze(this)

        tile.state = when {
            !ready -> Tile.STATE_INACTIVE
            activeCount > 0 -> Tile.STATE_ACTIVE
            else -> Tile.STATE_INACTIVE
        }
        tile.label = getString(R.string.tile_kill_active_label)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (activeCount > 0) {
                getString(R.string.tile_kill_active_count, activeCount)
            } else {
                getString(R.string.tile_kill_active_none)
            }
        }
        tile.updateTile()
    }

    private fun triggerQuickKill() {
        val intent = QuickKillActivity.createKillAllIntent(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pendingIntent = PendingIntent.getActivity(
                this,
                2001,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            startActivityAndCollapse(pendingIntent)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    companion object {
        fun requestUpdate(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                try {
                    requestListeningState(
                        context,
                        ComponentName(context, KillAppsTileService::class.java)
                    )
                } catch (_: Throwable) {
                }
            }
        }
    }
}
