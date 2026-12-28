package com.auralis.music.ui.effects

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.auralis.music.data.model.LyricLine
import com.auralis.music.data.model.LyricsResult
import com.auralis.music.ui.theme.LocalAuralisColors
import kotlin.math.PI
import kotlin.math.sin

const val MIN_INTERLUDE_GAP_MS = 4000L

@Immutable
data class InterludeGap(
    val afterLineIndex: Int, // -1 means intro gap before first line
    val startMs: Long,
    val endMs: Long
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(1L)
}

/**
 * Pure, unit-testable detector for instrumental gaps (>= 4000ms) in synced lyrics.
 * Inspired by Mochy-Music's LyricsInterludeDots.
 */
fun detectInterludeGap(
    lines: List<LyricLine>,
    positionMs: Long,
    minGapMs: Long = MIN_INTERLUDE_GAP_MS
): InterludeGap? {
    if (lines.isEmpty()) return null

    // Intro instrumental gap before the very first lyric line
    val first = lines.first()
    if (positionMs < first.timeMs && first.timeMs >= minGapMs) {
        return InterludeGap(afterLineIndex = -1, startMs = 0L, endMs = first.timeMs)
    }

    // Find current active line index
    var idx = -1
    for (i in lines.indices) {
        if (lines[i].timeMs <= positionMs) idx = i else break
    }
    if (idx < 0 || idx >= lines.lastIndex) return null

    val current = lines[idx]
    val next = lines[idx + 1]
    // Estimate sung end of current line conservatively (~2.4s after start, capped well before next)
    val estimatedLineEnd = (current.timeMs + 2400L).coerceAtMost(next.timeMs)
    val gapLen = next.timeMs - estimatedLineEnd
    if (gapLen >= minGapMs && positionMs >= estimatedLineEnd && positionMs < next.timeMs) {
        return InterludeGap(afterLineIndex = idx, startMs = estimatedLineEnd, endMs = next.timeMs)
    }
    return null
}

/**
 * Three animated glowing breathing dots counting down an instrumental gap between verses
 * (inspired by Mochy-Music's LyricsInterludeDots.kt).
 */
@Composable
fun LyricsInterludeDots(
    gap: InterludeGap,
    positionMs: Long,
    dotSize: Dp = 11.dp,
    centered: Boolean = false,
    modifier: Modifier = Modifier
) {
    val ext = LocalAuralisColors.current
    val progress = ((positionMs - gap.startMs).toFloat() / gap.durationMs.toFloat()).coerceIn(0f, 1f)

    val infinite = rememberInfiniteTransition(label = "interludeBreath")
    val breath by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(1900, easing = FastOutSlowInEasing), RepeatMode.Restart),
        label = "breathPhase"
    )

    // Finale glow surges gently right before next verse starts
    val finaleBoost = ((progress - 0.85f) / 0.15f).coerceIn(0f, 1f)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp, if (centered) Alignment.CenterHorizontally else Alignment.Start),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val totalW = dotSize * 3 + 24.dp
        Canvas(modifier = Modifier.width(totalW).height(dotSize * 2.2f)) {
            val baseR = dotSize.toPx() / 2f
            val spacing = baseR * 3.1f
            val startX = baseR * 1.4f
            val cy = size.height / 2f

            for (i in 0 until 3) {
                val dotStart = i / 3f
                val dotEnd = (i + 1) / 3f
                val fill = ((progress - dotStart) / (dotEnd - dotStart)).coerceIn(0f, 1f)
                val wave = 0.5f + 0.5f * sin(breath - i * 0.75f)
                val scale = lerp(0.74f, 1.08f, fill) + wave * 0.08f + finaleBoost * 0.14f
                val alpha = lerp(0.28f, 0.96f, fill)
                val center = Offset(startX + i * spacing, cy)

                // Soft monochrome luminous halo behind active/filled dots
                if (fill > 0.08f) {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                ext.playerOnSurface.copy(alpha = (0.30f * fill + 0.20f * finaleBoost).coerceAtMost(0.55f)),
                                Color.Transparent
                            ),
                            center = center,
                            radius = baseR * 2.3f
                        ),
                        radius = baseR * 2.3f,
                        center = center
                    )
                }

                drawCircle(
                    color = ext.playerOnSurface.copy(alpha = alpha),
                    radius = baseR * scale,
                    center = center
                )
            }
        }
    }
}

/**
 * Pure active lyric index resolver with subtle lookahead so the visual highlight lands right on beat.
 */
internal fun computeActiveLyricIndex(
    lines: List<LyricLine>,
    adjustedPosMs: Long,
    leadMs: Long = 240L
): Int {
    if (lines.isEmpty()) return -1
    var idx = -1
    val targetMs = adjustedPosMs + leadMs
    for (i in lines.indices) {
        if (lines[i].timeMs <= targetMs) idx = i else break
    }
    return idx
}

/**
 * Pure pixel-delta calculator for smooth spring-based lyric list scrolling.
 * Accounts for LazyColumn beforeContentPadding so the active line always lands cleanly
 * at [focalFraction] of the viewport height.
 */
internal fun computeLyricScrollDeltaPx(
    itemOffsetPx: Int,
    beforeContentPaddingPx: Int,
    viewportHeightPx: Int,
    focalFraction: Float = 0.25f
): Float {
    val targetY = viewportHeightPx * focalFraction
    val currentY = (itemOffsetPx + beforeContentPaddingPx).toFloat()
    return currentY - targetY
}

/**
 * Centers an active lyric line's vertical midpoint at [centerFraction] (0.50f) of the viewport.
 * Guarantees balanced 3-line framing (previous line above, active line dead-center, next line below)
 * inside compact glass lyric cards regardless of 1-line or 2-line wrapping.
 */
internal fun computeCenteredLyricScrollDeltaPx(
    itemOffsetPx: Int,
    itemSizePx: Int,
    beforeContentPaddingPx: Int,
    viewportHeightPx: Int,
    centerFraction: Float = 0.50f
): Float {
    val targetCenterY = viewportHeightPx * centerFraction
    val currentCenterY = (itemOffsetPx + beforeContentPaddingPx) + (itemSizePx * 0.5f)
    return currentCenterY - targetCenterY
}

/**
 * Live rolling Mini-Lyrics Ticker inside FloatingMiniPlayer (inspired by Mochy-Music/MiniLyricsTicker):
 * smoothly rolls up synced lyric lines as the track plays and gracefully shows artist name otherwise.
 */
@Composable
fun MiniPlayerLyricsTicker(
    artistText: String,
    lyrics: LyricsResult,
    positionMs: Long,
    isPlaying: Boolean,
    modifier: Modifier = Modifier
) {
    val ext = LocalAuralisColors.current

    val activeDisplay = remember(artistText, lyrics, positionMs, isPlaying) {
        if (!lyrics.hasSynced || !isPlaying) {
            artistText to false
        } else {
            val idx = computeActiveLyricIndex(lyrics.syncedLines, positionMs, leadMs = 240L)
            val line = lyrics.syncedLines.getOrNull(idx)?.text?.takeIf { it.isNotBlank() }
            if (line != null) line to true else artistText to false
        }
    }

    Box(modifier = modifier.clipToBounds()) {
        AnimatedContent(
            targetState = activeDisplay,
            transitionSpec = {
                (slideInVertically(
                    animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessLow)
                ) { it / 2 } + fadeIn(tween(220))) togetherWith
                    (slideOutVertically(
                        animationSpec = tween(180)
                    ) { -it / 2 } + fadeOut(tween(160))) using SizeTransform(clip = false)
            },
            label = "miniLyricsTicker"
        ) { (text, isLyric) ->
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = if (isLyric) FontWeight.Medium else FontWeight.Normal
                ),
                color = if (isLyric) {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.86f)
                } else {
                    ext.subtleText
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Subtle vertically-flipped blurred floor reflection beneath the Now Playing album cover
 * (inspired by Mochy-Music's CoverReflection.kt).
 */
@Composable
fun AlbumCoverFloorReflection(
    blurredBitmap: ImageBitmap?,
    alpha: Float = 0.36f,
    modifier: Modifier = Modifier
) {
    if (blurredBitmap == null || alpha <= 0.01f) return
    Box(
        modifier = modifier
            .fillMaxWidth(0.84f)
            .height(26.dp)
            .graphicsLayer {
                scaleY = -1f
                compositingStrategy = CompositingStrategy.Offscreen
                this.alpha = alpha
            }
            .drawWithContent {
                drawContent()
                // After vertical flip, bottom of image sits near the cover -> fade upward in flipped coords
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.55f to Color.Black.copy(alpha = 0.35f),
                        1f to Color.Black
                    ),
                    blendMode = BlendMode.DstIn
                )
            }
    ) {
        Image(
            bitmap = blurredBitmap,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
    }
}
