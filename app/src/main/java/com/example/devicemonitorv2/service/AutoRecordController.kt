package com.example.devicemonitorv2.service

import com.example.devicemonitorv2.domain.model.UserSettings

sealed interface AutoRecordCommand {
    data object None : AutoRecordCommand
    data class StartAutoSession(
        val packageName: String,
        val showHud: Boolean,
    ) : AutoRecordCommand

    data class StopAutoSession(
        val hideHud: Boolean,
    ) : AutoRecordCommand
}

/**
 * State machine coordinating automatic telemetry recording (and optional HUD visibility)
 * when user-selected apps enter or leave the foreground.
 *
 * Includes entry debounce, exit grace period (to ignore notification shade / dialog overlays),
 * and manual-override suppression so stopping an auto-started recording won't immediately restart
 * until the user leaves and re-enters the app.
 */
class AutoRecordController(
    private val enterDebounceTicks: Int = DEFAULT_ENTER_DEBOUNCE_TICKS,
    private val exitGraceTicks: Int = DEFAULT_EXIT_GRACE_TICKS,
) {
    private var autoSessionActive = false
    private var activePackage: String? = null
    private var hudShownByAutoSession = false
    private var candidatePackage: String? = null
    private var candidateMatchCount = 0
    private var consecutiveOutsideTicks = 0
    private var suppressedPackage: String? = null

    val isAutoSessionActive: Boolean
        get() = autoSessionActive

    val activeWatchedPackage: String?
        get() = if (autoSessionActive) activePackage else null

    fun reset() {
        autoSessionActive = false
        activePackage = null
        hudShownByAutoSession = false
        candidatePackage = null
        candidateMatchCount = 0
        consecutiveOutsideTicks = 0
        suppressedPackage = null
    }

    fun onManualRecordingStarted() {
        autoSessionActive = false
        activePackage = null
        hudShownByAutoSession = false
        candidatePackage = null
        candidateMatchCount = 0
        consecutiveOutsideTicks = 0
    }

    fun onManualRecordingStopped(currentForegroundPackage: String?) {
        val packageToSuppress = currentForegroundPackage?.trim()?.takeIf { it.isNotBlank() }
            ?: activePackage
        if (autoSessionActive && !packageToSuppress.isNullOrBlank()) {
            suppressedPackage = packageToSuppress
        }
        autoSessionActive = false
        activePackage = null
        hudShownByAutoSession = false
        candidatePackage = null
        candidateMatchCount = 0
        consecutiveOutsideTicks = 0
    }

    fun onManualOverlayStopped() {
        hudShownByAutoSession = false
    }

    fun evaluate(
        foregroundPackage: String?,
        settings: UserSettings,
        isCurrentlyRecording: Boolean,
        isOverlayCurrentlyActive: Boolean,
    ): AutoRecordCommand {
        val watched = settings.autoRecordPackages
        if (!settings.autoRecordEnabled || watched.isEmpty()) {
            if (autoSessionActive && isCurrentlyRecording) {
                val hideHud = hudShownByAutoSession && isOverlayCurrentlyActive
                reset()
                return AutoRecordCommand.StopAutoSession(hideHud = hideHud)
            }
            reset()
            return AutoRecordCommand.None
        }

        val normalizedPkg = foregroundPackage?.trim()?.takeIf { it.isNotBlank() }

        // Clear suppression once the user leaves the manually-stopped app.
        if (suppressedPackage != null && normalizedPkg != suppressedPackage) {
            suppressedPackage = null
        }

        val isWatchedForeground = normalizedPkg != null && normalizedPkg in watched

        if (autoSessionActive) {
            if (!isCurrentlyRecording) {
                // Recording ended externally.
                autoSessionActive = false
                activePackage = null
                hudShownByAutoSession = false
                consecutiveOutsideTicks = 0
                return AutoRecordCommand.None
            }

            if (isWatchedForeground) {
                activePackage = normalizedPkg
                consecutiveOutsideTicks = 0
                return AutoRecordCommand.None
            }

            consecutiveOutsideTicks++
            if (consecutiveOutsideTicks >= exitGraceTicks) {
                val hideHud = hudShownByAutoSession && isOverlayCurrentlyActive
                autoSessionActive = false
                activePackage = null
                hudShownByAutoSession = false
                consecutiveOutsideTicks = 0
                candidatePackage = null
                candidateMatchCount = 0
                return AutoRecordCommand.StopAutoSession(hideHud = hideHud)
            }
            return AutoRecordCommand.None
        }

        // Not currently in an auto-started session.
        if (isCurrentlyRecording) {
            // Respect user's manual recording without interference.
            candidatePackage = null
            candidateMatchCount = 0
            return AutoRecordCommand.None
        }

        if (!isWatchedForeground || normalizedPkg == suppressedPackage) {
            candidatePackage = null
            candidateMatchCount = 0
            return AutoRecordCommand.None
        }

        if (candidatePackage == normalizedPkg) {
            candidateMatchCount++
        } else {
            candidatePackage = normalizedPkg
            candidateMatchCount = 1
        }

        if (candidateMatchCount >= enterDebounceTicks) {
            autoSessionActive = true
            activePackage = normalizedPkg
            val shouldShowHud = settings.autoShowHudOnAutoRecord && !isOverlayCurrentlyActive
            hudShownByAutoSession = shouldShowHud
            candidatePackage = null
            candidateMatchCount = 0
            consecutiveOutsideTicks = 0
            return AutoRecordCommand.StartAutoSession(
                packageName = normalizedPkg,
                showHud = shouldShowHud,
            )
        }

        return AutoRecordCommand.None
    }

    companion object {
        const val DEFAULT_ENTER_DEBOUNCE_TICKS = 2
        const val DEFAULT_EXIT_GRACE_TICKS = 3
    }
}
