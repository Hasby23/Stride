package com.stride.monitor.ui.components

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.floor
import kotlin.math.roundToInt

const val DEFAULT_MAX_CHART_POINTS = 180
private const val SMOOTH_CURVE_THRESHOLD = 48

/**
 * Picks a clean upper bound for FPS charts that divides evenly into both 2-step and 4-step
 * Y-axis grids (e.g., 60 -> 0/15/30/45/60, 120 -> 0/30/60/90/120).
 */
fun niceFpsAxisMax(maxObservedFps: Int): Float = when {
    maxObservedFps <= 60 -> 60f
    maxObservedFps <= 80 -> 80f
    maxObservedFps <= 100 -> 100f
    maxObservedFps <= 120 -> 120f
    maxObservedFps <= 144 -> 144f
    else -> (((maxObservedFps + 19) / 20) * 20).toFloat()
}

/**
 * Reduces dense time-series data to at most [maxPoints] values using chronological Min-Max
 * bucketing so peaks and frame drops remain visible while keeping Skia path tessellation fast.
 */
fun downsampleMinMax(
    values: List<Float>,
    maxPoints: Int = DEFAULT_MAX_CHART_POINTS,
): List<Float> {
    if (values.size <= maxPoints || maxPoints < 4) return values

    val interiorCount = values.size - 2
    val bucketCount = (maxPoints - 2) / 2

    val result = ArrayList<Float>(bucketCount * 2 + 2)
    result.add(values[0])

    for (bucket in 0 until bucketCount) {
        val start = 1 + ((bucket.toLong() * interiorCount) / bucketCount).toInt()
        val end = 1 + (((bucket + 1).toLong() * interiorCount) / bucketCount).toInt()
        if (start >= end) continue

        var minIdx = start
        var maxIdx = start
        var minVal = values[start]
        var maxVal = minVal

        for (i in (start + 1) until end) {
            val v = values[i]
            if (v < minVal) {
                minVal = v
                minIdx = i
            }
            if (v > maxVal) {
                maxVal = v
                maxIdx = i
            }
        }

        if (minIdx <= maxIdx) {
            result.add(minVal)
            result.add(maxVal)
        } else {
            result.add(maxVal)
            result.add(minVal)
        }
    }

    result.add(values[values.lastIndex])
    return result
}

data class DownsampledSeries(
    val xFractions: List<Float>,
    val values: List<Float>,
)

/**
 * Reduces dense `(xFraction, value)` time-series data to at most [maxPoints] entries using
 * chronological Min-Max bucketing while preserving each point's normalized timeline position.
 */
fun downsampleMinMaxXY(
    xFractions: List<Float>,
    values: List<Float>,
    maxPoints: Int = DEFAULT_MAX_CHART_POINTS,
): DownsampledSeries {
    if (xFractions.size != values.size || values.size <= maxPoints || maxPoints < 4) {
        return DownsampledSeries(xFractions = xFractions, values = values)
    }

    val interiorCount = values.size - 2
    val bucketCount = (maxPoints - 2) / 2

    val outX = ArrayList<Float>(bucketCount * 2 + 2)
    val outY = ArrayList<Float>(bucketCount * 2 + 2)
    outX.add(xFractions[0])
    outY.add(values[0])

    for (bucket in 0 until bucketCount) {
        val start = 1 + ((bucket.toLong() * interiorCount) / bucketCount).toInt()
        val end = 1 + (((bucket + 1).toLong() * interiorCount) / bucketCount).toInt()
        if (start >= end) continue

        var minIdx = start
        var maxIdx = start
        var minVal = values[start]
        var maxVal = minVal

        for (i in (start + 1) until end) {
            val v = values[i]
            if (v < minVal) {
                minVal = v
                minIdx = i
            }
            if (v > maxVal) {
                maxVal = v
                maxIdx = i
            }
        }

        if (minIdx == maxIdx) {
            outX.add(xFractions[minIdx])
            outY.add(minVal)
        } else if (minIdx < maxIdx) {
            outX.add(xFractions[minIdx])
            outY.add(minVal)
            outX.add(xFractions[maxIdx])
            outY.add(maxVal)
        } else {
            outX.add(xFractions[maxIdx])
            outY.add(maxVal)
            outX.add(xFractions[minIdx])
            outY.add(minVal)
        }
    }

    outX.add(xFractions[xFractions.lastIndex])
    outY.add(values[values.lastIndex])
    return DownsampledSeries(xFractions = outX, values = outY)
}

internal fun interpolateValueAtFraction(values: List<Float>, fraction: Float): Float? {
    if (values.isEmpty()) return null
    if (values.size == 1) return values[0]
    val clamped = fraction.coerceIn(0f, 1f)
    val scaled = clamped * (values.size - 1)
    val index0 = floor(scaled).toInt().coerceIn(0, values.lastIndex)
    val index1 = (index0 + 1).coerceIn(0, values.lastIndex)
    val t = scaled - index0
    return values[index0] + (values[index1] - values[index0]) * t
}

internal fun interpolateValueAtFraction(
    values: List<Float>,
    xFractions: List<Float>,
    fraction: Float,
): Float? {
    if (xFractions.size != values.size) {
        return interpolateValueAtFraction(values, fraction)
    }
    if (values.isEmpty()) return null
    val clamped = fraction.coerceIn(0f, 1f)
    if (clamped < xFractions.first() || clamped > xFractions.last()) return null
    if (values.size == 1) return values[0]

    var low = 0
    var high = xFractions.lastIndex
    while (low < high) {
        val mid = (low + high) ushr 1
        if (xFractions[mid] < clamped) {
            low = mid + 1
        } else {
            high = mid
        }
    }

    if (low == 0) return values[0]
    val x0 = xFractions[low - 1]
    val x1 = xFractions[low]
    if (x1 <= x0) return values[low]
    val t = ((clamped - x0) / (x1 - x0)).coerceIn(0f, 1f)
    return values[low - 1] + (values[low] - values[low - 1]) * t
}

private fun resolveAxisBounds(
    values: List<Float>,
    minY: Float?,
    maxY: Float?,
): Pair<Float, Float> {
    var computedMin = Float.POSITIVE_INFINITY
    var computedMax = Float.NEGATIVE_INFINITY
    if (minY == null || maxY == null) {
        for (i in values.indices) {
            val v = values[i]
            if (v < computedMin) computedMin = v
            if (v > computedMax) computedMax = v
        }
    }

    val resolvedMin = minY ?: if (computedMin.isFinite()) computedMin else 0f
    val rawMax = maxY ?: if (computedMax.isFinite()) computedMax else 1f
    val resolvedMax = if (rawMax - resolvedMin < 1f) resolvedMin + 1f else rawMax
    return resolvedMin to resolvedMax
}

private fun buildAreaFillBrush(
    lineColor: Color,
    peakAlpha: Float,
    baseAlpha: Float,
    effectiveMax: Float,
    hasZeroReference: Boolean,
    zeroFraction: Float,
    startY: Float,
    endY: Float,
): Brush = when {
    effectiveMax <= 0f -> Brush.verticalGradient(
        colors = listOf(
            lineColor.copy(alpha = baseAlpha),
            lineColor.copy(alpha = peakAlpha),
        ),
        startY = startY,
        endY = endY,
    )
    hasZeroReference -> Brush.verticalGradient(
        colorStops = arrayOf(
            0f to lineColor.copy(alpha = peakAlpha),
            zeroFraction to lineColor.copy(alpha = baseAlpha),
            1f to lineColor.copy(alpha = peakAlpha),
        ),
        startY = startY,
        endY = endY,
    )
    else -> Brush.verticalGradient(
        colors = listOf(
            lineColor.copy(alpha = peakAlpha),
            lineColor.copy(alpha = baseAlpha),
        ),
        startY = startY,
        endY = endY,
    )
}

private fun populateSeriesPath(
    target: Path,
    values: List<Float>,
    xFractions: List<Float>,
    minVal: Float,
    maxVal: Float,
    paddingHorizontal: Float,
    paddingVertical: Float,
    chartWidth: Float,
    chartHeight: Float,
    useSmoothCurve: Boolean,
): Path {
    val range = (maxVal - minVal).coerceAtLeast(1f)
    val count = values.size
    val hasExplicitX = xFractions.size == count
    val stepX = chartWidth / (count - 1).coerceAtLeast(1)

    fun xAt(index: Int): Float = if (hasExplicitX) {
        paddingHorizontal + xFractions[index].coerceIn(0f, 1f) * chartWidth
    } else {
        paddingHorizontal + index * stepX
    }

    val firstNorm = ((values[0] - minVal) / range).coerceIn(0f, 1f)
    var prevX = xAt(0)
    var prevY = paddingVertical + chartHeight * (1f - firstNorm)

    target.rewind()
    target.moveTo(prevX, prevY)
    for (i in 1 until count) {
        val norm = ((values[i] - minVal) / range).coerceIn(0f, 1f)
        val x = xAt(i)
        val y = paddingVertical + chartHeight * (1f - norm)
        if (useSmoothCurve) {
            val midX = (prevX + x) * 0.5f
            target.cubicTo(midX, prevY, midX, y, x, y)
        } else {
            target.lineTo(x, y)
        }
        prevX = x
        prevY = y
    }
    return target
}

@Composable
fun TelemetryLineChart(
    values: List<Float>,
    lineColor: Color,
    modifier: Modifier = Modifier,
    lineColorProvider: (() -> Color)? = null,
    xFractions: List<Float> = emptyList(),
    height: Dp = 156.dp,
    minY: Float? = null,
    maxY: Float? = null,
    showGrid: Boolean = true,
    showAxisLabels: Boolean = true,
    yAxisSteps: Int = 4,
    yAxisValueFormatter: (Float) -> String = { it.roundToInt().toString() },
    xAxisLabels: List<String> = emptyList(),
    maxPoints: Int = DEFAULT_MAX_CHART_POINTS,
    emptyLabel: String = "Collecting telemetry...",
    secondaryValues: List<Float> = emptyList(),
    secondaryXFractions: List<Float> = emptyList(),
    secondaryLineColor: Color = Color.Unspecified,
    secondaryMinY: Float? = null,
    secondaryMaxY: Float? = null,
    secondaryYAxisValueFormatter: ((Float) -> String)? = null,
    highlightRanges: List<ClosedFloatingPointRange<Float>> = emptyList(),
    highlightColor: Color = lineColor,
    selectedFraction: Float? = null,
    selectedFractionProvider: (() -> Float?)? = null,
    onScrubFractionChange: ((Float?) -> Unit)? = null,
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    val crosshairColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
    val dotInnerColor = MaterialTheme.colorScheme.surfaceContainer
    val axisLabelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val axisTextStyle = MaterialTheme.typography.labelSmall.copy(
        fontSize = 10.sp,
        lineHeight = 14.sp,
        fontFeatureSettings = "tnum",
    )

    val primarySeries = remember(values, xFractions, maxPoints) {
        if (xFractions.size == values.size) {
            downsampleMinMaxXY(xFractions, values, maxPoints)
        } else {
            DownsampledSeries(
                xFractions = emptyList(),
                values = downsampleMinMax(values, maxPoints),
            )
        }
    }
    val chartValues = primarySeries.values
    val chartXFractions = primarySeries.xFractions

    val secondarySeries = remember(secondaryValues, secondaryXFractions, maxPoints) {
        if (secondaryValues.size < 2) {
            DownsampledSeries(emptyList(), emptyList())
        } else if (secondaryXFractions.size == secondaryValues.size) {
            downsampleMinMaxXY(secondaryXFractions, secondaryValues, maxPoints)
        } else {
            DownsampledSeries(
                xFractions = emptyList(),
                values = downsampleMinMax(secondaryValues, maxPoints),
            )
        }
    }
    val secondaryChartValues = secondarySeries.values
    val secondaryChartXFractions = secondarySeries.xFractions
    val hasSecondary = secondaryChartValues.size >= 2 && secondaryLineColor != Color.Unspecified

    if (chartValues.size < 2) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(height),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = emptyLabel,
                style = MaterialTheme.typography.bodyMedium,
                color = axisLabelColor,
            )
        }
        return
    }

    val safeSteps = yAxisSteps.coerceAtLeast(1)
    val axisBounds = remember(chartValues, minY, maxY) {
        resolveAxisBounds(chartValues, minY, maxY)
    }
    val effectiveMin = axisBounds.first
    val effectiveMax = axisBounds.second

    val secondaryAxisBounds = remember(secondaryChartValues, secondaryMinY, secondaryMaxY, hasSecondary) {
        if (hasSecondary) {
            resolveAxisBounds(secondaryChartValues, secondaryMinY, secondaryMaxY)
        } else {
            0f to 1f
        }
    }
    val secondaryEffectiveMin = secondaryAxisBounds.first
    val secondaryEffectiveMax = secondaryAxisBounds.second

    val yLabels = remember(effectiveMin, effectiveMax, safeSteps, yAxisValueFormatter) {
        val span = effectiveMax - effectiveMin
        List(safeSteps + 1) { step ->
            val tickValue = effectiveMax - span * (step.toFloat() / safeSteps)
            yAxisValueFormatter(tickValue)
        }
    }

    val secondaryYLabels = remember(
        hasSecondary,
        secondaryEffectiveMin,
        secondaryEffectiveMax,
        safeSteps,
        secondaryYAxisValueFormatter,
    ) {
        if (!hasSecondary || secondaryYAxisValueFormatter == null) {
            emptyList()
        } else {
            val span = secondaryEffectiveMax - secondaryEffectiveMin
            List(safeSteps + 1) { step ->
                val tickValue = secondaryEffectiveMax - span * (step.toFloat() / safeSteps)
                secondaryYAxisValueFormatter(tickValue)
            }
        }
    }

    val isInteractive = onScrubFractionChange != null
    val latestOnScrub by rememberUpdatedState(onScrubFractionChange)
    val latestSelectedFraction by rememberUpdatedState(selectedFraction)
    val latestSelectedFractionProvider by rememberUpdatedState(selectedFractionProvider)
    val latestLineColorProvider by rememberUpdatedState(lineColorProvider)

    // Reuse Skia Path buffers across live ticks via Path.rewind() instead of reallocating.
    val reusableLinePath = remember { Path() }
    val reusableFillPath = remember { Path() }
    val reusableSecondaryPath = remember { Path() }

    Row(modifier = modifier.fillMaxWidth()) {
        if (showAxisLabels) {
            Column(
                modifier = Modifier
                    .height(height)
                    .padding(end = 8.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                yLabels.forEach { label ->
                    Text(
                        text = label,
                        style = axisTextStyle,
                        color = axisLabelColor,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }

        Column(modifier = Modifier.weight(1f)) {
            Spacer(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(height)
                    .pointerInput(isInteractive) {
                        if (!isInteractive) return@pointerInput
                        val padPx = 4.dp.toPx()
                        detectTapGestures { offset ->
                            val chartWidth = (size.width - padPx * 2f).coerceAtLeast(1f)
                            val frac = ((offset.x - padPx) / chartWidth).coerceIn(0f, 1f)
                            latestOnScrub?.invoke(frac)
                        }
                    }
                    .pointerInput(isInteractive) {
                        if (!isInteractive) return@pointerInput
                        val padPx = 4.dp.toPx()
                        detectHorizontalDragGestures(
                            onDragStart = { offset ->
                                val chartWidth = (size.width - padPx * 2f).coerceAtLeast(1f)
                                val frac = ((offset.x - padPx) / chartWidth).coerceIn(0f, 1f)
                                latestOnScrub?.invoke(frac)
                            },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                val chartWidth = (size.width - padPx * 2f).coerceAtLeast(1f)
                                val frac = ((change.position.x - padPx) / chartWidth).coerceIn(0f, 1f)
                                latestOnScrub?.invoke(frac)
                            },
                        )
                    }
                    .drawWithCache {
                        val paddingHorizontal = 4.dp.toPx()
                        val paddingVertical = 7.dp.toPx()
                        val chartWidth = (size.width - paddingHorizontal * 2).coerceAtLeast(1f)
                        val chartHeight = (size.height - paddingVertical * 2).coerceAtLeast(1f)
                        val range = (effectiveMax - effectiveMin).coerceAtLeast(1f)

                        val count = chartValues.size
                        val useSmoothCurve = count <= SMOOTH_CURVE_THRESHOLD

                        val linePath = populateSeriesPath(
                            target = reusableLinePath,
                            values = chartValues,
                            xFractions = chartXFractions,
                            minVal = effectiveMin,
                            maxVal = effectiveMax,
                            paddingHorizontal = paddingHorizontal,
                            paddingVertical = paddingVertical,
                            chartWidth = chartWidth,
                            chartHeight = chartHeight,
                            useSmoothCurve = useSmoothCurve,
                        )

                        val lastNorm = ((chartValues[count - 1] - effectiveMin) / range).coerceIn(0f, 1f)
                        val hasExplicitX = chartXFractions.size == count
                        val firstX = if (hasExplicitX) {
                            paddingHorizontal + chartXFractions.first().coerceIn(0f, 1f) * chartWidth
                        } else {
                            paddingHorizontal
                        }
                        val lastX = if (hasExplicitX) {
                            paddingHorizontal + chartXFractions.last().coerceIn(0f, 1f) * chartWidth
                        } else {
                            paddingHorizontal + chartWidth
                        }
                        val lastY = paddingVertical + chartHeight * (1f - lastNorm)
                        val bottomY = paddingVertical + chartHeight
                        val hasZeroReference = effectiveMin < 0f && effectiveMax >= 0f
                        val baselineY = if (hasZeroReference) {
                            val zeroNorm = ((0f - effectiveMin) / range).coerceIn(0f, 1f)
                            paddingVertical + chartHeight * (1f - zeroNorm)
                        } else {
                            bottomY
                        }
                        val zeroLineColor = gridColor.copy(alpha = 0.9f)

                        val fillPath = reusableFillPath.apply {
                            rewind()
                            addPath(linePath)
                            lineTo(lastX, baselineY)
                            lineTo(firstX, baselineY)
                            close()
                        }

                        val zeroFraction = if (hasZeroReference) {
                            ((baselineY - paddingVertical) / chartHeight).coerceIn(0.05f, 0.95f)
                        } else {
                            1f
                        }

                        val fillBrush = buildAreaFillBrush(
                            lineColor = lineColor,
                            peakAlpha = 0.28f,
                            baseAlpha = 0.02f,
                            effectiveMax = effectiveMax,
                            hasZeroReference = hasZeroReference,
                            zeroFraction = zeroFraction,
                            startY = paddingVertical,
                            endY = bottomY,
                        )

                        val lineStroke = Stroke(
                            width = if (useSmoothCurve) 2.5.dp.toPx() else 2.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = if (useSmoothCurve) StrokeJoin.Round else StrokeJoin.Bevel,
                        )

                        val secondaryPath = if (hasSecondary) {
                            populateSeriesPath(
                                target = reusableSecondaryPath,
                                values = secondaryChartValues,
                                xFractions = secondaryChartXFractions,
                                minVal = secondaryEffectiveMin,
                                maxVal = secondaryEffectiveMax,
                                paddingHorizontal = paddingHorizontal,
                                paddingVertical = paddingVertical,
                                chartWidth = chartWidth,
                                chartHeight = chartHeight,
                                useSmoothCurve = secondaryChartValues.size <= SMOOTH_CURVE_THRESHOLD,
                            )
                        } else {
                            null
                        }
                        val secondaryStroke = if (hasSecondary) {
                            Stroke(
                                width = 1.8.dp.toPx(),
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 7f), 0f),
                            )
                        } else {
                            null
                        }

                        val gridDashEffect = if (showGrid) {
                            PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
                        } else {
                            null
                        }
                        val gridStrokeWidth = 1.dp.toPx()
                        val haloRadius = 7.dp.toPx()
                        val dotRadius = 3.5.dp.toPx()
                        val lastOffset = Offset(lastX, lastY)

                        val hasHighlights = highlightRanges.isNotEmpty()
                        val minSpanPx = 2.dp.toPx()
                        // Flat primitive [left0, right0, left1, right1, ...] avoids Pair/Iterator allocations.
                        val highlightPixelSpans = if (hasHighlights) {
                            FloatArray(highlightRanges.size * 2).also { spans ->
                                for (i in highlightRanges.indices) {
                                    val span = highlightRanges[i]
                                    val left = paddingHorizontal + span.start.coerceIn(0f, 1f) * chartWidth
                                    val right = (paddingHorizontal + span.endInclusive.coerceIn(0f, 1f) * chartWidth)
                                        .coerceAtLeast(left + minSpanPx)
                                    spans[i * 2] = left
                                    spans[i * 2 + 1] = right
                                }
                            }
                        } else {
                            FloatArray(0)
                        }
                        val highlightBandColor = highlightColor.copy(alpha = 0.12f)
                        val highlightTopBarColor = highlightColor.copy(alpha = 0.85f)
                        val highlightTopBarHeight = 2.5.dp.toPx()
                        val dimmedFillBrush = if (hasHighlights) {
                            buildAreaFillBrush(
                                lineColor = lineColor,
                                peakAlpha = 0.08f,
                                baseAlpha = 0.01f,
                                effectiveMax = effectiveMax,
                                hasZeroReference = hasZeroReference,
                                zeroFraction = zeroFraction,
                                startY = paddingVertical,
                                endY = bottomY,
                            )
                        } else {
                            null
                        }
                        val dimmedLineColor = lineColor.copy(alpha = 0.22f)
                        val dimmedSecondaryColor = secondaryLineColor.copy(alpha = 0.25f)

                        onDrawBehind {
                            val activeLineColor = latestLineColorProvider?.invoke() ?: lineColor
                            val activeSelectedFraction =
                                latestSelectedFractionProvider?.invoke() ?: latestSelectedFraction

                            if (showGrid) {
                                for (step in 0..safeSteps) {
                                    val y = paddingVertical + chartHeight * (step.toFloat() / safeSteps)
                                    drawLine(
                                        color = gridColor,
                                        start = Offset(paddingHorizontal, y),
                                        end = Offset(paddingHorizontal + chartWidth, y),
                                        strokeWidth = gridStrokeWidth,
                                        pathEffect = gridDashEffect,
                                    )
                                }
                                if (hasZeroReference) {
                                    drawLine(
                                        color = zeroLineColor,
                                        start = Offset(paddingHorizontal, baselineY),
                                        end = Offset(paddingHorizontal + chartWidth, baselineY),
                                        strokeWidth = gridStrokeWidth * 1.25f,
                                    )
                                }
                            }

                            if (!hasHighlights) {
                                drawPath(path = fillPath, brush = fillBrush)
                                drawPath(path = linePath, color = activeLineColor, style = lineStroke)

                                if (secondaryPath != null && secondaryStroke != null) {
                                    drawPath(
                                        path = secondaryPath,
                                        color = secondaryLineColor.copy(alpha = 0.9f),
                                        style = secondaryStroke,
                                    )
                                }

                                if (activeSelectedFraction == null) {
                                    drawCircle(
                                        color = activeLineColor.copy(alpha = 0.25f),
                                        radius = haloRadius,
                                        center = lastOffset,
                                    )
                                    drawCircle(color = activeLineColor, radius = dotRadius, center = lastOffset)
                                }
                            } else {
                                var idx = 0
                                while (idx < highlightPixelSpans.size) {
                                    val left = highlightPixelSpans[idx]
                                    val right = highlightPixelSpans[idx + 1]
                                    val spanWidth = (right - left).coerceAtLeast(1f)
                                    drawRect(
                                        color = highlightBandColor,
                                        topLeft = Offset(left, paddingVertical),
                                        size = Size(spanWidth, chartHeight),
                                    )
                                    drawRect(
                                        color = highlightTopBarColor,
                                        topLeft = Offset(left, paddingVertical),
                                        size = Size(spanWidth, highlightTopBarHeight),
                                    )
                                    idx += 2
                                }

                                if (dimmedFillBrush != null) {
                                    drawPath(path = fillPath, brush = dimmedFillBrush)
                                }
                                drawPath(path = linePath, color = dimmedLineColor, style = lineStroke)
                                if (secondaryPath != null && secondaryStroke != null) {
                                    drawPath(
                                        path = secondaryPath,
                                        color = dimmedSecondaryColor,
                                        style = secondaryStroke,
                                    )
                                }

                                idx = 0
                                while (idx < highlightPixelSpans.size) {
                                    val left = highlightPixelSpans[idx]
                                    val right = highlightPixelSpans[idx + 1]
                                    clipRect(
                                        left = left,
                                        top = 0f,
                                        right = right,
                                        bottom = size.height,
                                    ) {
                                        drawPath(path = fillPath, brush = fillBrush)
                                        drawPath(path = linePath, color = activeLineColor, style = lineStroke)
                                        if (secondaryPath != null && secondaryStroke != null) {
                                            drawPath(
                                                path = secondaryPath,
                                                color = secondaryLineColor.copy(alpha = 0.95f),
                                                style = secondaryStroke,
                                            )
                                        }
                                    }
                                    idx += 2
                                }
                            }
                        }
                    }
                    .drawBehind {
                        val frac = latestSelectedFractionProvider?.invoke()
                            ?: latestSelectedFraction
                            ?: return@drawBehind
                        val activeLineColor = latestLineColorProvider?.invoke() ?: lineColor
                        val paddingHorizontal = 4.dp.toPx()
                        val paddingVertical = 7.dp.toPx()
                        val chartWidth = (size.width - paddingHorizontal * 2).coerceAtLeast(1f)
                        val chartHeight = (size.height - paddingVertical * 2).coerceAtLeast(1f)
                        val scrubX = paddingHorizontal + frac.coerceIn(0f, 1f) * chartWidth
                        val bottomY = paddingVertical + chartHeight

                        drawLine(
                            color = crosshairColor,
                            start = Offset(scrubX, paddingVertical),
                            end = Offset(scrubX, bottomY),
                            strokeWidth = 1.25.dp.toPx(),
                        )

                        val primaryVal = interpolateValueAtFraction(chartValues, chartXFractions, frac)
                        if (primaryVal != null) {
                            val range = (effectiveMax - effectiveMin).coerceAtLeast(1f)
                            val norm = ((primaryVal - effectiveMin) / range).coerceIn(0f, 1f)
                            val dotY = paddingVertical + chartHeight * (1f - norm)
                            val center = Offset(scrubX, dotY)
                            drawCircle(color = activeLineColor.copy(alpha = 0.25f), radius = 9.dp.toPx(), center = center)
                            drawCircle(color = activeLineColor, radius = 4.5.dp.toPx(), center = center)
                            drawCircle(color = dotInnerColor, radius = 2.dp.toPx(), center = center)
                        }

                        if (hasSecondary) {
                            val secVal = interpolateValueAtFraction(
                                secondaryChartValues,
                                secondaryChartXFractions,
                                frac,
                            )
                            if (secVal != null) {
                                val secRange = (secondaryEffectiveMax - secondaryEffectiveMin).coerceAtLeast(1f)
                                val secNorm = ((secVal - secondaryEffectiveMin) / secRange).coerceIn(0f, 1f)
                                val secY = paddingVertical + chartHeight * (1f - secNorm)
                                val secCenter = Offset(scrubX, secY)
                                drawCircle(
                                    color = secondaryLineColor.copy(alpha = 0.25f),
                                    radius = 7.5.dp.toPx(),
                                    center = secCenter,
                                )
                                drawCircle(color = secondaryLineColor, radius = 3.8.dp.toPx(), center = secCenter)
                                drawCircle(color = dotInnerColor, radius = 1.6.dp.toPx(), center = secCenter)
                            }
                        }
                    },
            )

            if (showAxisLabels && xAxisLabels.isNotEmpty()) {
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    xAxisLabels.forEach { label ->
                        Text(
                            text = label,
                            style = axisTextStyle,
                            color = axisLabelColor,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }

        if (showAxisLabels && secondaryYLabels.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .height(height)
                    .padding(start = 8.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.Start,
            ) {
                secondaryYLabels.forEach { label ->
                    Text(
                        text = label,
                        style = axisTextStyle,
                        color = secondaryLineColor,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}
