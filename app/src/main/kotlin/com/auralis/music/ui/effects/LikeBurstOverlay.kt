package com.auralis.music.ui.effects

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.auralis.music.ui.theme.AuroraCyan
import com.auralis.music.ui.theme.AuroraRose
import com.auralis.music.ui.theme.AuroraViolet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Celebratory Like Burst overlay inspired by Mochy-Music's LikeBurst:
 * triggered by double-tapping the album cover or tapping the Like button.
 * A glowing heart launches from tap/button to center stage, bursts coral-rose with
 * 10 radiating particles + expanding ring, then dives cleanly into the Like icon.
 */
@Stable
class LikeBurstState(private val scope: CoroutineScope) {
    var active by mutableStateOf(false)
        private set
    var buttonCenterInRoot by mutableStateOf<Offset?>(null)
    var originInRoot by mutableStateOf<Offset?>(null)
        private set

    val flyToCenter = Animatable(0f)
    val burstProgress = Animatable(0f)
    val diveHome = Animatable(0f)
    val heartScale = Animatable(0f)
    val buttonLandingScale = Animatable(1f)

    private var activeJob: Job? = null

    fun trigger(origin: Offset? = null) {
        activeJob?.cancel()
        originInRoot = origin ?: buttonCenterInRoot
        active = true
        activeJob = scope.launch {
            flyToCenter.snapTo(0f)
            burstProgress.snapTo(0f)
            diveHome.snapTo(0f)
            heartScale.snapTo(0.45f)

            // Phase 1: Arc from tap/button to center stage
            val p1 = launch { flyToCenter.animateTo(1f, tween(210, easing = FastOutSlowInEasing)) }
            val s1 = launch {
                heartScale.animateTo(
                    1.38f,
                    spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium)
                )
            }
            p1.join()
            s1.join()

            // Phase 2: Thump & radiate 10 aurora/rose particles
            val p2 = launch { burstProgress.animateTo(1f, tween(420, easing = FastOutSlowInEasing)) }
            val s2 = launch { heartScale.animateTo(1.05f, tween(220, easing = FastOutSlowInEasing)) }
            p2.join()
            s2.join()

            // Phase 3: Dive smoothly home into the Like button
            val p3 = launch { diveHome.animateTo(1f, tween(260, easing = FastOutLinearInEasing)) }
            val s3 = launch { heartScale.animateTo(0.32f, tween(260, easing = FastOutLinearInEasing)) }
            p3.join()
            s3.join()

            active = false

            // Phase 4: Spring landing bounce on the Like icon itself
            buttonLandingScale.snapTo(1.36f)
            buttonLandingScale.animateTo(
                1f,
                spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow)
            )
        }
    }
}

@Composable
fun rememberLikeBurstState(): LikeBurstState {
    val scope = rememberCoroutineScope()
    return remember(scope) { LikeBurstState(scope) }
}

@Composable
fun LikeBurstOverlay(
    state: LikeBurstState,
    modifier: Modifier = Modifier
) {
    if (!state.active) return
    val density = LocalDensity.current

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val center = Offset(constraints.maxWidth / 2f, constraints.maxHeight * 0.42f)
        val origin = state.originInRoot ?: center
        val home = state.buttonCenterInRoot ?: Offset(constraints.maxWidth * 0.85f, constraints.maxHeight * 0.65f)

        val fly = state.flyToCenter.value
        val burst = state.burstProgress.value
        val dive = state.diveHome.value

        val currentPos = if (dive <= 0.001f) {
            val midArcY = minOf(origin.y, center.y) - with(density) { 44.dp.toPx() }
            val x = lerp(origin.x, center.x, fly)
            val y = lerp(origin.y, center.y, fly) - sin(fly * PI).toFloat() * (origin.y - midArcY).coerceAtLeast(0f) * 0.25f
            Offset(x, y)
        } else {
            val x = lerp(center.x, home.x, dive)
            val y = lerp(center.y, home.y, dive)
            Offset(x, y)
        }

        val heartColor = lerp(Color.White, AuroraRose, (fly * 0.7f + burst * 0.6f).coerceIn(0f, 1f))
        val heartAlpha = (1f - (dive - 0.78f).coerceAtLeast(0f) / 0.22f).coerceIn(0f, 1f)

        // Radiating particles + expanding aurora ring around center during Phase 2
        if (burst > 0.01f && burst < 0.99f) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val ringRadius = lerp(24.dp.toPx(), 108.dp.toPx(), burst)
                val ringAlpha = (1f - burst).coerceIn(0f, 1f) * 0.65f
                drawCircle(
                    color = AuroraRose.copy(alpha = ringAlpha),
                    radius = ringRadius,
                    center = center,
                    style = Stroke(width = 3.dp.toPx() * (1f - burst * 0.5f))
                )

                val particleCount = 10
                val colors = listOf(AuroraRose, AuroraCyan, AuroraViolet, Color.White)
                for (i in 0 until particleCount) {
                    val angle = (i.toFloat() / particleCount) * (2.0 * PI).toFloat() - (PI / 2.0).toFloat()
                    val dist = lerp(20.dp.toPx(), (92 + (i % 3) * 18).dp.toPx(), burst)
                    val px = center.x + cos(angle) * dist
                    val py = center.y + sin(angle) * dist
                    val pRadius = lerp(5.5.dp.toPx(), 1.4.dp.toPx(), burst)
                    val pAlpha = (1f - burst * burst).coerceIn(0f, 1f)
                    drawCircle(
                        color = colors[i % colors.size].copy(alpha = pAlpha),
                        radius = pRadius,
                        center = Offset(px, py)
                    )
                }
            }
        }

        val iconSizePx = with(density) { 64.dp.toPx() }
        Icon(
            imageVector = Icons.Rounded.Favorite,
            contentDescription = null,
            tint = heartColor,
            modifier = Modifier
                .size(64.dp)
                .graphicsLayer {
                    translationX = currentPos.x - iconSizePx / 2f
                    translationY = currentPos.y - iconSizePx / 2f
                    scaleX = state.heartScale.value
                    scaleY = state.heartScale.value
                    alpha = heartAlpha
                }
        )
    }
}
