package com.auralis.music.ui.effects

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auralis.music.data.model.formatMillis
import com.auralis.music.ui.theme.LocalAuralisColors
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Flagship Progress SeekBar (Apple Music / Mochy-Music craftsmanship):
 * - Flat mode: ultra-clean 4.5dp capsule bar that swells smoothly to 9.5dp under the finger
 * - Wave mode: sleek slim sine-wave (2.8dp stroke, subtle amplitude) with a crisp vertical pill
 *   handle — zero neon halo blob — plus haptic scrub ticks & monochrome frosted time tooltip.
 */
@Composable
fun SquigglySeekBar(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    isPlaying: Boolean,
    squigglyEnabled: Boolean,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ext = LocalAuralisColors.current
    val haptics = LocalAuralisHaptics.current
    val density = LocalDensity.current

    var widthPx by remember { mutableFloatStateOf(1f) }
    var isScrubbing by remember { mutableStateOf(false) }
    var lastHapticStep by remember { mutableIntStateOf(-1) }

    val rangeSpan = (valueRange.endInclusive - valueRange.start).coerceAtLeast(1f)
    val fraction = ((value - valueRange.start) / rangeSpan).coerceIn(0f, 1f)

    val waveAmpFraction by animateFloatAsState(
        targetValue = if (isPlaying && squigglyEnabled && !isScrubbing) 1f else 0f,
        animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
        label = "squigglyAmp"
    )
    val scrubLift by animateFloatAsState(
        targetValue = if (isScrubbing) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.70f, stiffness = 460f),
        label = "scrubLift"
    )

    val infinite = rememberInfiniteTransition(label = "squigglyPhase")
    val phase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wavePhase"
    )

    val wavePath = remember { Path() }
    val horizontalInsetPx = with(density) { 4.dp.toPx() }

    fun xToValue(x: Float): Float {
        val usable = (widthPx - horizontalInsetPx * 2f).coerceAtLeast(1f)
        val norm = ((x - horizontalInsetPx) / usable).coerceIn(0f, 1f)
        return valueRange.start + norm * rangeSpan
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(34.dp)
            .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) },
        contentAlignment = Alignment.Center
    ) {
        val usableWidth = (widthPx - horizontalInsetPx * 2f).coerceAtLeast(1f)
        val thumbCenterX = horizontalInsetPx + usableWidth * fraction
        val tooltipWidthPx = with(density) { 58.dp.toPx() }
        val tooltipX = (thumbCenterX - tooltipWidthPx / 2f).coerceIn(0f, (widthPx - tooltipWidthPx).coerceAtLeast(0f))

        AnimatedVisibility(
            visible = isScrubbing,
            enter = fadeIn(tween(110)) + scaleIn(initialScale = 0.86f, animationSpec = tween(140)),
            exit = fadeOut(tween(110)) + scaleOut(targetScale = 0.86f, animationSpec = tween(110)),
            modifier = Modifier
                .align(Alignment.TopStart)
                .offset { IntOffset(tooltipX.roundToInt(), with(density) { (-30).dp.roundToPx() }) }
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (ext.isDark) Color(0xF018181D) else Color(0xF2FFFFFF))
                    .border(0.65.dp, ext.chromeHairline, RoundedCornerShape(50))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = formatMillis(value.toLong()),
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 11.sp),
                    color = ext.playerOnSurface
                )
            }
        }

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .pointerInput(valueRange) {
                    detectTapGestures { offset ->
                        val next = xToValue(offset.x)
                        haptics.trigger(HapticCue.TICK)
                        onValueChange(next)
                        onValueChangeFinished()
                    }
                }
                .pointerInput(valueRange) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            isScrubbing = true
                            lastHapticStep = -1
                            haptics.trigger(HapticCue.TAP)
                            onValueChange(xToValue(offset.x))
                        },
                        onDragEnd = {
                            isScrubbing = false
                            haptics.trigger(HapticCue.TAP)
                            onValueChangeFinished()
                        },
                        onDragCancel = {
                            isScrubbing = false
                            onValueChangeFinished()
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            val nextVal = xToValue(change.position.x)
                            val pctStep = (((nextVal - valueRange.start) / rangeSpan) * 40f).toInt()
                            if (pctStep != lastHapticStep) {
                                lastHapticStep = pctStep
                                haptics.trigger(HapticCue.TICK)
                            }
                            onValueChange(nextVal)
                        }
                    )
                }
        ) {
            val cy = size.height / 2f
            val startX = horizontalInsetPx
            val endX = (size.width - horizontalInsetPx).coerceAtLeast(startX + 1f)
            val totalW = (endX - startX).coerceAtLeast(1f)
            val activeEndX = startX + totalW * fraction

            if (!squigglyEnabled || waveAmpFraction <= 0.01f) {
                // Sleek Apple Music / Mochy swelling capsule progress bar
                val trackH = (4.8.dp.toPx() + 4.8.dp.toPx() * scrubLift)
                val radius = CornerRadius(trackH / 2f, trackH / 2f)
                val top = cy - trackH / 2f

                drawRoundRect(
                    color = ext.playerOnSurface.copy(alpha = 0.20f + 0.08f * scrubLift),
                    topLeft = Offset(startX, top),
                    size = Size(totalW, trackH),
                    cornerRadius = radius
                )
                val fillW = (activeEndX - startX).coerceAtLeast(0f)
                if (fillW > 0.5f) {
                    drawRoundRect(
                        color = ext.playerOnSurface.copy(alpha = 0.94f),
                        topLeft = Offset(startX, top),
                        size = Size(fillW.coerceAtLeast(trackH), trackH),
                        cornerRadius = radius
                    )
                }
            } else {
                // Ultra-refined slim sine-wave progress track with crisp vertical pill handle
                val strokePx = 2.8.dp.toPx()

                // Inactive smooth hairline
                drawLine(
                    color = ext.playerOnSurface.copy(alpha = 0.22f),
                    start = Offset((activeEndX + 4.dp.toPx()).coerceAtMost(endX), cy),
                    end = Offset(endX, cy),
                    strokeWidth = strokePx,
                    cap = StrokeCap.Round
                )

                val activeLen = (activeEndX - startX).coerceAtLeast(0f)
                if (activeLen > 1f) {
                    val wavelengthPx = 26.dp.toPx()
                    val maxAmpPx = 2.6.dp.toPx() * waveAmpFraction
                    val stepPx = 2.5f
                    wavePath.reset()
                    var x = startX
                    var first = true
                    while (x <= activeEndX) {
                        val distFromThumb = (activeEndX - x).coerceAtLeast(0f)
                        val distFromStart = (x - startX).coerceAtLeast(0f)
                        val edgeTaper = minOf(
                            (distFromStart / 12.dp.toPx()).coerceIn(0f, 1f),
                            (distFromThumb / 14.dp.toPx()).coerceIn(0f, 1f)
                        )
                        val theta = ((x - startX) / wavelengthPx) * (2.0 * PI).toFloat() - phase
                        val y = cy + sin(theta) * maxAmpPx * edgeTaper
                        if (first) {
                            wavePath.moveTo(x, y)
                            first = false
                        } else {
                            wavePath.lineTo(x, y)
                        }
                        x += stepPx
                    }
                    wavePath.lineTo(activeEndX, cy)
                    drawPath(
                        path = wavePath,
                        color = ext.playerOnSurface.copy(alpha = 0.95f),
                        style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                }

                // Crisp minimalist vertical white pill cursor (zero glowing neon blob!)
                val pillW = 3.6.dp.toPx() + 1.2.dp.toPx() * scrubLift
                val pillH = 12.5.dp.toPx() + 3.5.dp.toPx() * scrubLift
                drawRoundRect(
                    color = ext.playerOnSurface,
                    topLeft = Offset(activeEndX - pillW / 2f, cy - pillH / 2f),
                    size = Size(pillW, pillH),
                    cornerRadius = CornerRadius(pillW / 2f, pillW / 2f)
                )
            }
        }
    }
}
