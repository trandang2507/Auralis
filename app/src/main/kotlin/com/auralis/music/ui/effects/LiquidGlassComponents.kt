package com.auralis.music.ui.effects

import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.auralis.music.R
import com.auralis.music.data.model.BlurStyle
import com.auralis.music.ui.theme.LocalAuralisColors
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeChild
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Subtle procedural film grain tile (synthesized from Mochy-Music's FrostedGlass.kt)
 * to eliminate 8-bit color banding across deep dark frosted surfaces and blurred backdrops.
 */
private val FrostGrainBrush: ShaderBrush by lazy {
    val size = 64
    val random = Random(0x6A55)
    val pixels = IntArray(size * size) {
        val a = random.nextInt(256) shl 24
        if (random.nextBoolean()) a or 0xFFFFFF else a
    }
    val bmp = Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
    ShaderBrush(ImageShader(bmp.asImageBitmap(), TileMode.Repeated, TileMode.Repeated))
}

/**
 * Flagship Full-Screen Blurred Album & Ambient Velvet Backdrop.
 * Smoothly blends blurred artwork, gentle drifting album orbs, film grain, and
 * Mochy-style readable ControlsShade scrim in both Dark & Light modes.
 */
@Composable
fun AuralisAmbientBlurBackdrop(
    visuals: ArtworkVisuals,
    blurStyle: BlurStyle,
    isPlaying: Boolean,
    modifier: Modifier = Modifier
) {
    val ext = LocalAuralisColors.current
    val baseBg = MaterialTheme.colorScheme.background

    val glow1 by animateColorAsState(visuals.primaryGlow, tween(800), label = "glow1")
    val glow2 by animateColorAsState(visuals.secondaryGlow, tween(800), label = "glow2")
    val glow3 by animateColorAsState(visuals.tertiaryGlow, tween(800), label = "glow3")

    val infinite = rememberInfiniteTransition(label = "auroraMesh")
    val phase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isPlaying) 18_000 else 36_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "meshPhase"
    )

    val saturationFilter = remember(ext.isDark) {
        if (ext.isDark) {
            ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(1.42f) })
        } else {
            ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(1.18f) })
        }
    }

    Box(modifier = modifier.fillMaxSize().background(if (ext.isDark) Color(0xFF050508) else baseBg)) {
        if (blurStyle != BlurStyle.AURORA_GLOW) {
            Crossfade(
                targetState = visuals.blurredBitmap,
                animationSpec = tween(durationMillis = 650, easing = FastOutSlowInEasing),
                label = "blurArtCrossfade"
            ) { bmp ->
                if (bmp != null) {
                    val driftScale = 1.28f + 0.05f * sin(phase * 0.5f)
                    Image(
                        bitmap = bmp,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        colorFilter = saturationFilter,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = driftScale
                                scaleY = driftScale
                                rotationZ = 4.5f * cos(phase * 0.5f)
                                alpha = if (ext.isDark) 0.72f else 0.34f
                            }
                    )
                }
            }
        }

        if (blurStyle != BlurStyle.ALBUM_BLUR || visuals.blurredBitmap == null) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val orbAlpha = when {
                    blurStyle == BlurStyle.AURORA_GLOW && ext.isDark -> 0.46f
                    blurStyle == BlurStyle.AURORA_GLOW && !ext.isDark -> 0.28f
                    ext.isDark -> 0.28f
                    else -> 0.20f
                }

                val c1Center = Offset(
                    x = w * (0.22f + 0.16f * cos(phase)),
                    y = h * (0.18f + 0.10f * sin(phase))
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(glow1.copy(alpha = orbAlpha), Color.Transparent),
                        center = c1Center,
                        radius = w * 0.90f
                    ),
                    radius = w * 0.90f,
                    center = c1Center
                )

                val c2Center = Offset(
                    x = w * (0.80f + 0.14f * sin(phase * 0.8f)),
                    y = h * (0.48f + 0.12f * cos(phase * 0.8f))
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(glow2.copy(alpha = orbAlpha * 0.82f), Color.Transparent),
                        center = c2Center,
                        radius = w * 0.92f
                    ),
                    radius = w * 0.92f,
                    center = c2Center
                )

                val c3Center = Offset(
                    x = w * (0.45f + 0.15f * cos(phase * 1.1f + 1.4f)),
                    y = h * (0.84f + 0.08f * sin(phase * 1.1f))
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(glow3.copy(alpha = orbAlpha * 0.58f), Color.Transparent),
                        center = c3Center,
                        radius = w * 0.82f
                    ),
                    radius = w * 0.82f,
                    center = c3Center
                )
            }
        }

        // Deep velvet OLED scrim (high contrast, zero muddy grey haze) + anti-banding grain
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to ext.playerScrimTop,
                        0.42f to ext.playerScrimMid,
                        0.78f to ext.playerScrimBottom.copy(alpha = if (ext.isDark) 0.84f else 0.82f),
                        1f to ext.playerScrimBottom
                    )
                )
                .drawWithContent {
                    drawContent()
                    if (ext.isDark) drawRect(brush = FrostGrainBrush, alpha = 0.025f)
                }
        )
    }
}

/**
 * Mochy-style velvet top ambient glow (HomeTopGlow):
 * gently washes the upper edge of the screen with the current album's hue,
 * dissolving seamlessly into pure Obsidian Dark or Porcelain Light with zero hard line.
 */
@Composable
fun AuralisSubtlePageAtmosphere(
    accentColor: Color,
    secondaryColor: Color? = null,
    modifier: Modifier = Modifier
) {
    val ext = LocalAuralisColors.current
    val leftGlow by animateColorAsState(accentColor, tween(750), label = "topGlowLeft")
    val rightGlow by animateColorAsState(secondaryColor ?: accentColor, tween(750), label = "topGlowRight")
    Canvas(modifier = modifier.fillMaxSize()) {
        val alpha1 = if (ext.isDark) 0.19f else 0.11f
        val alpha2 = if (ext.isDark) 0.13f else 0.08f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(leftGlow.copy(alpha = alpha1), Color.Transparent),
                center = Offset(size.width * 0.10f, 0f),
                radius = size.width * 0.85f
            ),
            radius = size.width * 0.85f,
            center = Offset(size.width * 0.10f, 0f)
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(rightGlow.copy(alpha = alpha2), Color.Transparent),
                center = Offset(size.width * 0.92f, size.height * 0.04f),
                radius = size.width * 0.72f
            ),
            radius = size.width * 0.72f,
            center = Offset(size.width * 0.92f, size.height * 0.04f)
        )
    }
}

/**
 * Refined Frosted Chrome Glass surface modeled directly after Mochy-Music's FrostedGlass.kt:
 * - #131316 @ 78% (Dark) / #FFFFFF @ 85% (Light) over real GPU Haze blur
 * - Whisper-thin 0.65dp hairline at 7% alpha (never heavy plastic borders!)
 * - Subtle anti-banding film grain in Dark Mode
 */
@Composable
fun LiquidGlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(24.dp),
    tintColor: Color? = null,
    elevation: Dp = 6.dp,
    hazeState: HazeState? = null,
    strongScrim: Boolean = false,
    content: @Composable BoxScope.() -> Unit
) {
    val ext = LocalAuralisColors.current

    val baseFill = when {
        hazeState != null && strongScrim -> ext.chromeFill
        hazeState != null -> ext.chromeFill.copy(alpha = if (ext.isDark) 0.68f else 0.76f)
        strongScrim -> if (ext.isDark) Color(0xEB131317) else Color(0xF5FFFFFF)
        else -> if (ext.isDark) Color(0xFF131317) else Color(0xFFFFFFFF)
    }

    val subtleTint = tintColor?.copy(alpha = if (ext.isDark) 0.12f else 0.08f)

    val hazeModifier = if (hazeState != null) {
        Modifier.hazeChild(
            state = hazeState,
            style = HazeStyle(
                backgroundColor = if (ext.isDark) Color(0xFF0A0A0D) else Color(0xFFF6F6F9),
                tints = listOf(
                    HazeTint(if (ext.isDark) Color(0x9E131316) else Color(0xCCFFFFFF))
                ),
                blurRadius = 26.dp,
                noiseFactor = 0.03f
            )
        )
    } else Modifier

    Box(
        modifier = modifier
            .then(
                if (elevation > 0.dp) {
                    Modifier.shadow(
                        elevation = elevation,
                        shape = shape,
                        ambientColor = Color.Black.copy(alpha = if (ext.isDark) 0.35f else 0.08f),
                        spotColor = Color.Black.copy(alpha = if (ext.isDark) 0.45f else 0.12f)
                    )
                } else Modifier
            )
            .clip(shape)
            .then(hazeModifier)
            .background(baseFill)
            .then(if (subtleTint != null) Modifier.background(subtleTint) else Modifier)
            .drawWithContent {
                drawContent()
                if (ext.isDark && (hazeState != null || strongScrim)) {
                    drawRect(brush = FrostGrainBrush, alpha = 0.03f)
                }
            }
            .border(width = 0.65.dp, color = ext.chromeHairline, shape = shape),
        content = content
    )
}

/**
 * Refined Frosted Chrome Toast pill (minimal monochrome luxury).
 */
@Composable
fun AuralisGlassToast(
    message: String,
    modifier: Modifier = Modifier
) {
    val ext = LocalAuralisColors.current
    LiquidGlassSurface(
        shape = RoundedCornerShape(50),
        strongScrim = true,
        elevation = 12.dp,
        modifier = modifier.padding(horizontal = 24.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = message,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

/**
 * Choreographed staggered spring slide-up + fade-in entrance wrapper.
 */
@Composable
fun StaggeredEntrance(
    index: Int = 0,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val alpha = remember { Animatable(0f) }
    val offsetY = remember { Animatable(22f) }

    LaunchedEffect(Unit) {
        delay((index.coerceAtMost(8) * 28L))
        launch {
            alpha.animateTo(1f, tween(260, easing = FastOutSlowInEasing))
        }
        launch {
            offsetY.animateTo(
                0f,
                spring(
                    dampingRatio = 0.84f,
                    stiffness = 320f
                )
            )
        }
    }

    Box(
        modifier = modifier.graphicsLayer {
            this.alpha = alpha.value
            translationY = offsetY.value
        }
    ) {
        content()
    }
}

@Composable
fun SpringPressable(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(16.dp),
    pressedScale: Float = 0.95f,
    content: @Composable BoxScope.() -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = spring(
            dampingRatio = 0.58f,
            stiffness = 540f
        ),
        label = "springScale"
    )
    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            ),
        content = content
    )
}

@Composable
fun AuroraEqualizerBars(
    isPlaying: Boolean,
    tint: Color = Color.White,
    modifier: Modifier = Modifier
) {
    val infinite = rememberInfiniteTransition(label = "eqBars")
    val b1 by infinite.animateFloat(
        initialValue = 0.25f, targetValue = 1.0f,
        animationSpec = infiniteRepeatable(tween(420), RepeatMode.Reverse), label = "b1"
    )
    val b2 by infinite.animateFloat(
        initialValue = 0.85f, targetValue = 0.22f,
        animationSpec = infiniteRepeatable(tween(520), RepeatMode.Reverse), label = "b2"
    )
    val b3 by infinite.animateFloat(
        initialValue = 0.35f, targetValue = 0.95f,
        animationSpec = infiniteRepeatable(tween(360), RepeatMode.Reverse), label = "b3"
    )
    val b4 by infinite.animateFloat(
        initialValue = 0.70f, targetValue = 0.20f,
        animationSpec = infiniteRepeatable(tween(480), RepeatMode.Reverse), label = "b4"
    )

    val heights = if (isPlaying) listOf(b1, b2, b3, b4) else listOf(0.32f, 0.55f, 0.40f, 0.28f)
    Row(
        modifier = modifier.height(14.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        heights.forEach { frac ->
            Box(
                modifier = Modifier
                    .width(2.5.dp)
                    .height((14f * frac).dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(tint)
            )
        }
    }
}

/**
 * Minimal kinetic waveform visualizer (used cleanly in Onboarding demos & active badges).
 */
@Composable
fun AuroraWaveformVisualizer(
    isPlaying: Boolean,
    primaryColor: Color,
    secondaryColor: Color,
    modifier: Modifier = Modifier
) {
    val infinite = rememberInfiniteTransition(label = "auroraWave")
    val phase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart),
        label = "wavePhase"
    )
    val barCount = 12
    Row(
        modifier = modifier.height(18.dp),
        horizontalArrangement = Arrangement.spacedBy(3.5.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        for (i in 0 until barCount) {
            val wave = if (isPlaying) {
                val s1 = sin(phase + i * 0.55f)
                val s2 = cos(phase * 1.4f - i * 0.35f)
                (0.28f + 0.72f * ((s1 * s2 + 1f) * 0.5f)).coerceIn(0.18f, 1.0f)
            } else {
                0.22f + (i % 3) * 0.08f
            }
            val barBrush = Brush.verticalGradient(listOf(primaryColor, secondaryColor))
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height((18f * wave).dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(barBrush)
            )
        }
    }
}

@Composable
fun AuralisBrandHeader(
    tintOnHero: Boolean = false,
    modifier: Modifier = Modifier
) {
    val textColor = if (tintOnHero) Color.White else MaterialTheme.colorScheme.onBackground
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Image(
            painter = painterResource(id = R.drawable.auralis_brand_logo),
            contentDescription = "Auralis Logo",
            modifier = Modifier
                .size(30.dp)
                .bindLaunchLogoTarget()
                .clip(RoundedCornerShape(9.dp))
        )
        Text(
            text = "Auralis",
            style = MaterialTheme.typography.titleLarge.copy(
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.05).em,
                fontSize = 21.sp
            ),
            color = textColor
        )
    }
}
