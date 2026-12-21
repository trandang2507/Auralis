package com.auralis.music.ui.effects

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.auralis.music.R
import com.auralis.music.ui.theme.LocalAuralisColors
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Choreographed cold-start launch intro inspired by Mochy-Music's LaunchIntro:
 * displays the glowing Auralis emblem with an aurora shockwave ring, then flies and scales
 * seamlessly into the Home header logo while Home sections rise in a gentle staggered wave.
 */
@Stable
class AuralisLaunchState(startActive: Boolean) {
    var active by mutableStateOf(startActive)
    var targetBounds by mutableStateOf<Rect?>(null)
    val flight = Animatable(if (startActive) 0f else 1f)
    val ringExpand = Animatable(0f)
    val homeReveal = Animatable(if (startActive) 0f else 1f)
}

val LocalAuralisLaunchState = compositionLocalOf<AuralisLaunchState?> { null }

private val FlightEasing = CubicBezierEasing(0.55f, 0f, 0.1f, 1f)

fun Modifier.auralisLaunchLogoTarget(): Modifier = this
    .onGloballyPositioned { coords ->
        // Marker helper updated via composable hook below when inside LaunchState scope
    }

@Composable
fun Modifier.bindLaunchLogoTarget(): Modifier {
    val state = LocalAuralisLaunchState.current ?: return this
    return this
        .onGloballyPositioned { coords ->
            val bounds = coords.boundsInRoot()
            if (bounds.width > 1f && bounds.height > 1f) {
                state.targetBounds = bounds
            }
        }
        .graphicsLayer {
            // Keep target invisible until the flying emblem lands seamlessly on top of it
            alpha = if (!state.active) 1f else ((state.flight.value - 0.88f) / 0.12f).coerceIn(0f, 1f)
        }
}

@Composable
fun Modifier.auralisLaunchRise(index: Int): Modifier {
    val state = LocalAuralisLaunchState.current ?: return this
    val density = LocalDensity.current
    return this.graphicsLayer {
        if (!state.active) return@graphicsLayer
        val delayFrac = (index.coerceAtMost(6) * 0.09f)
        val localT = ((state.homeReveal.value - delayFrac) / (1f - delayFrac).coerceAtLeast(0.2f))
            .coerceIn(0f, 1f)
        val eased = FastOutSlowInEasing.transform(localT)
        alpha = eased
        translationY = (1f - eased) * with(density) { 26.dp.toPx() }
    }
}

@Composable
fun rememberAuralisLaunchState(startActive: Boolean): AuralisLaunchState {
    val state = remember { AuralisLaunchState(startActive = startActive) }

    // Keyed strictly on the stable state instance so parent recompositions can NEVER cancel the intro mid-flight.
    LaunchedEffect(state) {
        if (!state.active) return@LaunchedEffect
        try {
            withTimeoutOrNull(1800L) {
                state.ringExpand.animateTo(1f, tween(240, easing = FastOutSlowInEasing))
                delay(60L)
                coroutineScope {
                    launch {
                        state.flight.animateTo(1f, tween(440, easing = FlightEasing))
                    }
                    launch {
                        delay(180L)
                        state.homeReveal.animateTo(1f, tween(340, easing = FastOutSlowInEasing))
                    }
                }
            }
        } finally {
            state.active = false
        }
    }

    return state
}

@Composable
fun AuralisLaunchIntroOverlay(
    state: AuralisLaunchState,
    modifier: Modifier = Modifier
) {
    if (!state.active) return
    val ext = LocalAuralisColors.current
    val density = LocalDensity.current
    val bgColor = MaterialTheme.colorScheme.background
    val flightT = state.flight.value
    val ringT = state.ringExpand.value

    // Veil dissolves gracefully as the emblem takes flight
    val veilAlpha = (1f - (flightT / 0.78f)).coerceIn(0f, 1f)
    val emblemAlpha = if (flightT > 0.90f) (1f - (flightT - 0.90f) / 0.10f).coerceIn(0f, 1f) else 1f

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val rootW = constraints.maxWidth.toFloat()
        val rootH = constraints.maxHeight.toFloat()

        // Solid-to-transparent aurora backdrop veil
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = veilAlpha }
                .background(bgColor)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val maxR = size.minDimension * 0.44f
                val shimmerColor = if (ext.isDark) Color.White else Color(0xFF18181E)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            shimmerColor.copy(alpha = (if (ext.isDark) 0.12f else 0.08f) * (1f - flightT * 0.6f)),
                            Color.Transparent
                        ),
                        center = center,
                        radius = maxR
                    ),
                    radius = maxR,
                    center = center
                )

                // Expanding minimal monochrome shockwave ring
                val shockR = lerp(with(density) { 46.dp.toPx() }, with(density) { 148.dp.toPx() }, ringT)
                val shockAlpha = (1f - ringT).coerceIn(0f, 1f) * (if (ext.isDark) 0.36f else 0.24f)
                if (shockAlpha > 0.01f) {
                    drawCircle(
                        color = shimmerColor,
                        radius = shockR,
                        center = center,
                        alpha = shockAlpha,
                        style = Stroke(width = 1.6.dp.toPx())
                    )
                }
            }
        }

        // Flying Auralis brand mark
        val startSizePx = with(density) { 104.dp.toPx() }
        val startCenterX = rootW / 2f
        val startCenterY = rootH / 2f

        val target = state.targetBounds
        val endSizePx = target?.width ?: with(density) { 34.dp.toPx() }
        val endCenterX = target?.center?.x ?: with(density) { 37.dp.toPx() }
        val endCenterY = target?.center?.y ?: with(density) { 64.dp.toPx() }

        val currentX = lerp(startCenterX, endCenterX, flightT)
        val currentY = lerp(startCenterY, endCenterY, flightT)
        val currentScale = lerp(1f, (endSizePx / startSizePx).coerceIn(0.25f, 1f), flightT)
        val currentCorner = lerp(28f, 10f, flightT)

        Image(
            painter = painterResource(id = R.drawable.auralis_brand_logo),
            contentDescription = "Auralis Launch",
            modifier = Modifier
                .size(104.dp)
                .graphicsLayer {
                    translationX = currentX - startSizePx / 2f
                    translationY = currentY - startSizePx / 2f
                    scaleX = currentScale
                    scaleY = currentScale
                    alpha = emblemAlpha
                }
                .shadow(
                    elevation = lerp(18f, 2f, flightT).dp,
                    shape = RoundedCornerShape(currentCorner.dp),
                    ambientColor = Color.Black.copy(alpha = 0.35f),
                    spotColor = Color.Black.copy(alpha = 0.45f)
                )
                .clip(RoundedCornerShape(currentCorner.dp))
        )
    }
}
