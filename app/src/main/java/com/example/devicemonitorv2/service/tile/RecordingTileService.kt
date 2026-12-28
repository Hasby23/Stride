package com.example.devicemonitorv2.service.tile

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.example.devicemonitorv2.DeviceMonitorApplication
import com.example.devicemonitorv2.service.MonitoringService

class RecordingTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        syncTileState()
    }

    override fun onClick() {
        super.onClick()
        val isRecording = (application as DeviceMonitorApplication)
            .container
            .telemetryRepository
            .controlState
            .value
            .isRecording

        if (isRecording) {
            MonitoringService.sendAction(this, MonitoringService.ACTION_STOP_RECORDING)
            updateTileAppearance(isRecording = false)
        } else {
            MonitoringService.sendAction(
                context = this,
                action = MonitoringService.ACTION_START_RECORDING,
                promoteForeground = true,
            )
            updateTileAppearance(isRecording = true)
        }
    }

    private fun syncTileState() {
        val isRecording = (application as DeviceMonitorApplication)
            .container
            .telemetryRepository
            .controlState
            .value
            .isRecording
        updateTileAppearance(isRecording = isRecording)
    }

    private fun updateTileAppearance(isRecording: Boolean) {
        val tile = qsTile ?: return
        tile.state = if (isRecording) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (isRecording) "Recording" else "Ready"
        }
        tile.updateTile()
    }
}
