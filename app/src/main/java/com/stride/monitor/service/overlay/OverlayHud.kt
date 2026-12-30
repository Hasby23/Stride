package com.stride.monitor.service.overlay

import androidx.compose.animation.animateColor
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stride.monitor.domain.model.HudSizeOption
import com.stride.monitor.domain.model.TelemetryAlert
import com.stride.monitor.domain.model.TemperatureUnit
import com.stride.monitor.domain.model.UserSettings
import com.stride.monitor.ui.components.TelemetryFormatters

private val HudBaseSurface = Color(0xFF0B0E11)
private val HudControlBaseSurface = Color(0xFF12171D)
private val HudActionBg = Color(0x26FFFFFF)
private val HudBorder = Color(0x33FFFFFF)
private val HudDivider = Color(0x45FFFFFF)
private val HudTextPrimary = Color(0xFFF1F5F9)
private val HudTextSecondary = Color(0xFF94A3B8)
private val HudPowerColor = Color(0xFFA78BFA)
private val FpsGood = Color(0xFF34D399)
private val FpsWarn = Color(0xFFFBBF24)
private val FpsLow = Color(0xFFF87171)
private val RecordingRed = Color(0xFFEF4444)

private const val HUD_MENU_ENTER_MS = 150
private const val HUD_MENU_EXIT_MS = 110

@Composable
fun OverlayHud(
    fps: Int,
    batteryTempCelsius: Float?,
    batteryPercent: Int?,
    foregroundApp: String?,
    isRecording: Boolean,
    modifier: Modifier = Modifier,
    powerWatts: Float? = null,
    isCharging: Boolean = false,
    isPlugged: Boolean = false,
    pinnedPackage: String? = null,
    isPinnedTargetOnScreen: Boolean = true,
    isLocalFallback: Boolean = false,
    isLocked: Boolean = false,
    temperatureUnit: TemperatureUnit = TemperatureUnit.CELSIUS,
    hudOpacity: Float = UserSettings.DEFAULT_HUD_OPACITY,
    hudSize: HudSizeOption = HudSizeOption.STANDARD,
    showPower: Boolean = true,
    showAppName: Boolean = true,
    activeAlert: TelemetryAlert? = null,
    onToggleExpanded: () -> Unit = {},
) {
    val fpsColor = when {
        fps >= 55 -> FpsGood
        fps >= 30 -> FpsWarn
        else -> FpsLow
    }

    val clampedOpacity = hudOpacity.coerceIn(
        UserSettings.MIN_HUD_OPACITY,
        UserSettings.MAX_HUD_OPACITY,
    )
    val fontScale = hudSize.fontScale
    val numericStyle = TextStyle(
        fontSize = (11f * fontScale).sp,
        fontWeight = FontWeight.SemiBold,
        fontFeatureSettings = "tnum",
    )

    val pillShape = RoundedCornerShape(14.dp)
    val pillBackground = HudBaseSurface.copy(alpha = clampedOpacity)

    val pinIcon = remember { Icons.Rounded.PushPin }
    val lockIcon = remember { Icons.Rounded.Lock }
    val warnIcon = remember { Icons.Rounded.WarningAmber }

    val alertAccent = when (activeAlert) {
        is TelemetryAlert.ThermalWarning -> FpsLow
        is TelemetryAlert.FpsDropWarning -> FpsWarn
        null -> null
    }
    // Keep the animated Color inside State<Color> and read it only in the Draw phase so
    // the 60–120 Hz alert pulse never recomposes OverlayHud on top of games.
    val animatedBorderColorState: State<Color>? = if (alertAccent != null) {
        val pulseTransition = rememberInfiniteTransition(label = "hud_alert_pulse")
        pulseTransition.animateColor(
            initialValue = alertAccent.copy(alpha = 0.95f),
            targetValue = alertAccent.copy(alpha = 0.30f),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 650),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "hud_alert_border",
        )
    } else {
        null
    }
    val borderWidth = if (alertAccent != null) 1.5.dp else 1.dp

    Row(
        modifier = modifier
            .clip(pillShape)
                .background(pillBackground)
                .drawWithCache {
                    val strokeWidthPx = borderWidth.toPx()
                    val halfStroke = strokeWidthPx * 0.5f
                    val cornerPx = (14.dp.toPx() - halfStroke).coerceAtLeast(0f)
                    val cornerRadius = CornerRadius(cornerPx, cornerPx)
                    val topLeft = Offset(halfStroke, halfStroke)
                    val borderSize = Size(
                        width = (size.width - strokeWidthPx).coerceAtLeast(0f),
                        height = (size.height - strokeWidthPx).coerceAtLeast(0f),
                    )
                    val stroke = Stroke(width = strokeWidthPx)
                    onDrawWithContent {
                        drawContent()
                        drawRoundRect(
                            color = animatedBorderColorState?.value ?: HudBorder,
                            topLeft = topLeft,
                            size = borderSize,
                            cornerRadius = cornerRadius,
                            style = stroke,
                        )
                    }
                }
                .clickable(
                    enabled = !isLocked,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onToggleExpanded,
                )
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (isRecording) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(RecordingRed),
                )
            }

            if (alertAccent != null) {
                Icon(
                    imageVector = warnIcon,
                    contentDescription = "Telemetry alert active",
                    tint = alertAccent,
                    modifier = Modifier.size((12f * fontScale).dp),
                )
            }

            if (isLocked) {
                Icon(
                    imageVector = lockIcon,
                    contentDescription = "HUD locked",
                    tint = HudTextSecondary,
                    modifier = Modifier.size((11f * fontScale).dp),
                )
            }

            Text(
                text = "$fps FPS",
                color = fpsColor,
                style = numericStyle,
                maxLines = 1,
            )

            HudSeparator()

            Text(
                text = TelemetryFormatters.formatTemperature(batteryTempCelsius, temperatureUnit),
                color = if (activeAlert is TelemetryAlert.ThermalWarning) FpsLow else HudTextPrimary,
                style = numericStyle,
                maxLines = 1,
            )

            if (showPower && powerWatts != null) {
                HudSeparator()
                val powerTint = when {
                    powerWatts >= 0.05f -> FpsGood
                    powerWatts <= -6.5f -> FpsLow
                    (isCharging || isPlugged) && powerWatts <= -0.05f -> FpsWarn
                    else -> HudPowerColor
                }
                Text(
                    text = TelemetryFormatters.formatCompactPowerWatts(powerWatts),
                    color = powerTint,
                    style = numericStyle,
                    maxLines = 1,
                )
            }

            HudSeparator()

            Text(
                text = batteryPercent?.let { "$it%" } ?: "--%",
                color = HudTextPrimary,
                style = numericStyle,
                maxLines = 1,
            )

            when {
                pinnedPackage != null && isLocalFallback -> {
                    HudSeparator()
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(
                            imageVector = pinIcon,
                            contentDescription = "Local frame monitor fallback",
                            tint = FpsWarn,
                            modifier = Modifier.size((11f * fontScale).dp),
                        )
                        Text(
                            text = "Local",
                            color = FpsWarn,
                            fontSize = (11f * fontScale).sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 88.dp),
                        )
                    }
                }
                pinnedPackage != null && !isPinnedTargetOnScreen -> {
                    HudSeparator()
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(
                            imageVector = pinIcon,
                            contentDescription = "Pinned app in background",
                            tint = FpsWarn,
                            modifier = Modifier.size((11f * fontScale).dp),
                        )
                        Text(
                            text = "In background",
                            color = FpsWarn,
                            fontSize = (11f * fontScale).sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 112.dp),
                        )
                    }
                }
                pinnedPackage != null -> {
                    HudSeparator()
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(
                            imageVector = pinIcon,
                            contentDescription = "Pinned app",
                            tint = FpsGood,
                            modifier = Modifier.size((11f * fontScale).dp),
                        )
                        if (showAppName) {
                            Text(
                                text = formatShortPackageName(pinnedPackage),
                                color = HudTextPrimary,
                                fontSize = (11f * fontScale).sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 88.dp),
                            )
                        }
                    }
                }
            showAppName && !foregroundApp.isNullOrBlank() -> {
                HudSeparator()
                Text(
                    text = formatShortPackageName(foregroundApp),
                    color = HudTextSecondary,
                    fontSize = (11f * fontScale).sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 88.dp),
                )
            }
        }
    }
}

/**
 * Standalone animated controls popup hosted in its own `WindowManager` window so the main HUD
 * pill never shifts or jumps when expanding/collapsing near the bottom or right screen edges.
 */
@Composable
fun OverlayHudControlsPopup(
    isVisible: Boolean,
    expandAbove: Boolean,
    pivotFractionX: Float,
    onePercentLowFps: Int?,
    pinnedPackage: String?,
    isPinnedTargetOnScreen: Boolean,
    isLocalFallback: Boolean,
    canPinCurrentApp: Boolean,
    isRecording: Boolean,
    recordingElapsedMillis: Long,
    hudOpacity: Float,
    hudSize: HudSizeOption,
    onToggleRecording: () -> Unit,
    onTogglePin: () -> Unit,
    onLockOverlay: () -> Unit,
    onCloseOverlay: () -> Unit,
    onExitFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var hasEntered by remember { mutableStateOf(false) }
    val revealProgress = remember { Animatable(0f) }
    val latestOnExitFinished by rememberUpdatedState(onExitFinished)

    LaunchedEffect(isVisible) {
        if (isVisible) {
            hasEntered = true
            revealProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = HUD_MENU_ENTER_MS, easing = FastOutSlowInEasing),
            )
        } else if (hasEntered) {
            revealProgress.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = HUD_MENU_EXIT_MS, easing = FastOutSlowInEasing),
            )
            latestOnExitFinished()
        }
    }

    HudControlsCard(
        onePercentLowFps = onePercentLowFps,
        pinnedPackage = pinnedPackage,
        isPinnedTargetOnScreen = isPinnedTargetOnScreen,
        isLocalFallback = isLocalFallback,
        canPinCurrentApp = canPinCurrentApp,
        isRecording = isRecording,
        recordingElapsedMillis = recordingElapsedMillis,
        hudOpacity = hudOpacity,
        hudSize = hudSize,
        onToggleRecording = onToggleRecording,
        onTogglePin = onTogglePin,
        onLockOverlay = onLockOverlay,
        onCloseOverlay = onCloseOverlay,
        actionsEnabled = isVisible,
        modifier = modifier.graphicsLayer {
            val p = revealProgress.value
            val scale = 0.92f + 0.08f * p
            alpha = p
            scaleX = scale
            scaleY = scale
            transformOrigin = TransformOrigin(
                pivotFractionX = pivotFractionX.coerceIn(0.05f, 0.95f),
                pivotFractionY = if (expandAbove) 1f else 0f,
            )
        },
    )
}

@Composable
private fun HudControlsCard(
    onePercentLowFps: Int?,
    pinnedPackage: String?,
    isPinnedTargetOnScreen: Boolean,
    isLocalFallback: Boolean,
    canPinCurrentApp: Boolean,
    isRecording: Boolean,
    recordingElapsedMillis: Long,
    hudOpacity: Float,
    hudSize: HudSizeOption,
    onToggleRecording: () -> Unit,
    onTogglePin: () -> Unit,
    onLockOverlay: () -> Unit,
    onCloseOverlay: () -> Unit,
    modifier: Modifier = Modifier,
    actionsEnabled: Boolean = true,
) {
    val clampedOpacity = hudOpacity.coerceIn(
        UserSettings.MIN_HUD_OPACITY,
        UserSettings.MAX_HUD_OPACITY,
    )
    val fontScale = hudSize.fontScale
    val controlBackground = HudControlBaseSurface.copy(alpha = (clampedOpacity + 0.08f).coerceAtMost(0.96f))

    val recordIcon = remember { Icons.Rounded.FiberManualRecord }
    val stopIcon = remember { Icons.Rounded.Stop }
    val pinIcon = remember { Icons.Rounded.PushPin }
    val lockIcon = remember { Icons.Rounded.Lock }
    val closeIcon = remember { Icons.Rounded.Close }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(controlBackground)
            .border(width = 1.dp, color = HudBorder, shape = RoundedCornerShape(12.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        val statusParts = buildList {
            if (onePercentLowFps != null) {
                add("1% low $onePercentLowFps FPS")
            }
            if (pinnedPackage != null) {
                val pinnedName = formatShortPackageName(pinnedPackage)
                add(
                    when {
                        isLocalFallback -> "Pinned: $pinnedName (Local fallback)"
                        isPinnedTargetOnScreen -> "Pinned: $pinnedName"
                        else -> "Pinned: $pinnedName (in background)"
                    },
                )
            }
        }
        if (statusParts.isNotEmpty()) {
            Text(
                text = statusParts.joinToString(" • "),
                color = if (pinnedPackage != null && (isLocalFallback || !isPinnedTargetOnScreen)) {
                    FpsWarn
                } else {
                    HudTextSecondary
                },
                style = TextStyle(
                    fontSize = (10f * fontScale).sp,
                    fontWeight = FontWeight.Medium,
                    fontFeatureSettings = "tnum",
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val recLabel = if (isRecording) {
                "Stop ${TelemetryFormatters.formatDuration(recordingElapsedMillis)}"
            } else {
                "Record"
            }
            HudActionChip(
                icon = if (isRecording) stopIcon else recordIcon,
                label = recLabel,
                iconTint = RecordingRed,
                backgroundColor = if (isRecording) {
                    RecordingRed.copy(alpha = 0.24f)
                } else {
                    HudActionBg
                },
                fontScale = fontScale,
                enabled = actionsEnabled,
                onClick = onToggleRecording,
            )

            if (pinnedPackage != null || canPinCurrentApp) {
                val isPinned = pinnedPackage != null
                HudActionChip(
                    icon = pinIcon,
                    label = if (isPinned) "Unpin" else "Pin",
                    iconTint = FpsGood,
                    backgroundColor = if (isPinned) {
                        FpsGood.copy(alpha = 0.22f)
                    } else {
                        HudActionBg
                    },
                    fontScale = fontScale,
                    enabled = actionsEnabled,
                    onClick = onTogglePin,
                )
            }

            HudActionChip(
                icon = lockIcon,
                label = "Lock",
                iconTint = HudTextPrimary,
                backgroundColor = HudActionBg,
                fontScale = fontScale,
                enabled = actionsEnabled,
                onClick = onLockOverlay,
            )

            HudActionChip(
                icon = closeIcon,
                label = "Hide",
                iconTint = HudTextSecondary,
                backgroundColor = HudActionBg,
                fontScale = fontScale,
                enabled = actionsEnabled,
                onClick = onCloseOverlay,
            )
        }
    }
}

@Composable
private fun HudActionChip(
    icon: ImageVector,
    label: String,
    iconTint: Color,
    backgroundColor: Color,
    fontScale: Float,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(backgroundColor)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = iconTint,
            modifier = Modifier.size((12f * fontScale).dp),
        )
        Text(
            text = label,
            color = HudTextPrimary,
            style = TextStyle(
                fontSize = (10f * fontScale).sp,
                fontWeight = FontWeight.SemiBold,
                fontFeatureSettings = "tnum",
            ),
            maxLines = 1,
        )
    }
}

@Composable
private fun HudSeparator() {
    Text(
        text = "•",
        color = HudDivider,
        fontSize = 10.sp,
    )
}

internal fun formatShortPackageName(packageName: String): String {
    val trimmed = packageName.trim()
    if (!trimmed.contains('.')) return trimmed
    return trimmed.substringAfterLast('.')
        .ifBlank { trimmed }
}

@Preview(name = "Overlay HUD Expanded")
@Composable
private fun OverlayHudExpandedPreview() {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OverlayHud(
            fps = 60,
            batteryTempCelsius = 36.4f,
            powerWatts = -4.2f,
            batteryPercent = 84,
            foregroundApp = "com.miHoYo.GenshinImpact",
            isRecording = true,
        )
        HudControlsCard(
            onePercentLowFps = 54,
            pinnedPackage = null,
            isPinnedTargetOnScreen = true,
            isLocalFallback = false,
            canPinCurrentApp = true,
            isRecording = true,
            recordingElapsedMillis = 84_000L,
            hudOpacity = UserSettings.DEFAULT_HUD_OPACITY,
            hudSize = HudSizeOption.STANDARD,
            onToggleRecording = {},
            onTogglePin = {},
            onLockOverlay = {},
            onCloseOverlay = {},
        )
    }
}

@Preview(name = "Overlay HUD Thermal Alert")
@Composable
private fun OverlayHudThermalAlertPreview() {
    OverlayHud(
        fps = 42,
        batteryTempCelsius = 43.2f,
        powerWatts = -5.8f,
        batteryPercent = 18,
        foregroundApp = null,
        isRecording = false,
        activeAlert = TelemetryAlert.ThermalWarning(43.2f, 42.0f),
    )
}
