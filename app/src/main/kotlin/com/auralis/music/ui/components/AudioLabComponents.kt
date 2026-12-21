package com.auralis.music.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auralis.music.data.model.PARAMETRIC_EQ_LABELS
import com.auralis.music.data.model.PARAMETRIC_EQ_PRESETS
import com.auralis.music.ui.effects.HapticCue
import com.auralis.music.ui.effects.LocalAuralisHaptics
import com.auralis.music.ui.theme.LocalAuralisColors
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Interactive Touch-Draggable 6-Band Parametric Equalizer Canvas (60Hz..10kHz, -12dB..+12dB)
 * ported directly from Auralis Desktop's Audio Lab with smooth quadratic spline & haptics.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InteractiveParametricEqCard(
    eqEnabled: Boolean,
    eqPresetName: String,
    eqBandsDb: List<Float>,
    onToggleEnabled: (Boolean) -> Unit,
    onUpdateBands: (bandsDb: List<Float>, presetName: String, enabled: Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val ext = LocalAuralisColors.current
    val haptics = LocalAuralisHaptics.current
    val accent = MaterialTheme.colorScheme.primary

    val normalized = remember(eqBandsDb) {
        List(6) { idx -> (eqBandsDb.getOrNull(idx) ?: 0f).coerceIn(-12f, 12f) }
    }
    var liveBands by remember(normalized) { mutableStateOf(normalized) }
    var draggingIndex by remember { mutableIntStateOf(-1) }
    val latestOnUpdate by rememberUpdatedState(onUpdateBands)

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                Text(
                    text = "Bộ chỉnh âm 6 băng tần (Parametric EQ)",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = if (eqEnabled) "Đang bật • $eqPresetName (kéo trực tiếp các nút)" else "Đang tắt • Chạm preset hoặc kéo nút để bật",
                    style = MaterialTheme.typography.bodySmall,
                    color = ext.subtleText
                )
            }
            Switch(
                checked = eqEnabled,
                onCheckedChange = {
                    haptics.trigger(HapticCue.TOGGLE)
                    onToggleEnabled(it)
                },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = ext.chipSelectedFg,
                    checkedTrackColor = ext.chipSelectedBg,
                    uncheckedThumbColor = ext.subtleText,
                    uncheckedTrackColor = ext.chipFill,
                    uncheckedBorderColor = ext.chromeHairline
                )
            )
        }

        Spacer(Modifier.height(12.dp))

        val canvasBg = if (ext.isDark) Color(0xFF0A0C12).copy(alpha = 0.78f) else Color(0xFF101524).copy(alpha = 0.055f)
        val gridLineColor = if (ext.isDark) Color.White.copy(alpha = 0.09f) else Color.Black.copy(alpha = 0.08f)
        val activeCurveColor = if (eqEnabled) accent else ext.subtleText.copy(alpha = 0.55f)

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(178.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(canvasBg)
                .border(0.75.dp, ext.chromeHairline, RoundedCornerShape(18.dp))
        ) {
            Canvas(
                modifier = Modifier
                    .matchParentSize()
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val h = size.height.toFloat().coerceAtLeast(1f)
                            val padX = 28.dp.toPx()
                            val padTop = 24.dp.toPx()
                            val padBottom = 34.dp.toPx()
                            val usableW = (w - padX * 2f).coerceAtLeast(1f)
                            val usableH = (h - padTop - padBottom).coerceAtLeast(1f)

                            var bestIdx = -1
                            var bestDist = 44.dp.toPx()
                            for (i in 0 until 6) {
                                val nx = padX + (i / 5f) * usableW
                                val ny = padTop + ((12f - liveBands[i]) / 24f) * usableH
                                val d = hypot(down.position.x - nx, down.position.y - ny)
                                if (d < bestDist) {
                                    bestDist = d
                                    bestIdx = i
                                }
                            }
                            if (bestIdx < 0) {
                                // Snap horizontally to nearest band column for effortless thumb editing
                                val col = (((down.position.x - padX) / usableW) * 5f).roundToInt().coerceIn(0, 5)
                                bestIdx = col
                            }

                            draggingIndex = bestIdx
                            down.consume()

                            fun applyY(py: Float) {
                                val norm = ((py - padTop) / usableH).coerceIn(0f, 1f)
                                val rawDb = 12f - norm * 24f
                                // Snap gently to 0.5 dB steps (and crisp 0 dB center detent)
                                var snapped = (rawDb * 2f).roundToInt() / 2f
                                if (abs(snapped) <= 0.5f) snapped = 0f
                                val updated = liveBands.toMutableList().apply { this[bestIdx] = snapped }
                                if (updated[bestIdx] != liveBands[bestIdx]) {
                                    if (snapped == 0f) haptics.trigger(HapticCue.TICK)
                                    liveBands = updated
                                    latestOnUpdate(updated, "Tùy chỉnh", true)
                                }
                            }

                            applyY(down.position.y)

                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    change.consume()
                                    break
                                }
                                change.consume()
                                applyY(change.position.y)
                            }
                            draggingIndex = -1
                        }
                    }
            ) {
                val padX = 28.dp.toPx()
                val padTop = 24.dp.toPx()
                val padBottom = 34.dp.toPx()
                val usableW = (size.width - padX * 2f).coerceAtLeast(1f)
                val usableH = (size.height - padTop - padBottom).coerceAtLeast(1f)
                val midY = padTop + usableH * 0.5f

                // Horizontal dB reference lines (+12 / 0 / -12)
                listOf(padTop, midY, padTop + usableH).forEachIndexed { idx, y ->
                    drawLine(
                        color = if (idx == 1) gridLineColor.copy(alpha = gridLineColor.alpha * 1.7f) else gridLineColor,
                        start = Offset(padX * 0.55f, y),
                        end = Offset(size.width - padX * 0.55f, y),
                        strokeWidth = if (idx == 1) 1.3.dp.toPx() else 0.9.dp.toPx()
                    )
                }

                val pts = List(6) { i ->
                    val db = if (eqEnabled) liveBands[i] else 0f
                    Offset(
                        x = padX + (i / 5f) * usableW,
                        y = padTop + ((12f - db) / 24f) * usableH
                    )
                }

                // Vertical band stems
                pts.forEach { pt ->
                    drawLine(
                        color = gridLineColor,
                        start = Offset(pt.x, padTop),
                        end = Offset(pt.x, padTop + usableH),
                        strokeWidth = 0.8.dp.toPx()
                    )
                }

                // Smooth quadratic spline path
                val splinePath = Path().apply {
                    moveTo(pts.first().x, pts.first().y)
                    for (i in 0 until pts.lastIndex) {
                        val mid = Offset((pts[i].x + pts[i + 1].x) * 0.5f, (pts[i].y + pts[i + 1].y) * 0.5f)
                        quadraticTo(pts[i].x, pts[i].y, mid.x, mid.y)
                    }
                    lineTo(pts.last().x, pts.last().y)
                }

                val fillPath = Path().apply {
                    addPath(splinePath)
                    lineTo(pts.last().x, padTop + usableH)
                    lineTo(pts.first().x, padTop + usableH)
                    close()
                }

                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            activeCurveColor.copy(alpha = if (eqEnabled) 0.30f else 0.10f),
                            activeCurveColor.copy(alpha = 0.01f)
                        ),
                        startY = padTop,
                        endY = padTop + usableH
                    )
                )

                drawPath(
                    path = splinePath,
                    color = activeCurveColor,
                    style = Stroke(width = 2.8.dp.toPx(), cap = StrokeCap.Round)
                )

                // Draggable glowing handles
                pts.forEachIndexed { idx, pt ->
                    val isDragging = idx == draggingIndex
                    val r = (if (isDragging) 9.5.dp else 7.dp).toPx()
                    if (eqEnabled) {
                        drawCircle(
                            color = activeCurveColor.copy(alpha = if (isDragging) 0.38f else 0.22f),
                            radius = r * 1.9f,
                            center = pt
                        )
                    }
                    drawCircle(
                        color = if (eqEnabled) Color.White else ext.subtleText,
                        radius = r,
                        center = pt
                    )
                    drawCircle(
                        color = activeCurveColor,
                        radius = r,
                        center = pt,
                        style = Stroke(width = 2.4.dp.toPx())
                    )
                }
            }

            // Bottom frequency labels + active dragged dB readout
            if (draggingIndex in 0..5) {
                val db = liveBands[draggingIndex]
                val sign = if (db > 0f) "+" else ""
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 6.dp)
                        .clip(RoundedCornerShape(50))
                        .background(ext.chipSelectedBg)
                        .padding(horizontal = 10.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "${PARAMETRIC_EQ_LABELS[draggingIndex]} • $sign${"%.1f".format(db)} dB",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 11.sp),
                        color = ext.chipSelectedFg
                    )
                }
            }

            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                PARAMETRIC_EQ_LABELS.forEachIndexed { idx, lbl ->
                    val db = if (eqEnabled) liveBands[idx] else 0f
                    Text(
                        text = lbl,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.5.sp,
                            fontWeight = if (abs(db) >= 0.5f) FontWeight.Bold else FontWeight.Medium
                        ),
                        color = if (abs(db) >= 0.5f && eqEnabled) MaterialTheme.colorScheme.onSurface else ext.subtleText
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // 6 Curated Desktop-Synced Acoustic Presets
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PARAMETRIC_EQ_PRESETS.forEach { (name, presetBands) ->
                val selected = eqPresetName == name && (eqEnabled || name == "Phẳng")
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (selected) ext.chipSelectedBg else ext.chipFill)
                        .clickable {
                            haptics.trigger(HapticCue.TAP)
                            liveBands = presetBands
                            onUpdateBands(presetBands, name, name != "Phẳng")
                        }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = name,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = if (selected) ext.chipSelectedFg else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}
