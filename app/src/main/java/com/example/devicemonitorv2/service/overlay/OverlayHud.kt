package com.example.devicemonitorv2.service.overlay

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColor
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.devicemonitorv2.domain.model.HudSizeOption
import com.example.devicemonitorv2.domain.model.TelemetryAlert
import com.example.devicemonitorv2.domain.model.TemperatureUnit
import com.example.devicemonitorv2.domain.model.UserSettings
import com.example.devicemonitorv2.ui.components.TelemetryFormatters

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
private val HudMenuTransformOrigin = TransformOrigin(0.5f, 0f)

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
    onePercentLowFps: Int? = null,
    powerWatts: Float? = null,
    isCharging: Boolean = false,
    recordingElapsedMillis: Long = 0L,
    pinnedPackage: String? = null,
    isPinnedTargetOnScreen: Boolean = true,
    canPinCurrentApp: Boolean = false,
    isLocked: Boolean = false,
    isExpanded: Boolean = false,
    temperatureUnit: TemperatureUnit = TemperatureUnit.CELSIUS,
    hudOpacity: Float = UserSettings.DEFAULT_HUD_OPACITY,
    hudSize: HudSizeOption = HudSizeOption.STANDARD,
    showPower: Boolean = true,
    showAppName: Boolean = true,
    activeAlert: TelemetryAlert? = null,
    onToggleExpanded: () -> Unit = {},
    onToggleRecording: () -> Unit = {},
    onTogglePin: () -> Unit = {},
    onLockOverlay: () -> Unit = {},
    onCloseOverlay: () -> Unit = {},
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
    val controlBackground = HudControlBaseSurface.copy(alpha = (clampedOpacity + 0.08f).coerceAtMost(0.96f))

    // Pre-build menu icon vectors when the HUD mounts so the first expand tap never stalls.
    val recordIcon = remember { Icons.Rounded.FiberManualRecord }
    val stopIcon = remember { Icons.Rounded.Stop }
    val pinIcon = remember { Icons.Rounded.PushPin }
    val lockIcon = remember { Icons.Rounded.Lock }
    val closeIcon = remember { Icons.Rounded.Close }
    val warnIcon = remember { Icons.Rounded.WarningAmber }

    val alertAccent = when (activeAlert) {
        is TelemetryAlert.ThermalWarning -> FpsLow
        is TelemetryAlert.FpsDropWarning -> FpsWarn
        null -> null
    }
    val borderColor = if (alertAccent != null) {
        val pulseTransition = rememberInfiniteTransition(label = "hud_alert_pulse")
        val animatedBorder by pulseTransition.animateColor(
            initialValue = alertAccent.copy(alpha = 0.95f),
            targetValue = alertAccent.copy(alpha = 0.30f),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 650),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "hud_alert_border",
        )
        animatedBorder
    } else {
        HudBorder
    }
    val borderWidth = if (alertAccent != null) 1.5.dp else 1.dp

    Column(
        modifier = modifier.graphicsLayer {
            alpha = if (isLocked) 0.78f else 1f
        },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier
                .clip(pillShape)
                .background(pillBackground)
                .border(width = borderWidth, color = borderColor, shape = pillShape)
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
                Text(
                    text = TelemetryFormatters.formatCompactPowerWatts(powerWatts, isCharging),
                    color = HudPowerColor,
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

        AnimatedVisibility(
            visible = isExpanded && !isLocked,
            enter = fadeIn(
                animationSpec = tween(durationMillis = HUD_MENU_ENTER_MS, easing = FastOutSlowInEasing),
            ) + scaleIn(
                animationSpec = tween(durationMillis = HUD_MENU_ENTER_MS, easing = FastOutSlowInEasing),
                initialScale = 0.92f,
                transformOrigin = HudMenuTransformOrigin,
            ),
            exit = fadeOut(
                animationSpec = tween(durationMillis = HUD_MENU_EXIT_MS, easing = FastOutSlowInEasing),
            ) + scaleOut(
                animationSpec = tween(durationMillis = HUD_MENU_EXIT_MS, easing = FastOutSlowInEasing),
                targetScale = 0.92f,
                transformOrigin = HudMenuTransformOrigin,
            ),
        ) {
            Column(
                modifier = Modifier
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
                            if (isPinnedTargetOnScreen) {
                                "Pinned: $pinnedName"
                            } else {
                                "Pinned: $pinnedName (in background)"
                            },
                        )
                    }
                }
                if (statusParts.isNotEmpty()) {
                    Text(
                        text = statusParts.joinToString(" • "),
                        color = if (pinnedPackage != null && !isPinnedTargetOnScreen) FpsWarn else HudTextSecondary,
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
                            onClick = onTogglePin,
                        )
                    }

                    HudActionChip(
                        icon = lockIcon,
                        label = "Lock",
                        iconTint = HudTextPrimary,
                        backgroundColor = HudActionBg,
                        fontScale = fontScale,
                        onClick = onLockOverlay,
                    )

                    HudActionChip(
                        icon = closeIcon,
                        label = "Hide",
                        iconTint = HudTextSecondary,
                        backgroundColor = HudActionBg,
                        fontScale = fontScale,
                        onClick = onCloseOverlay,
                    )
                }
            }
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
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(backgroundColor)
            .clickable(onClick = onClick)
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
    OverlayHud(
        fps = 60,
        onePercentLowFps = 54,
        batteryTempCelsius = 36.4f,
        powerWatts = 4.2f,
        batteryPercent = 84,
        foregroundApp = "com.miHoYo.GenshinImpact",
        isRecording = true,
        recordingElapsedMillis = 84_000L,
        isExpanded = true,
    )
}

@Preview(name = "Overlay HUD Thermal Alert")
@Composable
private fun OverlayHudThermalAlertPreview() {
    OverlayHud(
        fps = 42,
        batteryTempCelsius = 43.2f,
        powerWatts = 5.8f,
        batteryPercent = 18,
        foregroundApp = null,
        isRecording = false,
        activeAlert = TelemetryAlert.ThermalWarning(43.2f, 42.0f),
    )
}
