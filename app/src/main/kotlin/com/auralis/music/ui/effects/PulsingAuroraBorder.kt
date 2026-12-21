package com.auralis.music.ui.effects

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.auralis.music.ui.theme.LocalAuralisColors
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Pure arc-length helper that builds a partial rounded-rectangle perimeter path
 * from top-center clockwise up to [fraction] (0f..1f) and returns the exact head coordinate.
 * Inspired by folia-major's pulsingBorderProgressShader.ts.
 */
internal fun buildPerimeterProgressPath(
    width: Float,
    height: Float,
    cornerRadius: Float,
    inset: Float,
    fraction: Float,
    outPath: Path
): Offset {
    outPath.reset()
    val w = (width - inset * 2f).coerceAtLeast(2f)
    val h = (height - inset * 2f).coerceAtLeast(2f)
    val r = cornerRadius.coerceIn(0f, min(w, h) / 2f)
    val left = inset
    val top = inset
    val right = inset + w
    val bottom = inset + h
    val midX = (left + right) / 2f

    val topHalf = (w / 2f - r).coerceAtLeast(0f)
    val arcLen = (0.5 * PI * r).toFloat()
    val sideH = (h - 2f * r).coerceAtLeast(0f)
    val botW = (w - 2f * r).coerceAtLeast(0f)
    val totalPerimeter = 2f * (w - 2f * r) + 2f * sideH + 4f * arcLen

    val clamped = fraction.coerceIn(0f, 1f)
    var remaining = totalPerimeter * clamped
    outPath.moveTo(midX, top)
    var head = Offset(midX, top)
    if (remaining <= 0.01f) return head

    // 1. Top-center -> top-right corner start
    if (topHalf > 0f) {
        val seg = min(remaining, topHalf)
        head = Offset(midX + seg, top)
        outPath.lineTo(head.x, head.y)
        remaining -= seg
        if (remaining <= 0.01f) return head
    }

    // Helper for quarter arc
    fun stepArc(cx: Float, cy: Float, startDeg: Float): Boolean {
        if (arcLen <= 0f) return false
        val seg = min(remaining, arcLen)
        val sweepDeg = 90f * (seg / arcLen)
        outPath.arcTo(
            rect = Rect(cx - r, cy - r, cx + r, cy + r),
            startAngleDegrees = startDeg,
            sweepAngleDegrees = sweepDeg,
            forceMoveTo = false
        )
        val endRad = ((startDeg + sweepDeg) * PI / 180.0)
        head = Offset(cx + (cos(endRad) * r).toFloat(), cy + (sin(endRad) * r).toFloat())
        remaining -= seg
        return remaining <= 0.01f
    }

    // 2. Top-right arc (-90 -> 0)
    if (stepArc(right - r, top + r, -90f)) return head

    // 3. Right edge
    if (sideH > 0f) {
        val seg = min(remaining, sideH)
        head = Offset(right, top + r + seg)
        outPath.lineTo(head.x, head.y)
        remaining -= seg
        if (remaining <= 0.01f) return head
    }

    // 4. Bottom-right arc (0 -> 90)
    if (stepArc(right - r, bottom - r, 0f)) return head

    // 5. Bottom edge (right -> left)
    if (botW > 0f) {
        val seg = min(remaining, botW)
        head = Offset(right - r - seg, bottom)
        outPath.lineTo(head.x, head.y)
        remaining -= seg
        if (remaining <= 0.01f) return head
    }

    // 6. Bottom-left arc (90 -> 180)
    if (stepArc(left + r, bottom - r, 90f)) return head

    // 7. Left edge (bottom -> top)
    if (sideH > 0f) {
        val seg = min(remaining, sideH)
        head = Offset(left, bottom - r - seg)
        outPath.lineTo(head.x, head.y)
        remaining -= seg
        if (remaining <= 0.01f) return head
    }

    // 8. Top-left arc (180 -> 270)
    if (stepArc(left + r, top + r, 180f)) return head

    // 9. Top-left -> top-center
    if (topHalf > 0f && remaining > 0.01f) {
        val seg = min(remaining, topHalf)
        head = Offset(left + r + seg, top)
        outPath.lineTo(head.x, head.y)
    }
    return head
}

/**
 * Heartbeat-pulsing luminous progress border traveling smoothly along a rounded container's
 * perimeter at constant arc-length speed, with a glowing comet tip.
 */
fun Modifier.pulsingProgressBorder(
    progress: Float,
    isPlaying: Boolean,
    cornerRadius: Dp = 22.dp,
    strokeWidth: Dp = 2.dp
): Modifier = composed {
    val ext = LocalAuralisColors.current
    val infinite = rememberInfiniteTransition(label = "borderHeartbeat")
    val pulse by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isPlaying) 1400 else 3200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseVal"
    )
    val path = remember { Path() }

    drawWithContent {
        drawContent()
        val strokePx = strokeWidth.toPx()
        val inset = strokePx / 2f
        val radiusPx = cornerRadius.toPx()
        val clamped = progress.coerceIn(0f, 1f)
        if (clamped <= 0.002f) return@drawWithContent

        val head = buildPerimeterProgressPath(
            width = size.width,
            height = size.height,
            cornerRadius = radiusPx,
            inset = inset,
            fraction = clamped,
            outPath = path
        )

        val alphaBoost = if (isPlaying) lerp(0.55f, 0.92f, pulse) else 0.35f
        val lineTint = if (ext.isDark) Color.White else Color(0xFF141418)
        drawPath(
            path = path,
            color = lineTint.copy(alpha = alphaBoost * 0.72f),
            style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        // Subtle luminous breathing comet head
        val haloRadius = lerp(4.dp.toPx(), 7.dp.toPx(), if (isPlaying) pulse else 0.15f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(lineTint.copy(alpha = 0.55f * alphaBoost), Color.Transparent),
                center = head,
                radius = haloRadius
            ),
            radius = haloRadius,
            center = head
        )
        drawCircle(
            color = lineTint.copy(alpha = 0.95f * alphaBoost),
            radius = strokePx * 0.9f,
            center = head
        )
    }
}

/**
 * Folia-inspired Automix / Track Handoff Ring Overlay:
 * briefly sweeps a dual-arc crossover ring (outgoing neutral arc receding while incoming
 * aurora arc sweeps clockwise with a glowing head and soft radial bloom) whenever the active
 * track changes inside the Now Playing screen. Never blocks user touch events.
 */
@Composable
fun TrackTransitionRingOverlay(
    trackId: String?,
    modifier: Modifier = Modifier
) {
    val ext = LocalAuralisColors.current
    val sweep = remember { Animatable(0f) }
    val ringAlpha = remember { Animatable(0f) }
    var lastSeenId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(trackId) {
        if (trackId == null) return@LaunchedEffect
        if (lastSeenId == null) {
            lastSeenId = trackId
            return@LaunchedEffect
        }
        if (lastSeenId == trackId) return@LaunchedEffect
        lastSeenId = trackId

        sweep.snapTo(0f)
        ringAlpha.snapTo(0f)
        launch { ringAlpha.animateTo(1f, tween(180, easing = FastOutSlowInEasing)) }
        sweep.animateTo(1f, tween(760, easing = LinearEasing))
        ringAlpha.animateTo(0f, tween(280, easing = FastOutSlowInEasing))
    }

    val currentAlpha = ringAlpha.value
    if (currentAlpha <= 0.01f) return

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(186.dp)) {
            val t = sweep.value.coerceIn(0f, 1f)
            val radius = size.minDimension * 0.36f
            val center = Offset(size.width / 2f, size.height / 2f)
            val arcTopLeft = Offset(center.x - radius, center.y - radius)
            val arcSize = Size(radius * 2f, radius * 2f)
            val strokePx = 2.6.dp.toPx()

            // Soft gathering radial bloom peaking near crossover
            val bloomStrength = sin(t * PI).toFloat() * currentAlpha
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        ext.accentCyan.copy(alpha = 0.24f * bloomStrength),
                        ext.accentViolet.copy(alpha = 0.12f * bloomStrength),
                        Color.Transparent
                    ),
                    center = center,
                    radius = size.minDimension * 0.56f
                ),
                radius = size.minDimension * 0.56f,
                center = center
            )

            // Outgoing receding arc (ahead of the moving head)
            val startDeg = -90f + t * 360f
            val outgoingSweep = (1f - t) * 360f
            if (outgoingSweep > 1f) {
                drawArc(
                    color = ext.playerOnSurface.copy(alpha = 0.32f * currentAlpha),
                    startAngle = startDeg,
                    sweepAngle = outgoingSweep,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round)
                )
            }

            // Incoming aurora arc (behind the moving head)
            val incomingSweep = t * 360f
            if (incomingSweep > 1f) {
                drawArc(
                    brush = Brush.sweepGradient(
                        colors = listOf(ext.accentCyan, ext.accentViolet, ext.accentRose, ext.accentCyan),
                        center = center
                    ),
                    startAngle = -90f,
                    sweepAngle = incomingSweep,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    alpha = currentAlpha,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )
            }

            // Moving comet head along perimeter
            val headRad = (startDeg * PI / 180.0)
            val headPos = Offset(
                center.x + (cos(headRad) * radius).toFloat(),
                center.y + (sin(headRad) * radius).toFloat()
            )
            drawCircle(
                color = ext.accentCyan.copy(alpha = 0.32f * currentAlpha),
                radius = 9.dp.toPx(),
                center = headPos
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.95f * currentAlpha),
                radius = 3.dp.toPx(),
                center = headPos
            )
        }
    }
}

/**
 * Interactive 3D Metro/Folia-style perspective press tilt (inspired by useRadioCardTilt.ts).
 * Tilts smoothly toward the user's touch coordinates without consuming clicks or drags.
 */
fun Modifier.interactiveTilt3D(
    maxDegrees: Float = 7f,
    pressScale: Float = 0.975f
): Modifier = composed {
    val scope = rememberCoroutineScope()
    val rotX = remember { Animatable(0f) }
    val rotY = remember { Animatable(0f) }
    val scale = remember { Animatable(1f) }
    var cardW by remember { mutableFloatStateOf(1f) }
    var cardH by remember { mutableFloatStateOf(1f) }

    val tiltSpring = spring<Float>(dampingRatio = 0.68f, stiffness = Spring.StiffnessMediumLow)

    this
        .onSizeChanged {
            cardW = it.width.toFloat().coerceAtLeast(1f)
            cardH = it.height.toFloat().coerceAtLeast(1f)
        }
        .pointerInput(maxDegrees, pressScale) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val nx = ((down.position.x / cardW) * 2f - 1f).coerceIn(-1f, 1f)
                val ny = ((down.position.y / cardH) * 2f - 1f).coerceIn(-1f, 1f)
                scope.launch {
                    launch { rotY.animateTo(nx * maxDegrees, tiltSpring) }
                    launch { rotX.animateTo(-ny * maxDegrees, tiltSpring) }
                    launch { scale.animateTo(pressScale, tiltSpring) }
                }
                while (true) {
                    val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                    val active = event.changes.firstOrNull { it.pressed }
                    if (active == null) {
                        scope.launch {
                            launch { rotX.animateTo(0f, tiltSpring) }
                            launch { rotY.animateTo(0f, tiltSpring) }
                            launch { scale.animateTo(1f, tiltSpring) }
                        }
                        break
                    } else {
                        val mx = ((active.position.x / cardW) * 2f - 1f).coerceIn(-1f, 1f)
                        val my = ((active.position.y / cardH) * 2f - 1f).coerceIn(-1f, 1f)
                        scope.launch {
                            rotY.snapTo(mx * maxDegrees)
                            rotX.snapTo(-my * maxDegrees)
                        }
                    }
                }
            }
        }
        .graphicsLayer {
            rotationX = rotX.value
            rotationY = rotY.value
            scaleX = scale.value
            scaleY = scale.value
            cameraDistance = 14f * density
        }
}
