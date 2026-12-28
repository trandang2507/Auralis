package com.auralis.music.ui.effects

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.auralis.music.ui.theme.LocalAuralisColors
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private val PillLeadSpring = spring<Float>(dampingRatio = 0.82f, stiffness = 700f)
private val PillTrailSpring = spring<Float>(dampingRatio = 0.82f, stiffness = 310f)
private val PillRiseSpring = spring<Float>(dampingRatio = 0.56f, stiffness = 420f)
private val PillSettleSpring = spring<Float>(dampingRatio = 0.72f, stiffness = 320f)

@Stable
class ElasticNavPillState(initialIndex: Int) {
    val start = Animatable(initialIndex.toFloat())
    val end = Animatable(initialIndex.toFloat())
    val lift = Animatable(0f)

    suspend fun glideTo(target: Float) = coroutineScope {
        val right = target > (start.value + end.value) / 2f
        launch { start.animateTo(target, if (right) PillTrailSpring else PillLeadSpring) }
        end.animateTo(target, if (right) PillLeadSpring else PillTrailSpring)
    }
}

data class ElasticNavItem(
    val label: String,
    val selectedIcon: ImageVector? = null,
    val unselectedIcon: ImageVector? = null,
    @DrawableRes val drawableRes: Int? = null
)

/**
 * Emochy / Mochy-Music inspired 62dp Frosted Stadium Floating Navigation Bar:
 * - Stretches elastically like liquid glass when switching tabs
 * - Supports dragging your finger sideways across the pill to scrub between tabs with haptic ticks
 * - Works seamlessly in both Obsidian Dark and Porcelain Light modes
 */
@Composable
fun ElasticFloatingNavBar(
    items: List<ElasticNavItem>,
    selectedIndex: Int,
    hazeState: HazeState,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val ext = LocalAuralisColors.current
    val haptics = LocalAuralisHaptics.current
    val pill = remember { ElasticNavPillState(selectedIndex) }
    val currentSelected by rememberUpdatedState(selectedIndex)
    val currentOnSelect by rememberUpdatedState(onSelect)

    LaunchedEffect(selectedIndex) {
        pill.glideTo(selectedIndex.toFloat())
    }

    val pillColor = if (ext.isDark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.10f)

    LiquidGlassSurface(
        shape = RoundedCornerShape(50),
        elevation = 14.dp,
        hazeState = hazeState,
        strongScrim = true,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .height(62.dp)
            .interactiveTilt3D(maxDegrees = 3.5f, pressScale = 0.99f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 6.dp)
                .drawBehind {
                    val count = items.size.coerceAtLeast(1)
                    val slotW = size.width / count
                    val insetV = 7.dp.toPx()
                    val gapH = 2.dp.toPx()
                    val grow = pill.lift.value * 2.5.dp.toPx()

                    val left = pill.start.value * slotW + gapH - grow
                    val right = (pill.end.value + 1f) * slotW - gapH + grow
                    val top = insetV - grow
                    val bottom = size.height - insetV + grow
                    val h = (bottom - top).coerceAtLeast(1f)

                    drawRoundRect(
                        color = pillColor.copy(alpha = (pillColor.alpha * (1f + 0.55f * pill.lift.value)).coerceAtMost(0.35f)),
                        topLeft = Offset(left, top),
                        size = Size((right - left).coerceAtLeast(1f), h),
                        cornerRadius = CornerRadius(h / 2f, h / 2f)
                    )
                }
                .pointerInput(items.size, haptics) {
                    val count = items.size
                    if (count <= 0) return@pointerInput
                    coroutineScope {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            val slot = size.width.toFloat() / count
                            fun tabAt(x: Float) = (x / slot - 0.5f).coerceIn(0f, (count - 1).toFloat())

                            launch { pill.lift.animateTo(1f, PillRiseSpring) }
                            var dragging = false
                            var travel = 0f
                            var curX = down.position.x
                            var lastTab = tabAt(curX).roundToInt()

                            while (true) {
                                val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                                val change = event.changes.firstOrNull { it.id == down.id }
                                if (change == null || !change.pressed) {
                                    launch { pill.lift.animateTo(0f, PillSettleSpring) }
                                    if (dragging) {
                                        val picked = tabAt(curX).roundToInt().coerceIn(0, count - 1)
                                        if (picked != currentSelected) currentOnSelect(picked)
                                        launch { pill.glideTo(picked.toFloat()) }
                                    } else {
                                        launch { pill.glideTo(currentSelected.toFloat()) }
                                    }
                                    break
                                }
                                val dx = change.positionChange().x
                                curX = change.position.x
                                travel += abs(dx)
                                if (!dragging && travel > 14f) {
                                    dragging = true
                                }
                                if (dragging) {
                                    change.consume()
                                    val pos = tabAt(curX)
                                    val snapped = pos.roundToInt().coerceIn(0, count - 1)
                                    if (snapped != lastTab) {
                                        lastTab = snapped
                                        haptics.trigger(HapticCue.TICK)
                                    }
                                    launch {
                                        pill.start.snapTo(pos)
                                        pill.end.snapTo(pos)
                                    }
                                }
                            }
                        }
                    }
                },
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEachIndexed { idx, item ->
                val selected = idx == selectedIndex
                val interactionSource = remember { MutableInteractionSource() }
                val pressed by interactionSource.collectIsPressedAsState()
                val scale by animateFloatAsState(
                    targetValue = if (pressed) 0.84f else if (selected) 1.06f else 1f,
                    animationSpec = spring(dampingRatio = 0.65f, stiffness = 460f),
                    label = "navItemScale"
                )
                val litAlpha by animateFloatAsState(
                    targetValue = if (selected) 1f else if (ext.isDark) 0.56f else 0.64f,
                    animationSpec = tween(200),
                    label = "navItemAlpha"
                )
                val tint = MaterialTheme.colorScheme.onSurface

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null,
                            onClick = {
                                haptics.trigger(HapticCue.TAP)
                                onSelect(idx)
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (item.drawableRes != null) {
                        Icon(
                            painter = painterResource(item.drawableRes),
                            contentDescription = item.label,
                            tint = tint.copy(alpha = litAlpha),
                            modifier = Modifier
                                .size(23.dp)
                                .graphicsLayer {
                                    scaleX = scale
                                    scaleY = scale
                                }
                        )
                    } else {
                        Icon(
                            imageVector = (if (selected) item.selectedIcon else item.unselectedIcon)!!,
                            contentDescription = item.label,
                            tint = tint.copy(alpha = litAlpha),
                            modifier = Modifier
                                .size(25.dp)
                                .graphicsLayer {
                                    scaleX = scale
                                    scaleY = scale
                                }
                        )
                    }
                }
            }
        }
    }
}
