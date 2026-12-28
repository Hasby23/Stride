package com.example.devicemonitorv2.data.repository

import com.example.devicemonitorv2.domain.model.MonitoringControlState
import com.example.devicemonitorv2.domain.model.ShizukuState
import com.example.devicemonitorv2.domain.model.TelemetryAlert
import com.example.devicemonitorv2.domain.model.TelemetrySnapshot
import com.example.devicemonitorv2.data.source.ShizukuDataSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

interface TelemetryRepository {
    val liveTelemetry: StateFlow<TelemetrySnapshot>
    val recentFpsHistory: StateFlow<List<Int>>
    val controlState: StateFlow<MonitoringControlState>
    val shizukuState: StateFlow<ShizukuState>
    val activeAlert: StateFlow<TelemetryAlert?>

    fun publishTelemetry(snapshot: TelemetrySnapshot)
    fun setOverlayActive(active: Boolean)
    fun setOverlayLocked(locked: Boolean)
    fun setRecordingState(recording: Boolean, startedAtMillis: Long? = null)
    fun setPinnedPackage(packageName: String?)
    fun setActiveAlert(alert: TelemetryAlert?)
    fun requestShizukuPermission()
    fun refreshShizukuPermission()
}

class DefaultTelemetryRepository(
    private val shizukuDataSource: ShizukuDataSource,
) : TelemetryRepository {

    private val _liveTelemetry = MutableStateFlow(TelemetrySnapshot())
    override val liveTelemetry: StateFlow<TelemetrySnapshot> = _liveTelemetry.asStateFlow()

    private val _recentFpsHistory = MutableStateFlow<List<Int>>(emptyList())
    override val recentFpsHistory: StateFlow<List<Int>> = _recentFpsHistory.asStateFlow()

    private val _controlState = MutableStateFlow(MonitoringControlState())
    override val controlState: StateFlow<MonitoringControlState> = _controlState.asStateFlow()

    override val shizukuState: StateFlow<ShizukuState> = shizukuDataSource.state

    private val _activeAlert = MutableStateFlow<TelemetryAlert?>(null)
    override val activeAlert: StateFlow<TelemetryAlert?> = _activeAlert.asStateFlow()

    override fun publishTelemetry(snapshot: TelemetrySnapshot) {
        _liveTelemetry.value = snapshot
        _recentFpsHistory.update { current ->
            val updated = current + snapshot.fps
            if (updated.size > MAX_LIVE_HISTORY_POINTS) {
                updated.takeLast(MAX_LIVE_HISTORY_POINTS)
            } else {
                updated
            }
        }
    }

    override fun setOverlayActive(active: Boolean) {
        _controlState.update {
            it.copy(
                isOverlayActive = active,
                isOverlayLocked = if (active) it.isOverlayLocked else false,
            )
        }
    }

    override fun setOverlayLocked(locked: Boolean) {
        _controlState.update {
            it.copy(isOverlayLocked = if (it.isOverlayActive) locked else false)
        }
    }

    override fun setRecordingState(recording: Boolean, startedAtMillis: Long?) {
        _controlState.update {
            it.copy(
                isRecording = recording,
                recordingStartedAtMillis = if (recording) startedAtMillis else null,
            )
        }
    }

    override fun setPinnedPackage(packageName: String?) {
        val normalized = packageName?.trim()?.takeIf { it.isNotEmpty() }
        _controlState.update {
            it.copy(pinnedPackage = normalized)
        }
        if (normalized == null) {
            _liveTelemetry.update { current ->
                if (current.isPinnedTargetOnScreen) current else current.copy(isPinnedTargetOnScreen = true)
            }
        }
    }

    override fun setActiveAlert(alert: TelemetryAlert?) {
        _activeAlert.value = alert
    }

    override fun requestShizukuPermission() {
        shizukuDataSource.requestPermission()
    }

    override fun refreshShizukuPermission() {
        shizukuDataSource.refreshPermission()
    }

    companion object {
        const val MAX_LIVE_HISTORY_POINTS = 30
    }
}
