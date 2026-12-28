package com.example.devicemonitorv2.service.tile

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.net.toUri
import com.example.devicemonitorv2.DeviceMonitorApplication
import com.example.devicemonitorv2.service.MonitoringService

class OverlayTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        syncTileState()
    }

    override fun onClick() {
        super.onClick()
        val controls = (application as DeviceMonitorApplication)
            .container
            .telemetryRepository
            .controlState
            .value

        if (controls.isOverlayActive) {
            MonitoringService.sendAction(this, MonitoringService.ACTION_STOP_OVERLAY)
            updateTileAppearance(isActive = false, isLocked = false)
            return
        }

        if (Settings.canDrawOverlays(this)) {
            MonitoringService.sendAction(
                context = this,
                action = MonitoringService.ACTION_START_OVERLAY,
                promoteForeground = true,
            )
            updateTileAppearance(isActive = true, isLocked = false)
        } else {
            val permissionIntent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                "package:$packageName".toUri(),
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            launchActivityAndCollapse(permissionIntent)
        }
    }

    private fun syncTileState() {
        val controls = (application as DeviceMonitorApplication)
            .container
            .telemetryRepository
            .controlState
            .value
        updateTileAppearance(
            isActive = controls.isOverlayActive,
            isLocked = controls.isOverlayLocked,
        )
    }

    private fun updateTileAppearance(isActive: Boolean, isLocked: Boolean) {
        val tile = qsTile ?: return
        tile.state = if (isActive) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                isActive && isLocked -> "Locked"
                isActive -> "Active"
                else -> "Off"
            }
        }
        tile.updateTile()
    }

    private fun launchActivityAndCollapse(intent: Intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pendingIntent = PendingIntent.getActivity(
                this,
                REQUEST_CODE_OVERLAY_SETTINGS,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            startActivityAndCollapse(pendingIntent)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    companion object {
        private const val REQUEST_CODE_OVERLAY_SETTINGS = 3001
    }
}
