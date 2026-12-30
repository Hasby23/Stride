package com.stride.monitor.ui.components

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.stride.monitor.domain.model.RecordingSessionDetail
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val LOCAL_FRAME_MONITOR_LABEL = "Local Frame Monitor"
private const val ICON_BITMAP_SIZE_PX = 96
private const val APP_META_CACHE_MAX_ENTRIES = 128
private const val BATCH_CHUNK_SIZE = 16

@Immutable
data class ResolvedAppMeta(
    val identifier: String,
    val displayName: String,
    val icon: ImageBitmap?,
)

/**
 * Process-wide bounded cache of resolved application labels and downsampled icons.
 * Keeps `PackageManager` IPC and drawable rasterization strictly on [Dispatchers.IO].
 */
object AppVisualCache {
    private val cache = object : LruCache<String, ResolvedAppMeta>(APP_META_CACHE_MAX_ENTRIES) {}

    fun peek(identifier: String): ResolvedAppMeta? {
        val key = identifier.trim()
        if (key.isEmpty()) return null
        return synchronized(cache) { cache.get(key) }
    }

    fun isSpecialNonPackage(identifier: String): Boolean {
        val trimmed = identifier.trim()
        return trimmed.isEmpty() ||
            !trimmed.contains('.') ||
            RecordingSessionDetail.isOffScreenApp(trimmed) ||
            trimmed.equals(LOCAL_FRAME_MONITOR_LABEL, ignoreCase = true) ||
            trimmed.equals(RecordingSessionDetail.UNKNOWN_APP, ignoreCase = true)
    }

    fun resolveBlocking(context: Context, identifier: String): ResolvedAppMeta {
        val key = identifier.trim()
        if (key.isEmpty()) {
            return ResolvedAppMeta(
                identifier = identifier,
                displayName = RecordingSessionDetail.UNKNOWN_APP,
                icon = null,
            )
        }
        peek(key)?.let { return it }

        val resolved = if (isSpecialNonPackage(key)) {
            ResolvedAppMeta(
                identifier = key,
                displayName = TelemetryFormatters.formatAppLabel(key),
                icon = null,
            )
        } else {
            loadFromPackageManager(context, key)
        }

        synchronized(cache) {
            cache.put(key, resolved)
        }
        return resolved
    }

    private fun loadFromPackageManager(context: Context, packageName: String): ResolvedAppMeta {
        val pm = context.packageManager
        return try {
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
            val label = runCatching { pm.getApplicationLabel(appInfo).toString().trim() }
                .getOrDefault("")
                .ifBlank { TelemetryFormatters.formatAppLabel(packageName) }
            val iconBitmap = runCatching {
                val drawable = pm.getApplicationIcon(appInfo)
                drawable.toBitmap(
                    width = ICON_BITMAP_SIZE_PX,
                    height = ICON_BITMAP_SIZE_PX,
                    config = Bitmap.Config.ARGB_8888,
                ).asImageBitmap()
            }.getOrNull()

            ResolvedAppMeta(
                identifier = packageName,
                displayName = label,
                icon = iconBitmap,
            )
        } catch (_: Throwable) {
            ResolvedAppMeta(
                identifier = packageName,
                displayName = TelemetryFormatters.formatAppLabel(packageName),
                icon = null,
            )
        }
    }
}

/**
 * Builds a stable, trimmed, deduplicated list of app identifiers prioritizing [primary] order
 * before appending any extras from [fallback].
 */
internal fun orderedDistinctAppKeys(
    primary: List<String>,
    fallback: List<String> = emptyList(),
): List<String> {
    if (primary.isEmpty() && fallback.isEmpty()) return emptyList()
    val seen = LinkedHashSet<String>(primary.size + fallback.size)
    for (raw in primary) {
        val trimmed = raw.trim()
        if (trimmed.isNotEmpty()) seen.add(trimmed)
    }
    for (raw in fallback) {
        val trimmed = raw.trim()
        if (trimmed.isNotEmpty()) seen.add(trimmed)
    }
    return seen.toList()
}

/**
 * Merges synchronously available cached metadata with asynchronously loaded entries so
 * already-cached icons render on frame 0 without flashing fallback icons when the key set changes.
 */
internal fun mergeResolvedAppMetadata(
    cached: Map<String, ResolvedAppMeta>,
    asyncLoaded: Map<String, ResolvedAppMeta>,
    missingKeys: List<String>,
): Map<String, ResolvedAppMeta> {
    if (missingKeys.isEmpty() || asyncLoaded.isEmpty()) return cached
    return LinkedHashMap<String, ResolvedAppMeta>(cached.size + missingKeys.size).apply {
        putAll(cached)
        for (key in missingKeys) {
            asyncLoaded[key]?.let { put(key, it) }
        }
    }
}

/**
 * Resolves app labels and icons for [appIdentifiers] once at the screen level on [Dispatchers.IO],
 * avoiding per-item `LocalContext` lookups or `LaunchedEffect` churn inside `LazyColumn`.
 *
 * Synchronously serves entries already present in [AppVisualCache] so cached icons never flash
 * fallback icons when the input list changes (e.g., paging History or filtering apps).
 */
@Composable
fun rememberResolvedAppMetadata(
    appIdentifiers: List<String>,
): Map<String, ResolvedAppMeta> {
    val context = LocalContext.current.applicationContext
    val distinctKeys = remember(appIdentifiers) {
        orderedDistinctAppKeys(appIdentifiers)
    }
    val initialCached = remember(distinctKeys) {
        buildMap(distinctKeys.size) {
            for (key in distinctKeys) {
                AppVisualCache.peek(key)?.let { put(key, it) }
            }
        }
    }
    val missingKeys = remember(distinctKeys, initialCached) {
        distinctKeys.filter { key -> !initialCached.containsKey(key) }
    }

    val asyncLoaded by produceState(
        initialValue = emptyMap<String, ResolvedAppMeta>(),
        key1 = missingKeys,
    ) {
        if (missingKeys.isEmpty()) {
            if (value.isNotEmpty()) value = emptyMap()
            return@produceState
        }

        val loadedSoFar = LinkedHashMap<String, ResolvedAppMeta>(missingKeys.size)
        if (missingKeys.size <= BATCH_CHUNK_SIZE) {
            val loaded = withContext(Dispatchers.IO) {
                missingKeys.map { key -> key to AppVisualCache.resolveBlocking(context, key) }
            }
            for ((k, meta) in loaded) {
                loadedSoFar[k] = meta
            }
            value = loadedSoFar.toMap()
        } else {
            for (chunk in missingKeys.chunked(BATCH_CHUNK_SIZE)) {
                val loaded = withContext(Dispatchers.IO) {
                    chunk.map { key -> key to AppVisualCache.resolveBlocking(context, key) }
                }
                for ((k, meta) in loaded) {
                    loadedSoFar[k] = meta
                }
                value = loadedSoFar.toMap()
            }
        }
    }

    return remember(initialCached, asyncLoaded, missingKeys) {
        mergeResolvedAppMetadata(
            cached = initialCached,
            asyncLoaded = asyncLoaded,
            missingKeys = missingKeys,
        )
    }
}

fun resolveDisplayAppName(
    rawIdentifier: String,
    resolvedMeta: ResolvedAppMeta?,
): String {
    return resolvedMeta?.displayName
        ?.takeIf { it.isNotBlank() }
        ?: TelemetryFormatters.formatAppLabel(rawIdentifier)
}

/**
 * Displays an installed app's actual launcher icon when available, or a clean semantic fallback
 * icon for special entries (`In background`, `Local Frame Monitor`) and uninstalled/system apps.
 */
@Composable
fun AppIconBadge(
    appIdentifier: String,
    resolvedMeta: ResolvedAppMeta?,
    warningColor: Color,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
) {
    val cornerShape = RoundedCornerShape(size * 0.26f)
    val iconBitmap = resolvedMeta?.icon

    if (iconBitmap != null) {
        Image(
            bitmap = iconBitmap,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(size)
                .clip(cornerShape),
        )
        return
    }

    val isOffScreen = RecordingSessionDetail.isOffScreenApp(appIdentifier)
    val isLocalMonitor = appIdentifier.trim().equals(LOCAL_FRAME_MONITOR_LABEL, ignoreCase = true)

    val containerColor = when {
        isOffScreen -> warningColor.copy(alpha = 0.16f)
        isLocalMonitor -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val tintColor = when {
        isOffScreen -> warningColor
        isLocalMonitor -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val vectorIcon = when {
        isOffScreen -> Icons.Rounded.VisibilityOff
        isLocalMonitor -> Icons.Rounded.Speed
        else -> Icons.Rounded.Android
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(cornerShape)
            .background(containerColor),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = vectorIcon,
            contentDescription = null,
            tint = tintColor,
            modifier = Modifier.size(size * 0.56f),
        )
    }
}
