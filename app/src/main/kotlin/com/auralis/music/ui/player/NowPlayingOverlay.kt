package com.auralis.music.ui.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TileMode
import com.auralis.music.ui.components.InteractiveParametricEqCard
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalOverscrollConfiguration
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeMute
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.BlurOff
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp as lerpColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.auralis.music.data.model.BlurStyle
import com.auralis.music.data.model.EqPreset
import com.auralis.music.data.model.LyricLine
import com.auralis.music.data.model.LyricStyle
import com.auralis.music.data.model.LyricsResult
import com.auralis.music.data.model.RepeatModeState
import com.auralis.music.data.model.Track
import com.auralis.music.data.model.TrackSource
import com.auralis.music.data.model.formatMillis
import com.auralis.music.data.remote.AnimatedBannerMedia
import com.auralis.music.playback.PlaybackUiState
import com.auralis.music.ui.components.HighResBannerImage
import com.auralis.music.ui.components.TrackArtwork
import com.auralis.music.ui.components.preloadHighResArtwork
import com.auralis.music.ui.effects.AnimatedCoverBanner
import com.auralis.music.ui.effects.ArtworkVisuals
import com.auralis.music.ui.effects.AuralisAmbientBlurBackdrop
import com.auralis.music.ui.effects.AuroraEqualizerBars
import com.auralis.music.ui.effects.HapticCue
import com.auralis.music.ui.effects.LikeBurstOverlay
import com.auralis.music.ui.effects.LiquidGlassSurface
import com.auralis.music.ui.effects.LocalAuralisHaptics
import com.auralis.music.ui.effects.MiniPlayerLyricsTicker
import com.auralis.music.ui.effects.SquigglySeekBar
import com.auralis.music.ui.effects.TrackTransitionRingOverlay
import com.auralis.music.ui.effects.computeActiveLyricIndex
import com.auralis.music.ui.effects.computeCenteredLyricScrollDeltaPx
import com.auralis.music.ui.effects.computeLyricScrollDeltaPx
import com.auralis.music.ui.effects.pulsingProgressBorder
import com.auralis.music.ui.effects.rememberLikeBurstState
import com.auralis.music.ui.theme.LocalAuralisColors
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

enum class LyricsStagePaneMode {
    LYRICS,
    VISUALIZER
}

/**
 * Pure Desktop-parity pane resolver: automatically switches to the Live Mirror-Wave Spectrum
 * Visualizer whenever a track has neither synced nor plain lyrics, while always honoring
 * explicit Visualizer selection.
 */
internal fun resolveEffectiveStagePane(
    preferredMode: LyricsStagePaneMode,
    hasLyrics: Boolean,
    isLoadingLyrics: Boolean
): LyricsStagePaneMode {
    if (preferredMode == LyricsStagePaneMode.VISUALIZER) return LyricsStagePaneMode.VISUALIZER
    if (!isLoadingLyrics && !hasLyrics) return LyricsStagePaneMode.VISUALIZER
    return LyricsStagePaneMode.LYRICS
}

/**
 * Emochy / Mochy-grade 62dp Frosted Stadium Floating Mini-Player capsule
 * with interactive finger-following vertical lift-to-expand, horizontal skip glide,
 * tactile press squash, and elastic play/pause glyph morph.
 */
@Composable
fun FloatingMiniPlayer(
    state: PlaybackUiState,
    visuals: ArtworkVisuals,
    lyrics: LyricsResult = LyricsResult(),
    isFavorite: Boolean,
    hazeState: HazeState? = null,
    onExpand: () -> Unit,
    onLiveExpandDrag: (Float) -> Unit = {},
    onLiveExpandRelease: (Float) -> Unit = {},
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit = {},
    onToggleFavorite: () -> Unit,
    modifier: Modifier = Modifier
) {
    val track = state.currentTrack ?: return
    val ext = LocalAuralisColors.current
    val scope = rememberCoroutineScope()
    val swipeOffsetX = remember { Animatable(0f) }
    val liftOffsetY = remember { Animatable(0f) }
    val pressInteraction = remember { MutableInteractionSource() }
    val isPressed by pressInteraction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (isPressed) 0.972f else 1f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = 540f),
        label = "miniPressScale"
    )

    val progress = if (state.durationMs > 0L) {
        (state.positionMs.toFloat() / state.durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f

    LiquidGlassSurface(
        shape = RoundedCornerShape(50),
        elevation = 14.dp,
        hazeState = hazeState,
        strongScrim = true,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .height(62.dp)
            .graphicsLayer {
                translationX = swipeOffsetX.value * 0.30f
                translationY = liftOffsetY.value * 0.42f
                scaleX = pressScale
                scaleY = pressScale
            }
            .pulsingProgressBorder(
                progress = progress,
                isPlaying = state.isPlaying,
                cornerRadius = 31.dp,
                strokeWidth = 1.5.dp
            )
            .pointerInput(track.id) {
                var verticalDrag = 0f
                detectVerticalDragGestures(
                    onDragEnd = {
                        val dragged = verticalDrag
                        verticalDrag = 0f
                        scope.launch {
                            liftOffsetY.animateTo(0f, spring(dampingRatio = 0.72f, stiffness = 460f))
                        }
                        if (dragged < -26f) {
                            onLiveExpandRelease(-1600f)
                            onExpand()
                        } else {
                            onLiveExpandRelease(0f)
                        }
                    },
                    onDragCancel = {
                        verticalDrag = 0f
                        onLiveExpandRelease(0f)
                        scope.launch {
                            liftOffsetY.animateTo(0f, spring(dampingRatio = 0.72f, stiffness = 460f))
                        }
                    },
                    onVerticalDrag = { _, dragAmount ->
                        verticalDrag = (verticalDrag + dragAmount).coerceIn(-360f, 36f)
                        scope.launch { liftOffsetY.snapTo(verticalDrag.coerceIn(-48f, 14f)) }
                        if (verticalDrag < 0f) {
                            onLiveExpandDrag((-verticalDrag / 280f).coerceIn(0f, 1f))
                        }
                    }
                )
            }
            .pointerInput(track.id) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        val dx = swipeOffsetX.value
                        if (dx < -64f) onSkipNext()
                        else if (dx > 64f) onSkipPrevious()
                        scope.launch {
                            swipeOffsetX.animateTo(0f, spring(dampingRatio = 0.90f, stiffness = 480f))
                        }
                    },
                    onDragCancel = {
                        scope.launch { swipeOffsetX.animateTo(0f, spring(dampingRatio = 0.90f, stiffness = 480f)) }
                    },
                    onHorizontalDrag = { _, dragAmount ->
                        scope.launch {
                            swipeOffsetX.snapTo((swipeOffsetX.value + dragAmount).coerceIn(-160f, 160f))
                        }
                    }
                )
            }
            .clickable(
                interactionSource = pressInteraction,
                indication = null,
                onClick = onExpand
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 9.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(contentAlignment = Alignment.Center) {
                TrackArtwork(
                    artworkUrl = track.artworkUrl,
                    contentDescription = track.title,
                    size = 44.dp,
                    cornerRadius = 22.dp
                )
                if (state.isBuffering) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.52f)),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = Color.White
                        )
                    }
                }
            }

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (state.isPlaying) {
                        AuroraEqualizerBars(
                            isPlaying = true,
                            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f)
                        )
                    }
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                MiniPlayerLyricsTicker(
                    artistText = track.displayArtist,
                    lyrics = lyrics,
                    positionMs = state.positionMs,
                    isPlaying = state.isPlaying
                )
            }

            PressScaleGlyphButton(onClick = onToggleFavorite, size = 36.dp, pressedScale = 0.80f) {
                Icon(
                    imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = "Yêu thích",
                    tint = if (isFavorite) ext.accentRose else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f),
                    modifier = Modifier.size(19.dp)
                )
            }

            PressScaleGlyphButton(onClick = onTogglePlayPause, size = 38.dp, pressedScale = 0.78f) {
                AnimatedContent(
                    targetState = state.isPlaying,
                    transitionSpec = {
                        (scaleIn(initialScale = 0.62f, animationSpec = spring(dampingRatio = 0.56f, stiffness = 560f)) +
                            fadeIn(tween(130))) togetherWith
                            (scaleOut(targetScale = 0.62f, animationSpec = tween(100)) + fadeOut(tween(90)))
                    },
                    label = "miniPlayMorph"
                ) { playing ->
                    Icon(
                        imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (playing) "Tạm dừng" else "Phát",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }

            PressScaleGlyphButton(onClick = onSkipNext, size = 36.dp, pressedScale = 0.80f) {
                Icon(
                    imageVector = Icons.Rounded.SkipNext,
                    contentDescription = "Bài tiếp theo",
                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
                    modifier = Modifier.size(23.dp)
                )
            }
        }
    }
}

private fun lerpFloat(start: Float, stop: Float, fraction: Float): Float =
    start + (stop - start) * fraction

/**
 * Emochy / Apple Music Continuous Shared-Element Physics Morph Player (v1.8.0):
 * ONE single continuous GPU-driven stage (`stage: 0f -> 1f -> 2f`) with velocity-aware springs:
 *  • stage = 0f (Cover): Full-bleed 1200px HD artwork melting seamlessly via alpha dissolve,
 *    SongInfo + OPUS badge, horizontal [♡][^], Seekbar, oversized ⏪ ⏸ ⏩, bottom Lyrics peek card.
 *  • stage = 0f -> 1f (Live Finger Morph): The EXACT SAME album artwork smoothly shrinks & rounds
 *    from full-bleed into top-left 56dp thumbnail while Title/Artist glide alongside it,
 *    [♡][^] orbit smoothly into a right-side vertical stack, and the bottom Lyrics card physically
 *    expands upward behind the pinned Seekbar & ⏪ ⏸ ⏩ controls into the full crisp Synced Lyrics stage!
 *  • stage = 1f -> 2f (Queue Expand): The bottom "Bài tiếp theo" card smoothly expands into the
 *    full Up-Next Queue + Shuffle/Repeat + Apple Swelling Volume Bar + EQ/Sleep Timer sheet.
 *  • Dragging DOWN at stage = 0f smoothly pulls the whole player down while live-scaling the
 *    underlying app shell back up in real time (`onLiveDismissProgress`).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun FullNowPlayingScreen(
    state: PlaybackUiState,
    visuals: ArtworkVisuals,
    blurStyle: BlurStyle,
    lyricStyle: LyricStyle = LyricStyle.LUMINOUS,
    lyricScale: Float = 1.0f,
    lyricOffsetMs: Int = 0,
    lyricDistanceBlur: Boolean = true,
    lyricGlow: Boolean = true,
    lyricsBackdropBlur: Boolean = true,
    squigglySeekBar: Boolean = true,
    animatedBanner: AnimatedBannerMedia? = null,
    animatedBannerEnabled: Boolean = true,
    lyrics: LyricsResult,
    isLoadingLyrics: Boolean,
    isFavorite: Boolean,
    isDownloaded: Boolean,
    downloadProgress: Float?,
    currentEqPreset: EqPreset,
    eqEnabled: Boolean = false,
    eqPresetName: String = "Phẳng",
    eqBandsDb: List<Float> = listOf(0f, 0f, 0f, 0f, 0f, 0f),
    loudnessNormEnabled: Boolean = true,
    bassBoostStrength: Int,
    onCollapse: () -> Unit,
    onLiveDismissProgress: (Float) -> Unit = {},
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onToggleFavorite: () -> Unit,
    onToggleAnimatedBanner: () -> Unit = {},
    onSelectLyricStyle: (LyricStyle) -> Unit = {},
    onToggleLyricsBackdropBlur: () -> Unit = {},
    onDownloadOrDelete: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onJumpQueue: (Int) -> Unit,
    onRemoveQueue: (Int) -> Unit,
    onSelectEqPreset: (EqPreset) -> Unit,
    onToggleEqEnabled: (Boolean) -> Unit = {},
    onUpdateEqBands: (List<Float>, String, Boolean) -> Unit = { _, _, _ -> },
    onToggleLoudnessNorm: (Boolean) -> Unit = {},
    onChangeBassBoost: (Int) -> Unit,
    onSetSleepTimer: (Int?) -> Unit
) {
    val track = state.currentTrack ?: return
    val ext = LocalAuralisColors.current
    val haptics = LocalAuralisHaptics.current
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current

    // Continuous 3-stage physics driver: 0f = Cover, 1f = Lyrics, 2f = Up-Next Queue
    val stage = remember { Animatable(0f) }
    val dismissPx = remember { Animatable(0f) }
    val lyricsListState = rememberLazyListState()
    val plainLyricsScrollState = rememberScrollState()
    val queueListState = rememberLazyListState()
    var isStageGestureActive by remember { mutableStateOf(false) }
    var nestedDragOriginStage by remember { mutableIntStateOf(-1) }
    var dragStartStage by remember { mutableFloatStateOf(0f) }
    var liveStageRef by remember { mutableFloatStateOf(0f) }
    var liveDismissRef by remember { mutableFloatStateOf(0f) }
    var activeSettleJob by remember { mutableStateOf<Job?>(null) }
    val likeBurstState = rememberLikeBurstState()
    var coverTopLeftInRoot by remember { mutableStateOf(Offset.Zero) }

    var showQuickMenuSheet by remember { mutableStateOf(false) }
    var showSleepSheet by remember { mutableStateOf(false) }
    var showEqSheet by remember { mutableStateOf(false) }
    var slideDirection by remember { mutableIntStateOf(1) }

    val artSwipeX = remember { Animatable(0f) }
    val prevKickX = remember { Animatable(0f) }
    val nextKickX = remember { Animatable(0f) }

    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPositionMs by remember { mutableFloatStateOf(0f) }
    val displayPosMs = if (isScrubbing) scrubPositionMs.toLong() else state.positionMs
    val safeDuration = state.durationMs.coerceAtLeast(1L)

    val favScale by animateFloatAsState(
        targetValue = if (isFavorite) 1.12f else 1.0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioHighBouncy, stiffness = 500f),
        label = "favBounce"
    )

    val pillFill = if (ext.isDark) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.11f)
    val pillActiveFill = if (ext.isDark) Color.White.copy(alpha = 0.28f) else Color.Black.copy(alpha = 0.20f)
    val peekCardBg = if (ext.isDark) Color(0xFF141418).copy(alpha = 0.72f) else Color(0xFFFFFFFF).copy(alpha = 0.88f)
    val peekCardBorder = if (ext.isDark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.14f)
    val queueSheetBg = if (ext.isDark) Color(0xFF0E0E13).copy(alpha = 0.88f) else Color(0xFFF6F6FA).copy(alpha = 0.96f)

    val nextTrack = remember(state.queue, state.currentIndex) {
        if (state.queue.isEmpty()) null else state.queue.getOrNull(state.currentIndex + 1)
    }

    // Pre-warm previous and next queue artworks into Coil RAM cache for instant 0ms track swipes
    LaunchedEffect(state.currentIndex, state.queue) {
        val neighbors = listOf(
            state.queue.getOrNull(state.currentIndex - 1),
            state.queue.getOrNull(state.currentIndex + 1),
            state.queue.getOrNull(state.currentIndex + 2)
        )
        neighbors.forEach { neighbor ->
            preloadHighResArtwork(context, neighbor?.artworkUrl)
        }
    }

    val currentLyricPreview = remember(lyrics, displayPosMs, lyricOffsetMs, isLoadingLyrics) {
        val adjMs = (displayPosMs + lyricOffsetMs).coerceAtLeast(0L)
        when {
            isLoadingLyrics -> "Đang tải lời bài hát..."
            lyrics.hasSynced -> {
                var idx = -1
                for (i in lyrics.syncedLines.indices) {
                    if (lyrics.syncedLines[i].timeMs <= adjMs + 220L) idx = i else break
                }
                lyrics.syncedLines.getOrNull(idx)?.text?.takeIf { it.isNotBlank() }
                    ?: lyrics.syncedLines.firstOrNull()?.text
                    ?: "Vuốt lên để xem lời bài hát"
            }
            !lyrics.plainLyrics.isNullOrBlank() -> lyrics.plainLyrics.lineSequence().firstOrNull { it.isNotBlank() } ?: "Xem lời bài hát"
            else -> "Bài hát này không có lời"
        }
    }

    val stageSpring = remember { spring<Float>(dampingRatio = 0.84f, stiffness = 290f) }

    fun animateToStage(target: Float, initialVelocity: Float = 0f) {
        val clampedTarget = target.coerceIn(0f, 2f)
        isStageGestureActive = false
        nestedDragOriginStage = -1
        activeSettleJob?.cancel()
        activeSettleJob = coroutineScope.launch {
            stage.animateTo(
                targetValue = clampedTarget,
                animationSpec = stageSpring,
                initialVelocity = initialVelocity.coerceIn(-4.2f, 4.2f)
            )
            liveStageRef = stage.value
        }
    }

    // Smooth Back step-down: Queue -> Lyrics -> Cover -> Mini-Player
    BackHandler(enabled = stage.value > 0.25f) {
        haptics.trigger(HapticCue.TICK)
        val backTarget = if (stage.value > 1.35f) 1f else 0f
        animateToStage(backTarget)
    }

    fun triggerSkipNext() {
        slideDirection = 1
        coroutineScope.launch {
            nextKickX.snapTo(0f)
            nextKickX.animateTo(13f, tween(70, easing = FastOutSlowInEasing))
            nextKickX.animateTo(0f, spring(dampingRatio = 0.48f, stiffness = 500f))
        }
        onSkipNext()
    }

    fun triggerSkipPrevious() {
        slideDirection = -1
        coroutineScope.launch {
            prevKickX.snapTo(0f)
            prevKickX.animateTo(-13f, tween(70, easing = FastOutSlowInEasing))
            prevKickX.animateTo(0f, spring(dampingRatio = 0.48f, stiffness = 500f))
        }
        onSkipPrevious()
    }

    val latestSkipNext by rememberUpdatedState(::triggerSkipNext)
    val latestSkipPrevious by rememberUpdatedState(::triggerSkipPrevious)

    // Desktop-parity Lyrics <-> Live Spectrum Visualizer mode with automatic no-lyrics fallback
    val hasAnyLyrics = lyrics.hasSynced || !lyrics.plainLyrics.isNullOrBlank()
    var preferredStagePane by remember { mutableStateOf(LyricsStagePaneMode.LYRICS) }
    var manualPaneTrackId by remember { mutableStateOf<String?>(null) }
    val effectiveStagePane = if (manualPaneTrackId == track.id) {
        preferredStagePane
    } else {
        resolveEffectiveStagePane(preferredStagePane, hasAnyLyrics, isLoadingLyrics)
    }
    val isAutoVizFallback = !isLoadingLyrics && !hasAnyLyrics && effectiveStagePane == LyricsStagePaneMode.VISUALIZER
    fun toggleLyricsVisualizerPane() {
        haptics.trigger(HapticCue.TOGGLE)
        preferredStagePane = if (effectiveStagePane == LyricsStagePaneMode.LYRICS) {
            LyricsStagePaneMode.VISUALIZER
        } else {
            LyricsStagePaneMode.LYRICS
        }
        manualPaneTrackId = track.id
    }

    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val screenW = maxWidth
        val screenH = maxHeight
        val screenHPx = with(density) { screenH.toPx() }.coerceAtLeast(1f)
        val stageDragPx = (screenHPx * 0.36f).coerceIn(
            with(density) { 220.dp.toPx() },
            with(density) { 350.dp.toPx() }
        )

        fun canLyricsScrollBackward(): Boolean = when {
            isLoadingLyrics -> false
            lyrics.hasSynced -> lyricsListState.canScrollBackward
            !lyrics.plainLyrics.isNullOrBlank() -> plainLyricsScrollState.canScrollBackward
            else -> false
        }

        fun canLyricsScrollForward(): Boolean = when {
            isLoadingLyrics -> false
            lyrics.hasSynced -> lyricsListState.canScrollForward
            !lyrics.plainLyrics.isNullOrBlank() -> plainLyricsScrollState.canScrollForward
            else -> false
        }

        fun currentStageValue(): Float = if (isStageGestureActive) liveStageRef else stage.value
        fun currentDismissValue(): Float = if (isStageGestureActive) liveDismissRef else dismissPx.value

        fun applyVerticalDelta(dy: Float, fromNestedStage: Int = -1) {
            if (!isStageGestureActive) {
                activeSettleJob?.cancel()
                activeSettleJob = null
                isStageGestureActive = true
                liveStageRef = stage.value
                liveDismissRef = dismissPx.value
                dragStartStage = stage.value.roundToInt().coerceIn(0, 2).toFloat()
                if (fromNestedStage >= 0) {
                    nestedDragOriginStage = fromNestedStage
                }
            }
            var rem = dy
            if (liveDismissRef > 0f) {
                val nextDismiss = (liveDismissRef + rem).coerceAtLeast(0f)
                val used = nextDismiss - liveDismissRef
                rem -= used
                liveDismissRef = nextDismiss
                coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) { dismissPx.snapTo(nextDismiss) }
                onLiveDismissProgress((nextDismiss / screenHPx).coerceIn(0f, 1f))
            }
            if (rem != 0f) {
                val rawNext = liveStageRef - (rem / stageDragPx)
                if (rawNext < 0f) {
                    val overPx = -rawNext * stageDragPx
                    val nextDismiss = (liveDismissRef + overPx).coerceAtLeast(0f)
                    liveStageRef = 0f
                    liveDismissRef = nextDismiss
                    coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
                        stage.snapTo(0f)
                        dismissPx.snapTo(nextDismiss)
                    }
                    onLiveDismissProgress((nextDismiss / screenHPx).coerceIn(0f, 1f))
                } else {
                    // Gentle rubber-band past stage 2.0
                    val clamped = (if (rawNext > 2f) 2f + (rawNext - 2f) * 0.22f else rawNext).coerceIn(0f, 2.22f)
                    liveStageRef = clamped
                    coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) { stage.snapTo(clamped) }
                }
            }
        }

        fun settleVerticalGesture(velocityYPx: Float) {
            val curStage = currentStageValue()
            val curDismiss = currentDismissValue()
            val startAnchor = dragStartStage
            isStageGestureActive = false
            nestedDragOriginStage = -1
            activeSettleJob?.cancel()
            activeSettleJob = coroutineScope.launch {
                if (curDismiss > 0f) {
                    if (curDismiss > screenHPx * 0.18f || velocityYPx > 850f) {
                        dismissPx.animateTo(
                            targetValue = screenHPx,
                            animationSpec = spring(dampingRatio = 0.90f, stiffness = 360f),
                            initialVelocity = velocityYPx.coerceAtLeast(0f)
                        ) {
                            onLiveDismissProgress((value / screenHPx).coerceIn(0f, 1f))
                        }
                        liveDismissRef = screenHPx
                        onLiveDismissProgress(1f)
                        onCollapse()
                    } else {
                        dismissPx.animateTo(
                            targetValue = 0f,
                            animationSpec = spring(dampingRatio = 0.80f, stiffness = 380f),
                            initialVelocity = velocityYPx
                        ) {
                            onLiveDismissProgress((value / screenHPx).coerceIn(0f, 1f))
                        }
                        liveDismissRef = 0f
                        onLiveDismissProgress(0f)
                    }
                    return@launch
                }

                val stageVel = -velocityYPx / stageDragPx
                val deltaFromStart = curStage - startAnchor
                val minTarget = (startAnchor - 1f).coerceAtLeast(0f)
                val maxTarget = (startAnchor + 1f).coerceAtMost(2f)
                val target = when {
                    stageVel > 0.55f -> ceil(curStage.coerceAtMost(1.99f)).coerceIn(startAnchor, maxTarget)
                    stageVel < -0.55f -> floor(curStage.coerceIn(0.01f, 1.99f)).coerceIn(minTarget, startAnchor)
                    deltaFromStart >= 0.22f -> maxTarget
                    deltaFromStart <= -0.22f -> minTarget
                    else -> startAnchor.coerceIn(0f, 2f)
                }
                if (abs(target - startAnchor) > 0.5f) {
                    haptics.trigger(HapticCue.TICK)
                }
                stage.animateTo(
                    targetValue = target,
                    animationSpec = stageSpring,
                    initialVelocity = stageVel.coerceIn(-4.2f, 4.2f)
                )
                liveStageRef = stage.value
            }
        }

        // Seamless boundary handoff between Queue/Lyrics LazyColumns and the continuous stage morph.
        // Intercepts in onPreScroll BEFORE child LazyColumn / overscroll can swallow the drag when
        // the list is already at its top/bottom edge (e.g., pulling down anywhere on Queue with no
        // items above immediately reveals Lyrics!).
        val stageNestedScroll = remember(screenHPx, stageDragPx, lyrics, isLoadingLyrics) {
            object : NestedScrollConnection {
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    if (source != NestedScrollSource.UserInput) return Offset.Zero
                    val dy = available.y
                    if (abs(dy) < 0.01f) return Offset.Zero

                    if (currentDismissValue() > 0f || isStageGestureActive) {
                        applyVerticalDelta(dy)
                        return Offset(0f, dy)
                    }

                    val cur = currentStageValue()
                    val settledOnCover = cur < 0.02f
                    val settledOnLyrics = abs(cur - 1f) < 0.02f
                    val settledOnQueue = abs(cur - 2f) < 0.02f

                    if (!settledOnCover && !settledOnLyrics && !settledOnQueue) {
                        applyVerticalDelta(dy)
                        return Offset(0f, dy)
                    }

                    // Stage 2 (Bài tiếp theo): no songs above top -> pulling down ANYWHERE morphs straight to Lời
                    if (settledOnQueue && dy > 0f && !queueListState.canScrollBackward) {
                        applyVerticalDelta(dy, fromNestedStage = 2)
                        return Offset(0f, dy)
                    }

                    // Stage 1 (Lời bài hát): at top -> pull down to Cover; at bottom -> push up to Bài tiếp theo
                    if (settledOnLyrics) {
                        if (dy > 0f && !canLyricsScrollBackward()) {
                            applyVerticalDelta(dy, fromNestedStage = 1)
                            return Offset(0f, dy)
                        }
                        if (dy < 0f && !canLyricsScrollForward()) {
                            applyVerticalDelta(dy, fromNestedStage = 1)
                            return Offset(0f, dy)
                        }
                    }

                    if (settledOnCover) {
                        applyVerticalDelta(dy)
                        return Offset(0f, dy)
                    }

                    return Offset.Zero
                }

                override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                    if (source == NestedScrollSource.UserInput && abs(available.y) > 0.1f) {
                        val origin = when {
                            abs(currentStageValue() - 2f) < 0.08f -> 2
                            abs(currentStageValue() - 1f) < 0.08f -> 1
                            else -> -1
                        }
                        applyVerticalDelta(available.y, fromNestedStage = origin)
                        return Offset(0f, available.y)
                    }
                    return Offset.Zero
                }

                override suspend fun onPreFling(available: Velocity): Velocity {
                    val cur = currentStageValue()
                    val needsSettle = isStageGestureActive ||
                        currentDismissValue() > 0f ||
                        (abs(cur - 0f) > 0.01f && abs(cur - 1f) > 0.01f && abs(cur - 2f) > 0.01f)
                    if (needsSettle) {
                        settleVerticalGesture(available.y)
                        return available
                    }
                    return Velocity.Zero
                }

                override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                    val cur = currentStageValue()
                    val needsSettle = isStageGestureActive ||
                        currentDismissValue() > 0f ||
                        (abs(cur - 0f) > 0.01f && abs(cur - 1f) > 0.01f && abs(cur - 2f) > 0.01f)
                    if (needsSettle) {
                        settleVerticalGesture(available.y)
                        return available
                    }
                    return Velocity.Zero
                }
            }
        }

        val rootDragState = rememberDraggableState { dy -> applyVerticalDelta(dy) }

        // Continuous stage interpolation parameters
        val s = stage.value
        val t = s.coerceIn(0f, 1f)                 // 0 = Cover, 1 = Lyrics / Visualizer
        val q = (s - 1f).coerceIn(0f, 1f)          // 0 = Lyrics, 1 = Up-Next Queue
        val tEase = FastOutSlowInEasing.transform(t)
        val qEase = FastOutSlowInEasing.transform(q)

        val isGlassMvMode = lyricStyle == LyricStyle.GLASS_MV_CARD
        val hasMatchedBanner = animatedBannerEnabled && animatedBanner?.trackId == track.id
        val useFullBlurredMvInLyrics = !isGlassMvMode && lyricsBackdropBlur && hasMatchedBanner

        val glassMvModeWeight by animateFloatAsState(
            targetValue = if (isGlassMvMode) 1f else 0f,
            animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
            label = "glassMvModeWeight"
        )
        val fullStageMvWeight by animateFloatAsState(
            targetValue = if (isGlassMvMode || useFullBlurredMvInLyrics) 1f else 0f,
            animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
            label = "fullStageMvWeight"
        )
        val backdropBlurWeight by animateFloatAsState(
            targetValue = if (lyricsBackdropBlur) 1f else 0f,
            animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
            label = "lyricsBackdropBlurWeight"
        )

        val cinemaFactor = (tEase * glassMvModeWeight).coerceIn(0f, 1f)
        val fullMvFactor = (tEase * fullStageMvWeight).coerceIn(0f, 1f)
        val blurredLiveMvFactor = (tEase * (1f - glassMvModeWeight) * fullStageMvWeight * backdropBlurWeight).coerceIn(0f, 1f)
        // Dark cinema contrast activates on GLASS_MV_CARD OR when live blurred MV fills behind standard Lyrics
        val darkStageFactor = maxOf(cinemaFactor, blurredLiveMvFactor)

        // Smooth hardware GPU blur behind standard full-screen Lyrics (Desktop Cinema parity, toggleable).
        // In GLASS_MV_CARD ("Kính nổi MV"), keep the 16:9 MV crisp behind the translucent glass card!
        val liveMvBlurDp = when {
            useFullBlurredMvInLyrics -> 26f * tEase * backdropBlurWeight
            else -> 0f
        }
        val liveMvDimAlpha = when {
            useFullBlurredMvInLyrics -> 0.48f * tEase * backdropBlurWeight
            else -> 0f
        }

        var cinemaChromeHidden by remember { mutableStateOf(false) }
        LaunchedEffect(isGlassMvMode, t < 0.35f, q > 0.1f) {
            if (!isGlassMvMode || t < 0.35f || q > 0.1f) {
                cinemaChromeHidden = false
            }
        }
        val chromeAlpha by animateFloatAsState(
            targetValue = if (isGlassMvMode && t > 0.65f && cinemaChromeHidden) 0f else 1f,
            animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
            label = "cinemaChromeAlpha"
        )

        // Ensure crisp contrast on OLED black Cinema MV / blurred live MV stage even when app is in Light Mode
        val controlsTint = lerpColor(ext.playerOnSurface, Color.White, darkStageFactor)
        val controlsSubtleTint = lerpColor(ext.playerOnSurfaceSubtle, Color.White.copy(alpha = 0.72f), darkStageFactor)
        val effectivePillFill = lerpColor(pillFill, Color.White.copy(alpha = 0.16f), darkStageFactor)
        val effectivePillActiveFill = lerpColor(pillActiveFill, Color.White.copy(alpha = 0.30f), darkStageFactor)
        val effectivePeekCardBg = lerpColor(peekCardBg, Color(0xFF141418).copy(alpha = 0.78f), darkStageFactor)
        val effectivePeekCardBorder = lerpColor(peekCardBorder, Color.White.copy(alpha = 0.14f), darkStageFactor)

        // Exact responsive anchor geometry (zero jump, works across all screen aspect ratios)
        val peekCardH = 62.dp
        val controlsBlockH = 148.dp
        val controlsTop = (screenH - navBarBottom - peekCardH - 16.dp - controlsBlockH).coerceAtLeast(statusBarTop + 340.dp)
        val titleTop0 = controlsTop - 66.dp
        val miniHeaderTop = statusBarTop + 32.dp
        val artH0 = (controlsTop - 4.dp).coerceIn(screenH * 0.50f, screenH * 0.62f)

        // 1) Shared Morphing Album Cover / Full-Screen MV Stage geometry:
        //    - Standard mode (no MV or blur OFF): Full-Bleed -> 56dp Mini Header.
        //    - GLASS_MV_CARD or Standard mode with live blurred MV ON: Full-Bleed -> Full-Screen MV (same ExoPlayer!)
        val targetArtW = lerp(56.dp, screenW, fullStageMvWeight)
        val targetArtH = lerp(56.dp, screenH, fullStageMvWeight)
        val targetArtX = lerp(22.dp, 0.dp, fullStageMvWeight)
        val targetArtY = lerp(miniHeaderTop, 0.dp, fullStageMvWeight)
        val targetArtCorner = lerp(12.dp, 0.dp, fullStageMvWeight)

        val artW = lerp(screenW, targetArtW, tEase)
        val artH = lerp(artH0, targetArtH, tEase)
        val artX = lerp(0.dp, targetArtX, tEase)
        val artY = lerp(0.dp, targetArtY, tEase)
        val artCorner = lerp(0.dp, targetArtCorner, tEase)
        val artEdgeSolid = ((t / 0.42f).coerceIn(0f, 1f)).coerceAtLeast(fullMvFactor)

        // 2) Shared Title + Artist geometry (glides across shrinking cover into top-left beside 56dp thumb;
        //    fades cleanly out in GLASS_MV_CARD because the floating glass card carries the cover/title header!)
        val titleX = lerp(24.dp, 92.dp, tEase)
        val titleY = lerp(titleTop0, miniHeaderTop + 4.dp, tEase)
        val titleRightPad = lerp(112.dp, 24.dp, tEase)
        val titleScale = lerpFloat(1.0f, 0.79f, tEase)
        val titleVisibilityAlpha = (1f - cinemaFactor * 1.45f).coerceIn(0f, 1f)
        val badgeAlpha = (1f - t * 2.4f).coerceIn(0f, 1f)

        // 3) Shared ♡ and ^ Glass Buttons (orbit smoothly from horizontal [♡][^] into vertical right-side stack!)
        val btnSize = 38.dp
        val rightRailX = screenW - 22.dp - btnSize
        val heartX = lerp(screenW - 24.dp - btnSize - 10.dp - btnSize, rightRailX, tEase)
        val heartY = lerp(titleTop0 + 8.dp, controlsTop - 52.dp, tEase)
        val chevronX = lerp(screenW - 24.dp - btnSize, rightRailX, tEase)
        val chevronY = lerp(titleTop0 + 8.dp, controlsTop - 102.dp, tEase)
        val stage1RailAlpha = ((t - 0.32f) / 0.48f).coerceIn(0f, 1f) * chromeAlpha

        // 4) Morphing Lyrics Container (literally expands UPWARD from the bottom Lyrics Peek Card!)
        val lyricsBoxTop = lerp(screenH - navBarBottom - peekCardH, miniHeaderTop + 68.dp, t)
        val lyricsBoxBottom = lerp(screenH - navBarBottom, controlsTop - 6.dp, t)
        val lyricsBoxH = (lyricsBoxBottom - lyricsBoxTop).coerceAtLeast(peekCardH)
        val lyricsBoxSidePad = lerp(16.dp, 22.dp, t)
        val lyricsBoxCorner = lerp(24.dp, 0.dp, (t * 1.4f).coerceIn(0f, 1f))
        val lyricsPeekLabelAlpha = (1f - t * 3.0f).coerceIn(0f, 1f)
        val lyricsFullAlpha = ((t - 0.04f) / 0.42f).coerceIn(0f, 1f)

        // Subtle depth recede of Cover/Lyrics/Controls when Queue expands (q: 0f -> 1f)
        val primaryLayerAlpha = (1f - qEase * 1.25f).coerceIn(0f, 1f)
        val primaryLayerScale = lerpFloat(1f, 0.94f, qEase)

        val dismissCorner = ((dismissPx.value / 140f).coerceIn(0f, 1f) * 28f).dp

        Box(
            modifier = Modifier
                .fillMaxSize()
                .offset { IntOffset(0, dismissPx.value.roundToInt().coerceAtLeast(0)) }
                .then(
                    if (dismissCorner > 0.5.dp) {
                        Modifier.clip(RoundedCornerShape(topStart = dismissCorner, topEnd = dismissCorner))
                    } else Modifier
                )
                .nestedScroll(stageNestedScroll)
                .draggable(
                    orientation = Orientation.Vertical,
                    state = rootDragState,
                    onDragStopped = { velY -> settleVerticalGesture(velY) }
                )
        ) {
            // LAYER 0: Rich Saturated Velvet OLED Ambient Blur Backdrop (+ toggleable solid/cinema scrim)
            AuralisAmbientBlurBackdrop(
                visuals = visuals,
                blurStyle = blurStyle,
                isPlaying = state.isPlaying
            )
            val solidNoBlurScrimAlpha = (tEase * (1f - backdropBlurWeight) * (1f - glassMvModeWeight)).coerceIn(0f, 1f)
            if (solidNoBlurScrimAlpha > 0.005f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = solidNoBlurScrimAlpha * 0.94f }
                        .background(if (ext.isDark) Color(0xFF07070A) else MaterialTheme.colorScheme.background)
                )
            }
            if (cinemaFactor > 0.005f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = cinemaFactor }
                        .background(Color.Black)
                )
            }

            // LAYER 1..6: Primary Cover <-> Lyrics Shared-Element Morph Canvas (recedes gracefully when Queue rises)
            if (primaryLayerAlpha > 0.005f || nestedDragOriginStage == 1) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = primaryLayerScale
                        scaleY = primaryLayerScale
                        alpha = primaryLayerAlpha
                    }
            ) {
                // LAYER 1: SINGLE SHARED MORPHING 1200px HD ALBUM COVER / FULL-SCREEN CINEMA & BLURRED MV
                Box(
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                with(density) { artX.roundToPx() },
                                with(density) { artY.roundToPx() }
                            )
                        }
                        .size(width = artW, height = artH)
                        .graphicsLayer {
                            shadowElevation = tEase * (1f - fullStageMvWeight) * with(density) { 16.dp.toPx() }
                            shape = RoundedCornerShape(artCorner)
                            clip = true
                        }
                        .onGloballyPositioned { coverTopLeftInRoot = it.boundsInRoot().topLeft }
                        .pointerInput(track.id, isFavorite, isGlassMvMode, useFullBlurredMvInLyrics) {
                            detectTapGestures(
                                onTap = {
                                    if (stage.value > 0.65f) {
                                        haptics.trigger(HapticCue.TAP)
                                        if (isGlassMvMode) {
                                            cinemaChromeHidden = !cinemaChromeHidden
                                        } else if (!useFullBlurredMvInLyrics) {
                                            animateToStage(0f)
                                        }
                                    }
                                },
                                onDoubleTap = { localPos ->
                                    if (stage.value < 0.35f) {
                                        val rootTap = coverTopLeftInRoot + localPos
                                        haptics.trigger(HapticCue.LIKE)
                                        likeBurstState.trigger(rootTap)
                                        if (!isFavorite) onToggleFavorite()
                                    }
                                }
                            )
                        }
                        .pointerInput(Unit) {
                            detectHorizontalDragGestures(
                                onDragEnd = {
                                    var triggeredSkip = false
                                    if (stage.value < 0.25f) {
                                        val dx = artSwipeX.value
                                        if (dx < -80f) {
                                            triggeredSkip = true
                                            latestSkipNext()
                                        } else if (dx > 80f) {
                                            triggeredSkip = true
                                            latestSkipPrevious()
                                        }
                                    }
                                    coroutineScope.launch {
                                        if (triggeredSkip) {
                                            // Critically damped decay avoids double-kick jolt while incoming cover slides in
                                            artSwipeX.animateTo(0f, tween(durationMillis = 160, easing = FastOutSlowInEasing))
                                        } else {
                                            artSwipeX.animateTo(0f, spring(dampingRatio = 0.92f, stiffness = 420f))
                                        }
                                    }
                                },
                                onDragCancel = {
                                    coroutineScope.launch {
                                        artSwipeX.animateTo(0f, spring(dampingRatio = 0.92f, stiffness = 420f))
                                    }
                                },
                                onHorizontalDrag = { _, amt ->
                                    if (stage.value < 0.25f) {
                                        coroutineScope.launch {
                                            artSwipeX.snapTo((artSwipeX.value + amt).coerceIn(-200f, 200f))
                                        }
                                    }
                                }
                            )
                        }
                ) {
                    AnimatedContent(
                        targetState = track.artworkUrl to track.id,
                        transitionSpec = {
                            val dir = slideDirection
                            (slideInHorizontally(spring(dampingRatio = 0.92f, stiffness = 360f)) { w -> dir * (w / 4) } +
                                fadeIn(tween(220, easing = FastOutSlowInEasing))) togetherWith
                                (slideOutHorizontally(tween(190, easing = FastOutSlowInEasing)) { w -> -dir * (w / 4) } + fadeOut(tween(170)))
                        },
                        label = "sharedMorphCover",
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val dragPx = artSwipeX.value * 0.35f * (1f - t)
                                translationX = dragPx
                                val dragShrink = (abs(artSwipeX.value) / 200f).coerceIn(0f, 1f) * 0.025f * (1f - t)
                                scaleX = 1f - dragShrink
                                scaleY = 1f - dragShrink
                                compositingStrategy = if (artEdgeSolid < 0.99f) CompositingStrategy.Offscreen else CompositingStrategy.Auto
                            }
                            .drawWithContent {
                                drawContent()
                                if (artEdgeSolid < 0.99f) {
                                    // True bottom alpha dissolve at t=0 -> smoothly solidifies into crisp rounded card as t rises!
                                    // In Light Mode dissolve higher so dark covers never bleed behind dark title & [♡][^] pills.
                                    if (ext.isDark) {
                                        val midA = lerpFloat(0.42f, 1f, artEdgeSolid)
                                        drawRect(
                                            brush = Brush.verticalGradient(
                                                0.00f to Color.Black,
                                                0.58f to Color.Black,
                                                0.82f to Color.Black.copy(alpha = midA),
                                                1.00f to Color.Black.copy(alpha = artEdgeSolid)
                                            ),
                                            blendMode = BlendMode.DstIn
                                        )
                                    } else {
                                        val midA = lerpFloat(0.18f, 1f, artEdgeSolid)
                                        drawRect(
                                            brush = Brush.verticalGradient(
                                                0.00f to Color.Black,
                                                0.48f to Color.Black,
                                                0.72f to Color.Black.copy(alpha = midA),
                                                0.88f to Color.Black.copy(alpha = artEdgeSolid),
                                                1.00f to Color.Black.copy(alpha = artEdgeSolid)
                                            ),
                                            blendMode = BlendMode.DstIn
                                        )
                                    }
                                }
                            }
                    ) { (artUrl, artTrackId) ->
                        AnimatedCoverBanner(
                            artworkUrl = artUrl,
                            contentDescription = track.title,
                            animatedBanner = if (animatedBanner?.trackId == artTrackId) animatedBanner else null,
                            isPlaying = state.isPlaying,
                            playbackPositionMs = displayPosMs,
                            isVisible = (t < 0.72f || isGlassMvMode || useFullBlurredMvInLyrics) && q < 0.12f,
                            enabled = animatedBannerEnabled,
                            crossfadeMs = 0,
                            cinemaFitFraction = cinemaFactor,
                            blurRadiusDp = liveMvBlurDp,
                            dimAlpha = liveMvDimAlpha,
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    // Top status bar legibility vignette (only when full-bleed at t < 0.5)
                    if (t < 0.5f) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(92.dp)
                                .graphicsLayer { alpha = (1f - t * 2f).coerceIn(0f, 1f) }
                                .background(
                                    Brush.verticalGradient(
                                        0f to Color.Black.copy(alpha = 0.52f),
                                        1f to Color.Transparent
                                    )
                                )
                        )
                    }
                }

                // LAYER 1B: Crisp 56dp Mini Album Thumbnail at top-left when Layer 1 stays full-screen blurred MV behind standard Lyrics
                if (blurredLiveMvFactor > 0.02f) {
                    Box(
                        modifier = Modifier
                            .offset {
                                IntOffset(
                                    with(density) { 22.dp.roundToPx() },
                                    with(density) { miniHeaderTop.roundToPx() }
                                )
                            }
                            .size(56.dp)
                            .graphicsLayer {
                                alpha = blurredLiveMvFactor
                                val sc = lerpFloat(0.86f, 1f, blurredLiveMvFactor)
                                scaleX = sc
                                scaleY = sc
                                shadowElevation = with(density) { 12.dp.toPx() }
                                shape = RoundedCornerShape(12.dp)
                                clip = true
                            }
                            .clickable(enabled = blurredLiveMvFactor > 0.5f) {
                                haptics.trigger(HapticCue.TAP)
                                animateToStage(0f)
                            }
                    ) {
                        TrackArtwork(
                            artworkUrl = track.artworkUrl,
                            contentDescription = track.title,
                            size = 56.dp,
                            cornerRadius = 12.dp
                        )
                    }
                }

                // LAYER 2: RISING EXPANDABLE LYRICS / LIVE SPECTRUM STAGE (standard modes OR collapsed peek pill)
                if (!isGlassMvMode || lyricsPeekLabelAlpha > 0.01f) {
                    Box(
                        modifier = Modifier
                            .offset {
                                IntOffset(
                                    with(density) { lyricsBoxSidePad.roundToPx() },
                                    with(density) { lyricsBoxTop.roundToPx() }
                                )
                            }
                            .width((screenW - lyricsBoxSidePad * 2).coerceAtLeast(100.dp))
                            .height(lyricsBoxH)
                            .clip(RoundedCornerShape(topStart = lyricsBoxCorner, topEnd = lyricsBoxCorner))
                            .background(peekCardBg.copy(alpha = peekCardBg.alpha * (1f - t * 0.96f).coerceIn(0f, 1f)))
                            .border(
                                width = if (t < 0.65f) 0.75.dp else 0.dp,
                                color = peekCardBorder.copy(alpha = peekCardBorder.alpha * (1f - t * 1.5f).coerceIn(0f, 1f)),
                                shape = RoundedCornerShape(topStart = lyricsBoxCorner, topEnd = lyricsBoxCorner)
                            )
                    ) {
                        // Expanded live synced lyrics OR Desktop-parity Mirror-Wave Spectrum Visualizer
                        if (!isGlassMvMode && (lyricsFullAlpha > 0.01f || nestedDragOriginStage == 1)) {
                            AnimatedContent(
                                targetState = effectiveStagePane,
                                transitionSpec = {
                                    (fadeIn(tween(260, easing = FastOutSlowInEasing)) +
                                        scaleIn(initialScale = 0.96f, animationSpec = tween(260, easing = FastOutSlowInEasing))) togetherWith
                                        (fadeOut(tween(180)) + scaleOut(targetScale = 0.96f, animationSpec = tween(180)))
                                },
                                label = "stageLyricsOrSpectrum",
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(end = 44.dp)
                                    .graphicsLayer {
                                        alpha = lyricsFullAlpha
                                        val sc = lerpFloat(0.94f, 1.0f, tEase)
                                        scaleX = sc
                                        scaleY = sc
                                    }
                            ) { paneMode ->
                                if (paneMode == LyricsStagePaneMode.VISUALIZER) {
                                    AndroidCinemaSpectrumStage(
                                        isPlaying = state.isPlaying,
                                        accentColor = visuals.primaryGlow,
                                        textTint = controlsTint,
                                        subtleTint = controlsSubtleTint,
                                        autoFallbackNoLyrics = isAutoVizFallback,
                                        compactGlassMode = false,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    CompositionLocalProvider(LocalOverscrollConfiguration provides null) {
                                        SyncedLyricsStage(
                                            lyrics = lyrics,
                                            lyricStyle = lyricStyle,
                                            lyricScale = lyricScale,
                                            lyricOffsetMs = lyricOffsetMs,
                                            lyricDistanceBlur = lyricDistanceBlur,
                                            lyricGlow = lyricGlow,
                                            glowColor = visuals.primaryGlow,
                                            isLoading = isLoadingLyrics,
                                            positionMs = displayPosMs,
                                            listState = lyricsListState,
                                            plainScrollState = plainLyricsScrollState,
                                            userScrollEnabled = true,
                                            textTintOverride = if (darkStageFactor > 0.35f) Color.White else null,
                                            onSeekTo = { targetMs ->
                                                haptics.trigger(HapticCue.TICK)
                                                onSeekTo(targetMs)
                                            },
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                }
                            }
                        }

                        // Collapsed bottom Lyrics Peek Pill header (fades out cleanly as card expands into lyrics)
                        if (lyricsPeekLabelAlpha > 0.01f) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(peekCardH)
                                    .graphicsLayer { alpha = lyricsPeekLabelAlpha }
                                    .clickable(enabled = t < 0.3f) {
                                        haptics.trigger(HapticCue.TAP)
                                        animateToStage(1f)
                                    }
                                    .padding(horizontal = 20.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = if (!isLoadingLyrics && !hasAnyLyrics) {
                                        "Vuốt lên để xem phổ âm thanh"
                                    } else {
                                        currentLyricPreview
                                    },
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontSize = 15.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = ext.playerOnSurface.copy(alpha = if (lyrics.hasSynced || !hasAnyLyrics) 0.92f else 0.62f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(Modifier.width(8.dp))
                                Icon(
                                    imageVector = if (!isLoadingLyrics && !hasAnyLyrics) Icons.Rounded.Equalizer else Icons.Rounded.Lyrics,
                                    contentDescription = if (!isLoadingLyrics && !hasAnyLyrics) "Xem phổ âm thanh" else "Xem lời",
                                    tint = ext.playerOnSurfaceSubtle.copy(alpha = 0.70f),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }

                // LAYER 2B: FLOATING DRAGGABLE LIQUID-GLASS MV LYRICS / SPECTRUM CARD (LyricStyle.GLASS_MV_CARD)
                if (isGlassMvMode && (lyricsFullAlpha > 0.01f || nestedDragOriginStage == 1)) {
                    FloatingGlassMvLyricsCard(
                        track = track,
                        lyrics = lyrics,
                        lyricScale = lyricScale,
                        lyricOffsetMs = lyricOffsetMs,
                        lyricDistanceBlur = lyricDistanceBlur,
                        lyricGlow = lyricGlow,
                        glowColor = visuals.primaryGlow,
                        isPlaying = state.isPlaying,
                        isLoadingLyrics = isLoadingLyrics,
                        positionMs = displayPosMs,
                        effectivePaneMode = effectiveStagePane,
                        autoFallbackNoLyrics = isAutoVizFallback,
                        listState = lyricsListState,
                        plainScrollState = plainLyricsScrollState,
                        screenW = screenW,
                        screenH = screenH,
                        topBound = statusBarTop + 28.dp,
                        bottomBound = if (cinemaChromeHidden) screenH - navBarBottom - 20.dp else controlsTop - 10.dp,
                        appearAlpha = lyricsFullAlpha,
                        appearScale = lerpFloat(0.92f, 1.0f, tEase),
                        onSeekTo = { targetMs ->
                            haptics.trigger(HapticCue.TICK)
                            onSeekTo(targetMs)
                        }
                    )
                }

                // LAYER 3: SINGLE SHARED GLIDING TITLE + OPUS BADGE + ARTIST
                if (titleVisibilityAlpha > 0.01f) {
                Column(
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                with(density) { titleX.roundToPx() },
                                with(density) { titleY.roundToPx() }
                            )
                        }
                        .width((screenW - titleX - titleRightPad).coerceAtLeast(120.dp))
                        .graphicsLayer {
                            scaleX = titleScale
                            scaleY = titleScale
                            alpha = titleVisibilityAlpha
                            transformOrigin = TransformOrigin(0f, 0.35f)
                        }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            enabled = t > 0.65f && !isGlassMvMode
                        ) {
                            haptics.trigger(HapticCue.TAP)
                            animateToStage(0f)
                        }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(modifier = Modifier.weight(1f, fill = false)) {
                            FadingMarqueeText(
                                text = track.title,
                                style = MaterialTheme.typography.headlineMedium.copy(
                                    fontSize = 23.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    letterSpacing = (-0.04).em
                                ),
                                color = controlsTint
                            )
                        }
                        if (badgeAlpha > 0.02f) {
                            val codecLabel = when {
                                isDownloaded -> "OFFLINE"
                                track.source == TrackSource.LOCAL -> "HI-FI"
                                else -> "OPUS"
                            }
                            Box(
                                modifier = Modifier
                                    .graphicsLayer {
                                        alpha = badgeAlpha
                                        scaleX = 0.85f + 0.15f * badgeAlpha
                                        scaleY = 0.85f + 0.15f * badgeAlpha
                                    }
                                    .clip(RoundedCornerShape(6.dp))
                                    .border(
                                        width = 0.9.dp,
                                        color = controlsTint.copy(alpha = 0.35f),
                                        shape = RoundedCornerShape(6.dp)
                                    )
                                    .background(controlsTint.copy(alpha = 0.08f))
                                    .clickable(enabled = badgeAlpha > 0.5f) { showEqSheet = true }
                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = codecLabel,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 0.04.em
                                    ),
                                    color = controlsTint.copy(alpha = 0.85f)
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    FadingMarqueeText(
                        text = track.displayArtist,
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        color = controlsSubtleTint
                    )
                }
                }

                // LAYER 4: RIGHT-SIDE FLOATING GLASS ACTION RAIL (Blur toggle + Lyrics<->Spectrum toggle + ^ + ♡)
                if (chromeAlpha > 0.01f) {
                if (stage1RailAlpha > 0.02f) {
                    // Backdrop Blur ON/OFF button (hidden in GLASS_MV_CARD mode where 16:9 MV intentionally stays crisp)
                    if (!isGlassMvMode) {
                        FlagshipCircleActionButton(
                            icon = if (lyricsBackdropBlur) Icons.Rounded.BlurOn else Icons.Rounded.BlurOff,
                            contentDescription = if (lyricsBackdropBlur) "Tắt mờ nền khi xem lời" else "Bật mờ nền khi xem lời",
                            tint = controlsTint.copy(alpha = if (lyricsBackdropBlur) 0.98f else 0.78f),
                            containerColor = if (lyricsBackdropBlur) effectivePillActiveFill else effectivePillFill,
                            onClick = {
                                if (stage1RailAlpha < 0.35f) return@FlagshipCircleActionButton
                                onToggleLyricsBackdropBlur()
                            },
                            modifier = Modifier
                                .offset {
                                    IntOffset(
                                        with(density) { rightRailX.roundToPx() },
                                        with(density) { (controlsTop - 202.dp).roundToPx() }
                                    )
                                }
                                .graphicsLayer {
                                    alpha = stage1RailAlpha
                                    val sc = lerpFloat(0.84f, 1f, stage1RailAlpha)
                                    scaleX = sc
                                    scaleY = sc
                                }
                        )
                    }

                    // Lyrics <-> Live Spectrum Visualizer toggle button (exact Desktop Cinema parity!)
                    val isVizActive = effectiveStagePane == LyricsStagePaneMode.VISUALIZER
                    FlagshipCircleActionButton(
                        icon = if (isVizActive) Icons.Rounded.Lyrics else Icons.Rounded.Equalizer,
                        contentDescription = if (isVizActive) "Chuyển sang Lời bài hát" else "Chuyển sang Phổ âm thanh",
                        tint = controlsTint.copy(alpha = 0.96f),
                        containerColor = if (isVizActive) effectivePillActiveFill else effectivePillFill,
                        onClick = {
                            if (stage1RailAlpha < 0.35f) return@FlagshipCircleActionButton
                            toggleLyricsVisualizerPane()
                        },
                        modifier = Modifier
                            .offset {
                                IntOffset(
                                    with(density) { rightRailX.roundToPx() },
                                    with(density) { (controlsTop - 152.dp).roundToPx() }
                                )
                            }
                            .graphicsLayer {
                                alpha = stage1RailAlpha
                                val sc = lerpFloat(0.84f, 1f, stage1RailAlpha)
                                scaleX = sc
                                scaleY = sc
                            }
                    )
                }

                FlagshipCircleActionButton(
                    icon = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = "Yêu thích",
                    tint = if (isFavorite) ext.accentRose else controlsTint.copy(alpha = 0.92f),
                    containerColor = if (isFavorite) effectivePillActiveFill else effectivePillFill,
                    onClick = {
                        if (chromeAlpha < 0.35f) return@FlagshipCircleActionButton
                        if (!isFavorite) {
                            haptics.trigger(HapticCue.LIKE)
                            likeBurstState.trigger()
                        } else {
                            haptics.trigger(HapticCue.UNLIKE)
                        }
                        onToggleFavorite()
                    },
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                with(density) { heartX.roundToPx() },
                                with(density) { heartY.roundToPx() }
                            )
                        }
                        .onGloballyPositioned { coords ->
                            likeBurstState.buttonCenterInRoot = coords.boundsInRoot().center
                        }
                        .graphicsLayer {
                            val combined = favScale * likeBurstState.buttonLandingScale.value
                            scaleX = combined
                            scaleY = combined
                            alpha = chromeAlpha
                        }
                )

                FlagshipCircleActionButton(
                    icon = Icons.Rounded.KeyboardArrowUp,
                    contentDescription = "Tùy chọn",
                    tint = controlsTint.copy(alpha = 0.92f),
                    containerColor = effectivePillFill,
                    onClick = {
                        if (chromeAlpha < 0.35f) return@FlagshipCircleActionButton
                        haptics.trigger(HapticCue.TAP)
                        showQuickMenuSheet = true
                    },
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                with(density) { chevronX.roundToPx() },
                                with(density) { chevronY.roundToPx() }
                            )
                        }
                        .graphicsLayer { alpha = chromeAlpha }
                )

                // LAYER 5: ROCK-STEADY PINNED SEEKBAR + OVERSIZED ⏪ ⏸ ⏩ TRANSPORT CONTROLS
                Column(
                    modifier = Modifier
                        .offset { IntOffset(0, with(density) { controlsTop.roundToPx() }) }
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp)
                        .graphicsLayer { alpha = chromeAlpha }
                ) {
                    SquigglySeekBar(
                        value = displayPosMs.toFloat().coerceIn(0f, safeDuration.toFloat()),
                        valueRange = 0f..safeDuration.toFloat(),
                        isPlaying = state.isPlaying,
                        squigglyEnabled = squigglySeekBar,
                        onValueChange = {
                            if (chromeAlpha < 0.35f) return@SquigglySeekBar
                            isScrubbing = true
                            scrubPositionMs = it
                        },
                        onValueChangeFinished = {
                            onSeekTo(scrubPositionMs.toLong())
                            isScrubbing = false
                        },
                        tintOverride = controlsTint,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = formatMillis(displayPosMs),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
                            color = controlsSubtleTint
                        )
                        Text(
                            text = formatMillis(state.durationMs),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
                            color = controlsSubtleTint
                        )
                    }

                    Spacer(Modifier.height(18.dp))

                    FlagshipCenteredTransportRow(
                        isPlaying = state.isPlaying,
                        isBuffering = state.isBuffering,
                        tint = controlsTint,
                        prevKickX = prevKickX.value,
                        nextKickX = nextKickX.value,
                        onPrevious = ::triggerSkipPrevious,
                        onTogglePlayPause = onTogglePlayPause,
                        onNext = ::triggerSkipNext
                    )
                }

                // LAYER 6: BOTTOM "BÀI TIẾP THEO" PEEKING CARD (glides smoothly into bottom edge as Lyrics opens!)
                val upNextPeekAlpha = ((t - 0.30f) / 0.55f).coerceIn(0f, 1f) * (1f - q * 2.5f).coerceIn(0f, 1f) * chromeAlpha
                if (upNextPeekAlpha > 0.01f) {
                    val peekSlideY = (1f - tEase) * with(density) { 64.dp.toPx() }
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp)
                            .fillMaxWidth()
                            .graphicsLayer {
                                alpha = upNextPeekAlpha
                                translationY = peekSlideY
                            }
                            .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                            .background(effectivePeekCardBg)
                            .border(
                                width = 0.75.dp,
                                color = effectivePeekCardBorder,
                                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
                            )
                            .clickable(enabled = upNextPeekAlpha > 0.4f) {
                                haptics.trigger(HapticCue.TAP)
                                animateToStage(2f)
                            }
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (nextTrack != null) {
                                TrackArtwork(
                                    artworkUrl = nextTrack.artworkUrl,
                                    contentDescription = nextTrack.title,
                                    size = 42.dp,
                                    cornerRadius = 9.dp
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Bài tiếp theo",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = controlsSubtleTint
                                    )
                                    Text(
                                        text = "${nextTrack.title} - ${nextTrack.displayArtist}",
                                        style = MaterialTheme.typography.titleMedium.copy(
                                            fontSize = 14.5.sp,
                                            fontWeight = FontWeight.Bold
                                        ),
                                        color = controlsTint,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            } else {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Bài tiếp theo", style = MaterialTheme.typography.labelSmall, color = controlsSubtleTint)
                                    Text(
                                        text = "Xem hàng chờ phát (${state.queue.size} bài)",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = controlsTint
                                    )
                                }
                            }
                        }
                    }
                }
                }
            }
            }

            // LAYER 7: EXPANDING "BÀI TIẾP THEO" UP-NEXT QUEUE SHEET (rises fluidly from bottom card at stage 1f -> 2f!)
            if (q > 0.005f || nestedDragOriginStage == 2) {
                val queueTopY = lerp(screenH - navBarBottom - 66.dp, statusBarTop + 26.dp, qEase)
                val queueCorner = lerp(26.dp, 0.dp, (qEase * 1.4f).coerceIn(0f, 1f))
                Column(
                    modifier = Modifier
                        .offset { IntOffset(0, with(density) { queueTopY.roundToPx() }) }
                        .fillMaxSize()
                        .graphicsLayer {
                            alpha = (qEase * 1.45f).coerceIn(0f, 1f)
                            val sc = lerpFloat(0.96f, 1.0f, qEase)
                            scaleX = sc
                            scaleY = sc
                        }
                        .clip(RoundedCornerShape(topStart = queueCorner, topEnd = queueCorner))
                        .background(
                            queueSheetBg.copy(
                                alpha = queueSheetBg.alpha * (1f - qEase * (if (ext.isDark) 0.45f else 0.12f))
                            )
                        )
                        .navigationBarsPadding()
                        .padding(horizontal = 24.dp)
                        .padding(bottom = statusBarTop + 34.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp, bottom = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clickable {
                                    haptics.trigger(HapticCue.TAP)
                                    animateToStage(1f)
                                }
                        ) {
                            Text(
                                text = "Bài tiếp theo",
                                style = MaterialTheme.typography.headlineMedium.copy(
                                    fontSize = 24.sp,
                                    fontWeight = FontWeight.ExtraBold
                                ),
                                color = ext.playerOnSurface
                            )
                            Text(
                                text = "${state.queue.size} bài trong hàng chờ • Vuốt xuống để về Lời",
                                style = MaterialTheme.typography.bodyMedium,
                                color = ext.playerOnSurfaceSubtle
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FlagshipCircleActionButton(
                                icon = Icons.Rounded.Shuffle,
                                contentDescription = "Trộn bài",
                                tint = ext.playerOnSurface,
                                containerColor = if (state.shuffleEnabled) pillActiveFill else pillFill,
                                onClick = onToggleShuffle
                            )
                            FlagshipCircleActionButton(
                                icon = if (state.repeatMode == RepeatModeState.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                                contentDescription = "Lặp lại",
                                tint = ext.playerOnSurface,
                                containerColor = if (state.repeatMode != RepeatModeState.OFF) pillActiveFill else pillFill,
                                onClick = onCycleRepeat
                            )
                        }
                    }

                    CompositionLocalProvider(LocalOverscrollConfiguration provides null) {
                        QueueStage(
                            queue = state.queue,
                            currentIndex = state.currentIndex,
                            isPlaying = state.isPlaying,
                            listState = queueListState,
                            userScrollEnabled = true,
                            onJump = onJumpQueue,
                            onRemove = onRemoveQueue,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                        )
                    }

                    Spacer(Modifier.height(10.dp))

                    AppleSwellingVolumeBar(
                        tint = ext.playerOnSurface,
                        subtleTint = ext.playerOnSurfaceSubtle,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        QuickPillChip(
                            icon = Icons.Rounded.GraphicEq,
                            label = "Equalizer",
                            bg = pillFill,
                            fg = ext.playerOnSurface,
                            onClick = { showEqSheet = true },
                            modifier = Modifier.weight(1f)
                        )
                        QuickPillChip(
                            icon = Icons.Rounded.Bedtime,
                            label = state.sleepTimerRemainingMs?.let { formatMillis(it) } ?: "Hẹn giờ ngủ",
                            bg = if (state.sleepTimerRemainingMs != null) pillActiveFill else pillFill,
                            fg = ext.playerOnSurface,
                            onClick = { showSleepSheet = true },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // LAYER 8: TOP WHISPER DRAG HANDLE PILL (tap steps smoothly back: Queue -> Lyrics -> Cover -> Collapse!)
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 6.dp)
                    .clip(CircleShape)
                    .clickable {
                        haptics.trigger(HapticCue.TAP)
                        when {
                            stage.value > 1.35f -> animateToStage(1f)
                            stage.value > 0.35f -> animateToStage(0f)
                            else -> onCollapse()
                        }
                    }
                    .padding(horizontal = 28.dp, vertical = 6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .width(46.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(
                            if (t < 0.4f || darkStageFactor > 0.35f) Color.White.copy(alpha = 0.54f)
                            else ext.playerOnSurface.copy(alpha = 0.38f)
                        )
                )
            }

            TrackTransitionRingOverlay(trackId = track.id)
            LikeBurstOverlay(state = likeBurstState)
        }
    }

    // Emochy Quick Action Menu Sheet (triggered by the ^ chevron button on Page 0 & Page 1!)
    if (showQuickMenuSheet) {
        ModalBottomSheet(
            onDismissRequest = { showQuickMenuSheet = false },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp)
                    .padding(bottom = 30.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TrackArtwork(artworkUrl = track.artworkUrl, contentDescription = track.title, size = 48.dp, cornerRadius = 10.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(track.title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(track.displayArtist, style = MaterialTheme.typography.bodyMedium, color = ext.subtleText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }

                // Live Apple Swelling Volume Bar right inside quick controls
                AppleSwellingVolumeBar(
                    tint = MaterialTheme.colorScheme.onSurface,
                    subtleTint = ext.subtleText,
                    modifier = Modifier.fillMaxWidth()
                )

                // Grid of clean pill actions
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuickPillChip(
                        icon = Icons.Rounded.Shuffle,
                        label = if (state.shuffleEnabled) "Đang trộn" else "Trộn bài",
                        bg = if (state.shuffleEnabled) ext.chipSelectedBg else ext.chipFill,
                        fg = if (state.shuffleEnabled) ext.chipSelectedFg else MaterialTheme.colorScheme.onSurface,
                        onClick = onToggleShuffle,
                        modifier = Modifier.weight(1f)
                    )
                    QuickPillChip(
                        icon = if (state.repeatMode == RepeatModeState.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                        label = when (state.repeatMode) {
                            RepeatModeState.OFF -> "Lặp: Tắt"
                            RepeatModeState.ALL -> "Lặp: Tất cả"
                            RepeatModeState.ONE -> "Lặp: 1 bài"
                        },
                        bg = if (state.repeatMode != RepeatModeState.OFF) ext.chipSelectedBg else ext.chipFill,
                        fg = if (state.repeatMode != RepeatModeState.OFF) ext.chipSelectedFg else MaterialTheme.colorScheme.onSurface,
                        onClick = onCycleRepeat,
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuickPillChip(
                        icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                        label = "Thêm Playlist",
                        bg = ext.chipFill,
                        fg = MaterialTheme.colorScheme.onSurface,
                        onClick = { showQuickMenuSheet = false; onAddToPlaylist() },
                        modifier = Modifier.weight(1f)
                    )
                    if (track.source != TrackSource.LOCAL) {
                        QuickPillChip(
                            icon = if (isDownloaded) Icons.Rounded.CheckCircle else Icons.Rounded.Download,
                            label = if (isDownloaded) "Đã tải" else if (downloadProgress != null) "Đang tải..." else "Tải offline",
                            bg = if (isDownloaded) ext.chipSelectedBg else ext.chipFill,
                            fg = if (isDownloaded) ext.chipSelectedFg else MaterialTheme.colorScheme.onSurface,
                            onClick = { onDownloadOrDelete() },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuickPillChip(
                        icon = Icons.Rounded.GraphicEq,
                        label = "Equalizer",
                        bg = ext.chipFill,
                        fg = MaterialTheme.colorScheme.onSurface,
                        onClick = { showQuickMenuSheet = false; showEqSheet = true },
                        modifier = Modifier.weight(1f)
                    )
                    QuickPillChip(
                        icon = Icons.Rounded.Bedtime,
                        label = state.sleepTimerRemainingMs?.let { formatMillis(it) } ?: "Hẹn giờ ngủ",
                        bg = ext.chipFill,
                        fg = MaterialTheme.colorScheme.onSurface,
                        onClick = { showQuickMenuSheet = false; showSleepSheet = true },
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuickPillChip(
                        icon = if (lyricsBackdropBlur) Icons.Rounded.BlurOn else Icons.Rounded.BlurOff,
                        label = if (lyricsBackdropBlur) "Mờ nền lời: Bật" else "Mờ nền lời: Tắt",
                        bg = if (lyricsBackdropBlur) ext.chipSelectedBg else ext.chipFill,
                        fg = if (lyricsBackdropBlur) ext.chipSelectedFg else MaterialTheme.colorScheme.onSurface,
                        onClick = onToggleLyricsBackdropBlur,
                        modifier = Modifier.weight(1f)
                    )
                    QuickPillChip(
                        icon = if (effectiveStagePane == LyricsStagePaneMode.VISUALIZER) Icons.Rounded.Lyrics else Icons.Rounded.Equalizer,
                        label = if (effectiveStagePane == LyricsStagePaneMode.VISUALIZER) "Xem Lời" else "Phổ âm thanh",
                        bg = if (effectiveStagePane == LyricsStagePaneMode.VISUALIZER) ext.chipSelectedBg else ext.chipFill,
                        fg = if (effectiveStagePane == LyricsStagePaneMode.VISUALIZER) ext.chipSelectedFg else MaterialTheme.colorScheme.onSurface,
                        onClick = {
                            toggleLyricsVisualizerPane()
                            if (stage.value < 0.5f) animateToStage(1f)
                            showQuickMenuSheet = false
                        },
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuickPillChip(
                        icon = Icons.Rounded.AutoAwesome,
                        label = "Kiểu lời: ${lyricStyle.labelVi}",
                        bg = ext.chipFill,
                        fg = MaterialTheme.colorScheme.onSurface,
                        onClick = {
                            val next = LyricStyle.entries[(lyricStyle.ordinal + 1) % LyricStyle.entries.size]
                            onSelectLyricStyle(next)
                            if (next == LyricStyle.GLASS_MV_CARD && stage.value < 0.5f) {
                                animateToStage(1f)
                                showQuickMenuSheet = false
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                    QuickPillChip(
                        icon = Icons.Rounded.Share,
                        label = "Chia sẻ",
                        bg = ext.chipFill,
                        fg = MaterialTheme.colorScheme.onSurface,
                        onClick = {
                            showQuickMenuSheet = false
                            val shareText = if (track.source == TrackSource.YOUTUBE) {
                                "Nghe \"${track.title}\" - ${track.displayArtist} trên Auralis: https://music.youtube.com/watch?v=${track.id}"
                            } else {
                                "Đang nghe \"${track.title}\" - ${track.displayArtist} trên Auralis"
                            }
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, shareText)
                            }
                            context.startActivity(Intent.createChooser(shareIntent, "Chia sẻ bài hát"))
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }

    if (showSleepSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSleepSheet = false },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp)
                    .padding(bottom = 28.dp)
            ) {
                Text("Hẹn giờ tắt nhạc", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(14.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    listOf(null to "Tắt", 10 to "10 phút", 20 to "20 phút", 30 to "30 phút", 45 to "45 phút", 60 to "60 phút").forEach { (mins, label) ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(ext.chipFill)
                                .clickable {
                                    onSetSleepTimer(mins)
                                    showSleepSheet = false
                                }
                                .padding(horizontal = 18.dp, vertical = 11.dp)
                        ) {
                            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
        }
    }

    if (showEqSheet) {
        ModalBottomSheet(
            onDismissRequest = { showEqSheet = false },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp)
                    .padding(bottom = 28.dp)
            ) {
                Text("Phòng âm thanh & EQ 6 băng", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold))
                Spacer(Modifier.height(14.dp))
                InteractiveParametricEqCard(
                    eqEnabled = eqEnabled,
                    eqPresetName = eqPresetName,
                    eqBandsDb = eqBandsDb,
                    onToggleEnabled = onToggleEqEnabled,
                    onUpdateBands = onUpdateEqBands
                )
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(ext.chipFill)
                        .clickable { onToggleLoudnessNorm(!loudnessNormEnabled) }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Cân bằng âm lượng (Loudness)", style = MaterialTheme.typography.labelLarge)
                    Text(
                        if (loudnessNormEnabled) "Bật" else "Tắt",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = if (loudnessNormEnabled) MaterialTheme.colorScheme.primary else ext.subtleText
                    )
                }
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Bass Boost", style = MaterialTheme.typography.labelLarge)
                    Text("${bassBoostStrength / 10}%", color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.labelLarge)
                }
                Slider(
                    value = bassBoostStrength.toFloat(),
                    onValueChange = { onChangeBassBoost(it.toInt()) },
                    valueRange = 0f..1000f,
                    colors = SliderDefaults.colors(
                        thumbColor = ext.chipSelectedBg,
                        activeTrackColor = ext.chipSelectedBg,
                        inactiveTrackColor = ext.chipFill
                    )
                )
            }
        }
    }
}

/**
 * Emochy / Apple Music oversized 3-button centered transport row (⏪  ⏸  ⏩).
 */
@Composable
private fun FlagshipCenteredTransportRow(
    isPlaying: Boolean,
    isBuffering: Boolean,
    tint: Color,
    prevKickX: Float,
    nextKickX: Float,
    onPrevious: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(34.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PressScaleGlyphButton(onClick = onPrevious, size = 66.dp) {
            Icon(
                imageVector = Icons.Rounded.FastRewind,
                contentDescription = "Bài trước",
                tint = tint,
                modifier = Modifier
                    .size(48.dp)
                    .graphicsLayer { translationX = prevKickX }
            )
        }

        PressScaleGlyphButton(onClick = onTogglePlayPause, size = 76.dp, pressedScale = 0.80f) {
            if (isBuffering) {
                CircularProgressIndicator(
                    modifier = Modifier.size(34.dp),
                    strokeWidth = 3.dp,
                    color = tint
                )
            } else {
                AnimatedContent(
                    targetState = isPlaying,
                    transitionSpec = {
                        (scaleIn(initialScale = 0.65f, animationSpec = spring(dampingRatio = 0.62f, stiffness = 540f)) +
                            fadeIn(tween(140))) togetherWith
                            (scaleOut(targetScale = 0.65f, animationSpec = tween(110)) + fadeOut(tween(100)))
                    },
                    label = "transportPlayMorph"
                ) { playing ->
                    Icon(
                        imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (playing) "Tạm dừng" else "Phát",
                        tint = tint,
                        modifier = Modifier.size(62.dp)
                    )
                }
            }
        }

        PressScaleGlyphButton(onClick = onNext, size = 66.dp) {
            Icon(
                imageVector = Icons.Rounded.FastForward,
                contentDescription = "Bài tiếp theo",
                tint = tint,
                modifier = Modifier
                    .size(48.dp)
                    .graphicsLayer { translationX = nextKickX }
            )
        }
    }
}

@Composable
private fun QuickPillChip(
    icon: ImageVector,
    label: String,
    bg: Color,
    fg: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = spring(dampingRatio = 0.60f, stiffness = 540f),
        label = "quickPillScale"
    )
    Row(
        modifier = modifier
            .height(44.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(icon, null, tint = fg, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(7.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun AppleSwellingVolumeBar(
    tint: Color,
    subtleTint: Color,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }
    val scope = rememberCoroutineScope()

    fun readVolumeFraction(): Float {
        val am = audioManager ?: return 0.7f
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, max)
        return cur.toFloat() / max.toFloat()
    }

    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(readVolumeFraction()) }
    val shownLine = remember { Animatable(dragFraction) }
    val held = remember { Animatable(0f) }
    val stretch = remember { mutableFloatStateOf(0f) }
    val settleJob = remember { arrayOfNulls<Job>(1) }

    DisposableEffect(context, audioManager) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (!isDragging) {
                    val fresh = readVolumeFraction()
                    dragFraction = fresh
                    scope.launch {
                        shownLine.animateTo(fresh, spring(dampingRatio = 1f, stiffness = 400f))
                    }
                }
            }
        }
        val filter = IntentFilter("android.media.VOLUME_CHANGED_ACTION")
        runCatching {
            ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        }
        onDispose {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    fun applyVolume(fraction: Float) {
        val am = audioManager ?: return
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val idx = (fraction.coerceIn(0f, 1f) * max).roundToInt().coerceIn(0, max)
        runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, idx, 0) }
    }

    val activeLevel = if (isDragging) dragFraction else shownLine.value

    Row(
        modifier = modifier.height(26.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = if (activeLevel <= 0.01f) Icons.AutoMirrored.Rounded.VolumeMute else Icons.AutoMirrored.Rounded.VolumeDown,
            contentDescription = "Giảm âm lượng",
            tint = subtleTint.copy(alpha = 0.72f + 0.28f * held.value.coerceIn(0f, 1f)),
            modifier = Modifier.size(16.dp)
        )

        Spacer(
            modifier = Modifier
                .weight(1f)
                .height(26.dp)
                .pointerInput(audioManager) {
                    val reachPx = 18.dp.toPx()
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var travelled = 0f
                        val first = awaitHorizontalTouchSlopOrCancellation(down.id) { change, over ->
                            change.consume()
                            travelled = over
                        } ?: return@awaitEachGesture

                        settleJob[0]?.cancel()
                        isDragging = true
                        scope.launch { held.animateTo(1f, spring(dampingRatio = 0.7f, stiffness = 500f)) }
                        val trackW = size.width.toFloat().coerceAtLeast(1f)
                        val startVal = shownLine.value

                        fun updateDrag() {
                            val raw = startVal + travelled / trackW
                            val clamped = raw.coerceIn(0f, 1f)
                            dragFraction = clamped
                            applyVolume(clamped)
                            val over = when {
                                raw > 1f -> (raw - 1f) * trackW
                                raw < 0f -> raw * trackW
                                else -> 0f
                            }
                            stretch.floatValue = (over / (1f + abs(over) / reachPx)).coerceIn(-reachPx, reachPx)
                        }

                        updateDrag()
                        horizontalDrag(first.id) { change ->
                            travelled += change.positionChange().x
                            change.consume()
                            updateDrag()
                        }

                        val finalVal = dragFraction
                        scope.launch { shownLine.snapTo(finalVal) }
                        isDragging = false
                        val fromStretch = stretch.floatValue
                        settleJob[0] = scope.launch {
                            animate(
                                initialValue = fromStretch,
                                targetValue = 0f,
                                animationSpec = spring(dampingRatio = 0.48f, stiffness = 420f)
                            ) { v, _ -> stretch.floatValue = v }
                        }
                        scope.launch { held.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 380f)) }
                    }
                }
                .drawWithCache {
                    val thinPx = 5.dp.toPx()
                    val thickPx = 10.dp.toPx()
                    val reachPx = 18.dp.toPx()
                    onDrawBehind {
                        val h = held.value.coerceIn(0f, 1.15f)
                        val s = stretch.floatValue
                        val pull = (abs(s) / reachPx).coerceIn(0f, 1f)
                        val cy = size.height / 2f
                        val left = minOf(s, 0f) * 0.45f
                        val right = size.width + maxOf(s, 0f) * 0.45f
                        val w = (right - left).coerceAtLeast(1f)
                        val thickness = (thinPx + (thickPx - thinPx) * h) * (1f - 0.14f * pull)
                        val radius = CornerRadius(thickness / 2f)
                        val top = cy - thickness / 2f

                        drawRoundRect(
                            color = tint.copy(alpha = 0.20f + 0.08f * h),
                            topLeft = Offset(left, top),
                            size = Size(w, thickness),
                            cornerRadius = radius
                        )
                        val lvl = if (isDragging) dragFraction else shownLine.value
                        val filled = w * lvl.coerceIn(0f, 1f)
                        if (filled > 0.5f) {
                            drawRoundRect(
                                color = tint.copy(alpha = 0.92f),
                                topLeft = Offset(left, top),
                                size = Size(filled.coerceAtLeast(thickness), thickness),
                                cornerRadius = radius
                            )
                        }
                    }
                }
        )

        Icon(
            imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
            contentDescription = "Tăng âm lượng",
            tint = subtleTint.copy(alpha = 0.72f + 0.28f * held.value.coerceIn(0f, 1f)),
            modifier = Modifier.size(16.dp)
        )
    }
}

@Composable
private fun FadingMarqueeText(
    text: String,
    style: androidx.compose.ui.text.TextStyle,
    color: Color,
    modifier: Modifier = Modifier
) {
    var fullWidth by remember(text) { mutableIntStateOf(0) }
    Text(
        text = text,
        style = style,
        color = color,
        maxLines = 1,
        softWrap = false,
        onTextLayout = { fullWidth = it.size.width },
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                compositingStrategy = if (fullWidth > size.width + 0.5f) {
                    CompositingStrategy.Offscreen
                } else {
                    CompositingStrategy.Auto
                }
            }
            .drawWithCache {
                val fade = Brush.horizontalGradient(
                    0f to Color.Black,
                    0.85f to Color.Black,
                    1f to Color.Transparent
                )
                onDrawWithContent {
                    drawContent()
                    if (fullWidth > size.width + 0.5f) {
                        drawRect(brush = fade, blendMode = BlendMode.DstIn)
                    }
                }
            }
            .basicMarquee(
                iterations = Int.MAX_VALUE,
                repeatDelayMillis = 3500,
                initialDelayMillis = 3500,
                velocity = 28.dp
            )
    )
}

@Composable
private fun FlagshipCircleActionButton(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    containerColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.85f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 700f),
        label = "circleActionScale"
    )
    Box(
        modifier = modifier
            .size(38.dp)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .clip(CircleShape)
                .background(containerColor),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(19.dp)
            )
        }
    }
}

@Composable
private fun PressScaleGlyphButton(
    onClick: () -> Unit,
    size: Dp,
    pressedScale: Float = 0.84f,
    content: @Composable () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = spring(dampingRatio = 0.54f, stiffness = 700f),
        label = "glyphScale"
    )
    Box(
        modifier = Modifier
            .size(size)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

private val LyricGlideEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/**
 * Draggable Liquid-Glass Floating Lyrics Card overlaid over the full-screen Cinema MV stage
 * (LyricStyle.GLASS_MV_CARD). Features frosted specular glass transparency, mini cover + title/artist
 * header (double-tap header resets position), and our smooth 120fps multi-line synced scrolling lyrics.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FloatingGlassMvLyricsCard(
    track: Track,
    lyrics: LyricsResult,
    lyricScale: Float,
    lyricOffsetMs: Int,
    lyricDistanceBlur: Boolean,
    lyricGlow: Boolean,
    glowColor: Color,
    isPlaying: Boolean,
    isLoadingLyrics: Boolean,
    positionMs: Long,
    effectivePaneMode: LyricsStagePaneMode,
    autoFallbackNoLyrics: Boolean,
    listState: LazyListState,
    plainScrollState: ScrollState,
    screenW: Dp,
    screenH: Dp,
    topBound: Dp,
    bottomBound: Dp,
    appearAlpha: Float,
    appearScale: Float,
    onSeekTo: (Long) -> Unit
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val haptics = LocalAuralisHaptics.current

    val cardW = (screenW * 0.78f).coerceIn(264.dp, 340.dp)
    val cardH = 224.dp
    val sideMarginPx = with(density) { 12.dp.toPx() }
    val cardWPx = with(density) { cardW.toPx() }
    val cardHPx = with(density) { cardH.toPx() }
    val screenWPx = with(density) { screenW.toPx() }
    val minXPx = sideMarginPx
    val maxXPx = (screenWPx - cardWPx - sideMarginPx).coerceAtLeast(minXPx)
    val minYPx = with(density) { topBound.toPx() }
    val maxYPx = (with(density) { bottomBound.toPx() } - cardHPx).coerceAtLeast(minYPx)

    // Default left-center framing directly over the sharp 16:9 MV band (matching reference layout)
    val defaultXPx = with(density) { 16.dp.toPx() }.coerceIn(minXPx, maxXPx)
    val defaultYPx = (with(density) { screenH.toPx() } * 0.48f - cardHPx * 0.50f).coerceIn(minYPx, maxYPx)

    val offsetX = remember { Animatable(defaultXPx) }
    val offsetY = remember { Animatable(defaultYPx) }
    var isDraggingCard by remember { mutableStateOf(false) }

    // Keep card cleanly clamped whenever controls appear/disappear or bounds update
    LaunchedEffect(minXPx, maxXPx, minYPx, maxYPx) {
        if (!isDraggingCard) {
            val cx = offsetX.value.coerceIn(minXPx, maxXPx)
            val cy = offsetY.value.coerceIn(minYPx, maxYPx)
            if (abs(cx - offsetX.value) > 1f) {
                launch { offsetX.animateTo(cx, spring(dampingRatio = 0.88f, stiffness = 360f)) }
            }
            if (abs(cy - offsetY.value) > 1f) {
                launch { offsetY.animateTo(cy, spring(dampingRatio = 0.88f, stiffness = 360f)) }
            }
        }
    }

    val dragLiftScale by animateFloatAsState(
        targetValue = if (isDraggingCard) 1.03f else 1f,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 460f),
        label = "glassCardDragLift"
    )

    val cardShape = RoundedCornerShape(22.dp)
    val headerShadow = remember {
        Shadow(
            color = Color.Black.copy(alpha = 0.72f),
            offset = Offset(0f, 1.5f),
            blurRadius = 10f
        )
    }

    val latestMinX by rememberUpdatedState(minXPx)
    val latestMaxX by rememberUpdatedState(maxXPx)
    val latestMinY by rememberUpdatedState(minYPx)
    val latestMaxY by rememberUpdatedState(maxYPx)
    val latestDefaultX by rememberUpdatedState(defaultXPx)
    val latestDefaultY by rememberUpdatedState(defaultYPx)

    Box(
        modifier = Modifier
            .offset { IntOffset(offsetX.value.roundToInt(), offsetY.value.roundToInt()) }
            .size(width = cardW, height = cardH)
            .graphicsLayer {
                alpha = appearAlpha
                val sc = appearScale * dragLiftScale
                scaleX = sc
                scaleY = sc
                shadowElevation = with(density) { (if (isDraggingCard) 26.dp else 18.dp).toPx() }
                shape = cardShape
                clip = true
                ambientShadowColor = Color.Black.copy(alpha = 0.65f)
                spotShadowColor = Color.Black.copy(alpha = 0.72f)
            }
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.28f),
                        Color.White.copy(alpha = 0.14f),
                        Color.White.copy(alpha = 0.20f)
                    )
                )
            )
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.72f),
                        Color.White.copy(alpha = 0.24f),
                        Color.White.copy(alpha = 0.48f)
                    )
                ),
                shape = cardShape
            )
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Draggable glass header: mini cover + song title + artist + subtle grip (double-tap resets position)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onDoubleTap = {
                                haptics.trigger(HapticCue.TAP)
                                scope.launch {
                                    launch { offsetX.animateTo(latestDefaultX, spring(dampingRatio = 0.86f, stiffness = 340f)) }
                                    launch { offsetY.animateTo(latestDefaultY, spring(dampingRatio = 0.86f, stiffness = 340f)) }
                                }
                            }
                        )
                    }
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = {
                                isDraggingCard = true
                                haptics.trigger(HapticCue.TICK)
                            },
                            onDragEnd = {
                                isDraggingCard = false
                                scope.launch {
                                    val cx = offsetX.value.coerceIn(latestMinX, latestMaxX)
                                    val cy = offsetY.value.coerceIn(latestMinY, latestMaxY)
                                    launch { offsetX.animateTo(cx, spring(dampingRatio = 0.86f, stiffness = 380f)) }
                                    launch { offsetY.animateTo(cy, spring(dampingRatio = 0.86f, stiffness = 380f)) }
                                }
                            },
                            onDragCancel = { isDraggingCard = false },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                scope.launch {
                                    offsetX.snapTo((offsetX.value + dragAmount.x).coerceIn(latestMinX - 24f, latestMaxX + 24f))
                                    offsetY.snapTo((offsetY.value + dragAmount.y).coerceIn(latestMinY - 24f, latestMaxY + 24f))
                                }
                            }
                        )
                    }
                    .padding(start = 12.dp, end = 10.dp, top = 10.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .border(0.75.dp, Color.White.copy(alpha = 0.48f), RoundedCornerShape(8.dp))
                ) {
                    TrackArtwork(
                        artworkUrl = track.artworkUrl,
                        contentDescription = track.title,
                        size = 32.dp,
                        cornerRadius = 8.dp
                    )
                }
                Spacer(Modifier.width(9.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontSize = 13.sp,
                            fontWeight = FontWeight.ExtraBold,
                            shadow = headerShadow
                        ),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = track.displayArtist,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            shadow = headerShadow
                        ),
                        color = Color.White.copy(alpha = 0.90f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.DragIndicator,
                    contentDescription = "Kéo khung lời",
                    tint = Color.White.copy(alpha = if (isDraggingCard) 0.88f else 0.45f),
                    modifier = Modifier.size(16.dp)
                )
            }

            // Live multi-line smooth scrolling lyrics OR Mirror-Wave Spectrum inside the translucent glass frame
            AnimatedContent(
                targetState = effectivePaneMode,
                transitionSpec = {
                    (fadeIn(tween(220, easing = FastOutSlowInEasing))) togetherWith (fadeOut(tween(160)))
                },
                label = "glassCardLyricsOrSpectrum",
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = 12.dp, vertical = 2.dp)
            ) { paneMode ->
                if (paneMode == LyricsStagePaneMode.VISUALIZER) {
                    AndroidCinemaSpectrumStage(
                        isPlaying = isPlaying,
                        accentColor = glowColor,
                        textTint = Color.White,
                        subtleTint = Color.White.copy(alpha = 0.80f),
                        autoFallbackNoLyrics = autoFallbackNoLyrics,
                        compactGlassMode = true,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    CompositionLocalProvider(LocalOverscrollConfiguration provides null) {
                        SyncedLyricsStage(
                            lyrics = lyrics,
                            lyricStyle = LyricStyle.GLASS_MV_CARD,
                            lyricScale = lyricScale,
                            lyricOffsetMs = lyricOffsetMs,
                            lyricDistanceBlur = lyricDistanceBlur,
                            lyricGlow = lyricGlow,
                            glowColor = glowColor,
                            isLoading = isLoadingLyrics,
                            positionMs = positionMs,
                            listState = listState,
                            plainScrollState = plainScrollState,
                            userScrollEnabled = true,
                            compactGlassMode = true,
                            onSeekTo = onSeekTo,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }
    }
}

/**
 * Desktop Cinema-parity Live Mirror-Wave Acoustic Spectrum Visualizer (38 rounded mirrored bars
 * with smooth exponential attack/release physics, vertical white->accent->white gradient, and
 * soft pulsing bass halo). Automatically activates when a track has no lyrics and can be toggled
 * with 1 tap from Lyrics <-> Spectrum.
 */
@Composable
private fun AndroidCinemaSpectrumStage(
    isPlaying: Boolean,
    accentColor: Color,
    textTint: Color,
    subtleTint: Color,
    autoFallbackNoLyrics: Boolean,
    compactGlassMode: Boolean,
    modifier: Modifier = Modifier
) {
    val barCount = if (compactGlassMode) 28 else 38
    val smoothedBins = remember(barCount) { FloatArray(barCount) { 0.12f } }
    val phaseRef = remember { mutableFloatStateOf(0f) }
    val frameTick = remember { mutableIntStateOf(0) }

    LaunchedEffect(isPlaying, barCount) {
        var lastNanos = 0L
        while (true) {
            withFrameNanos { nanos ->
                val dt = if (lastNanos == 0L) 0.016f else ((nanos - lastNanos) / 1_000_000_000f).coerceIn(0.004f, 0.045f)
                lastNanos = nanos
                val phaseSpeed = if (isPlaying) 6.4f else 1.5f
                phaseRef.floatValue = (phaseRef.floatValue + dt * phaseSpeed) % 628.3185f
                val p = phaseRef.floatValue
                val attack = 1f - exp(-22f * dt)
                val release = 1f - exp(-8.5f * dt)

                for (i in 0 until barCount) {
                    val norm = i.toFloat() / (barCount - 1).coerceAtLeast(1).toFloat()
                    // Symmetric arch envelope (stronger energy near center-bass, airy taper at edges)
                    val centerArch = 1f - abs(norm * 2f - 1f) * 0.48f
                    val target = if (isPlaying) {
                        val w1 = 0.5f + 0.5f * sin(p * 1.15f + i * 0.46f)
                        val w2 = 0.5f + 0.5f * sin(p * 2.05f - i * 0.88f)
                        val w3 = 0.5f + 0.5f * sin(p * 0.62f + i * 0.24f)
                        val beatPulse = 0.72f + 0.28f * sin(p * 1.75f)
                        ((w1 * 0.48f + w2 * 0.34f + w3 * 0.18f) * centerArch * beatPulse).coerceIn(0.08f, 0.98f)
                    } else {
                        (0.09f + 0.06f * sin(p * 0.9f + i * 0.36f)) * centerArch
                    }
                    val prev = smoothedBins[i]
                    smoothedBins[i] = prev + (target - prev) * if (target > prev) attack else release
                }
                frameTick.intValue++
            }
        }
    }

    val captionShadow = remember(compactGlassMode) {
        if (compactGlassMode) {
            Shadow(color = Color.Black.copy(alpha = 0.72f), offset = Offset(0f, 1.5f), blurRadius = 9f)
        } else null
    }

    Column(
        modifier = modifier.padding(horizontal = if (compactGlassMode) 4.dp else 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (compactGlassMode) 88.dp else 210.dp)
        ) {
            // Read frameTick inside DrawScope for 0-recomposition 120fps rendering
            val tick = frameTick.intValue
            if (tick < 0) return@Canvas
            val w = size.width
            val h = size.height
            val midY = h * 0.5f

            // Soft ambient bass halo centered behind spectrum
            val bassEnergy = ((smoothedBins[0] + smoothedBins[1] + smoothedBins[2]) / 3f).coerceIn(0f, 1f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        accentColor.copy(alpha = (0.18f + bassEnergy * 0.22f).coerceAtMost(0.42f)),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.5f, midY),
                    radius = w * 0.48f
                ),
                radius = w * 0.48f,
                center = Offset(w * 0.5f, midY)
            )

            val step = w / barCount.toFloat()
            val barW = (step * 0.54f).coerceIn(3.dp.toPx(), 7.dp.toPx())
            val minHalfH = 3.5.dp.toPx()
            val maxHalfH = h * 0.45f

            for (i in 0 until barCount) {
                val mag = smoothedBins[i]
                val halfH = (mag * maxHalfH).coerceAtLeast(minHalfH)
                val x = i * step + (step - barW) * 0.5f
                val topY = midY - halfH
                val barH = halfH * 2f
                val barBrush = Brush.verticalGradient(
                    colors = listOf(
                        textTint.copy(alpha = 0.94f),
                        accentColor.copy(alpha = 0.90f),
                        textTint.copy(alpha = 0.24f)
                    ),
                    startY = topY,
                    endY = topY + barH
                )
                drawRoundRect(
                    brush = barBrush,
                    topLeft = Offset(x, topY),
                    size = Size(barW, barH),
                    cornerRadius = CornerRadius(barW * 0.5f, barW * 0.5f)
                )
            }
        }

        Spacer(Modifier.height(if (compactGlassMode) 6.dp else 18.dp))
        Text(
            text = if (autoFallbackNoLyrics) {
                if (compactGlassMode) "Không có lời • Phổ âm thanh" else "Bài hát chưa có lời • Đang hiển thị phổ âm thanh"
            } else {
                "Phổ âm thanh trực tiếp"
            },
            style = (if (compactGlassMode) MaterialTheme.typography.labelSmall else MaterialTheme.typography.bodyMedium).copy(
                fontWeight = FontWeight.Medium,
                shadow = captionShadow
            ),
            color = subtleTint,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SyncedLyricsStage(
    lyrics: LyricsResult,
    lyricStyle: LyricStyle,
    lyricScale: Float = 1.0f,
    lyricOffsetMs: Int = 0,
    lyricDistanceBlur: Boolean = true,
    lyricGlow: Boolean = true,
    glowColor: Color = Color.White,
    isLoading: Boolean,
    positionMs: Long,
    listState: LazyListState = rememberLazyListState(),
    plainScrollState: ScrollState = rememberScrollState(),
    userScrollEnabled: Boolean = true,
    compactGlassMode: Boolean = false,
    textTintOverride: Color? = null,
    onSeekTo: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val ext = LocalAuralisColors.current
    val safeScale = lyricScale.coerceIn(0.80f, 1.45f)
    val adjustedPosMs = (positionMs + lyricOffsetMs).coerceAtLeast(0L)
    val fgPrimary = when {
        compactGlassMode -> Color.White
        textTintOverride != null -> textTintOverride
        else -> ext.playerOnSurface
    }
    val fgSubtle = when {
        compactGlassMode -> Color.White.copy(alpha = 0.80f)
        textTintOverride != null -> textTintOverride.copy(alpha = 0.72f)
        else -> ext.playerOnSurfaceSubtle
    }
    if (isLoading) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(
                    color = fgPrimary,
                    strokeWidth = if (compactGlassMode) 2.dp else 2.5.dp,
                    modifier = Modifier.size(if (compactGlassMode) 22.dp else 34.dp)
                )
                Spacer(Modifier.height(if (compactGlassMode) 6.dp else 12.dp))
                Text(
                    "Đang tìm lời bài hát đồng bộ...",
                    color = fgSubtle,
                    style = if (compactGlassMode) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center
                )
            }
        }
        return
    }

    if (lyrics.hasSynced) {
        // Compute activeIndex here so the inner SyncedLyricsList NEVER recomposes on raw positionMs ticks!
        val activeIndex = remember(adjustedPosMs, lyrics.syncedLines) {
            computeActiveLyricIndex(lyrics.syncedLines, adjustedPosMs, leadMs = 240L)
        }
        SyncedLyricsList(
            lines = lyrics.syncedLines,
            activeIndex = activeIndex,
            lyricStyle = lyricStyle,
            safeScale = safeScale,
            lyricDistanceBlur = lyricDistanceBlur,
            lyricGlow = lyricGlow,
            glowColor = glowColor,
            listState = listState,
            userScrollEnabled = userScrollEnabled,
            compactGlassMode = compactGlassMode,
            textTintOverride = textTintOverride,
            onSeekTo = onSeekTo,
            modifier = modifier
        )
    } else if (!lyrics.plainLyrics.isNullOrBlank()) {
        val glassPlainShadow = if (compactGlassMode) {
            Shadow(color = Color.Black.copy(alpha = 0.72f), offset = Offset(0f, 1.5f), blurRadius = 10f)
        } else null
        Column(
            modifier = modifier
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithCache {
                    val edgeMask = Brush.verticalGradient(
                        0.00f to Color.Transparent,
                        0.08f to Color.Black,
                        0.90f to Color.Black,
                        1.00f to Color.Transparent
                    )
                    onDrawWithContent {
                        drawContent()
                        drawRect(brush = edgeMask, blendMode = BlendMode.DstIn)
                    }
                }
                .verticalScroll(plainScrollState, enabled = userScrollEnabled)
                .padding(vertical = if (compactGlassMode) 12.dp else 28.dp)
        ) {
            Text(
                text = lyrics.plainLyrics,
                style = MaterialTheme.typography.titleLarge.copy(
                    fontSize = ((if (compactGlassMode) 15.5f else 21f) * safeScale).sp,
                    lineHeight = ((if (compactGlassMode) 22f else 31f) * safeScale).sp,
                    fontWeight = FontWeight.Bold,
                    shadow = glassPlainShadow
                ),
                textAlign = if (compactGlassMode) TextAlign.Center else TextAlign.Start,
                color = fgPrimary.copy(alpha = 0.94f),
                modifier = Modifier.fillMaxWidth()
            )
        }
    } else {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(if (compactGlassMode) 12.dp else 24.dp)) {
                Icon(
                    Icons.Rounded.Lyrics,
                    null,
                    tint = fgSubtle,
                    modifier = Modifier.size(if (compactGlassMode) 24.dp else 40.dp)
                )
                Spacer(Modifier.height(if (compactGlassMode) 6.dp else 10.dp))
                Text(
                    text = "Bài hát này chưa có lời đồng bộ",
                    style = if (compactGlassMode) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleMedium,
                    color = fgPrimary,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun SyncedLyricsList(
    lines: List<LyricLine>,
    activeIndex: Int,
    lyricStyle: LyricStyle,
    safeScale: Float,
    lyricDistanceBlur: Boolean,
    lyricGlow: Boolean,
    glowColor: Color,
    listState: LazyListState,
    userScrollEnabled: Boolean,
    compactGlassMode: Boolean = false,
    textTintOverride: Color? = null,
    onSeekTo: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    var viewportHeightPx by remember { mutableIntStateOf(if (compactGlassMode) 480 else 600) }
    var userScrollPauseUntilMs by remember { mutableStateOf(0L) }
    var forceResumeCounter by remember { mutableIntStateOf(0) }
    val focalFraction = if (compactGlassMode) 0.50f else 0.25f

    // Respect manual user scrolling: pause auto-scroll briefly while user reads ahead/behind
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Start -> userScrollPauseUntilMs = Long.MAX_VALUE
                is DragInteraction.Stop, is DragInteraction.Cancel -> {
                    userScrollPauseUntilMs = SystemClock.uptimeMillis() + 3_200L
                }
            }
        }
    }

    // Silky Apple-Music-grade critically-damped spring scroll (centers active line cleanly in 3-line glass card!)
    LaunchedEffect(activeIndex, viewportHeightPx, forceResumeCounter, compactGlassMode) {
        if (activeIndex < 0 || lines.isEmpty()) return@LaunchedEffect
        val now = SystemClock.uptimeMillis()
        if (now < userScrollPauseUntilMs || listState.isScrollInProgress) return@LaunchedEffect

        val layoutInfo = listState.layoutInfo
        val visibleItem = layoutInfo.visibleItemsInfo.firstOrNull { it.index == activeIndex }
        if (visibleItem != null) {
            val deltaPx = if (compactGlassMode) {
                computeCenteredLyricScrollDeltaPx(
                    itemOffsetPx = visibleItem.offset,
                    itemSizePx = visibleItem.size,
                    beforeContentPaddingPx = layoutInfo.beforeContentPadding,
                    viewportHeightPx = viewportHeightPx,
                    centerFraction = 0.50f
                )
            } else {
                computeLyricScrollDeltaPx(
                    itemOffsetPx = visibleItem.offset,
                    beforeContentPaddingPx = layoutInfo.beforeContentPadding,
                    viewportHeightPx = viewportHeightPx,
                    focalFraction = focalFraction
                )
            }
            if (abs(deltaPx) > 1.5f) {
                runCatching {
                    listState.animateScrollBy(
                        value = deltaPx,
                        animationSpec = spring(
                            dampingRatio = 0.94f,
                            stiffness = if (compactGlassMode) 136f else 128f
                        )
                    )
                }
            }
        } else {
            // Far seek (e.g. user scrubbed seekbar): bring target smoothly into view then settle
            val targetOffset = if (compactGlassMode) {
                -((viewportHeightPx * 0.36f).roundToInt() - layoutInfo.beforeContentPadding).coerceAtLeast(0)
            } else {
                -((viewportHeightPx * focalFraction).roundToInt() - layoutInfo.beforeContentPadding).coerceAtLeast(0)
            }
            if (abs(activeIndex - listState.firstVisibleItemIndex) > 10) {
                runCatching {
                    listState.scrollToItem(
                        index = (activeIndex - 2).coerceAtLeast(0),
                        scrollOffset = 0
                    )
                }
                withFrameNanos { }
                val afterInfo = listState.layoutInfo
                val nowVisible = afterInfo.visibleItemsInfo.firstOrNull { it.index == activeIndex }
                if (nowVisible != null) {
                    val deltaPx = if (compactGlassMode) {
                        computeCenteredLyricScrollDeltaPx(
                            itemOffsetPx = nowVisible.offset,
                            itemSizePx = nowVisible.size,
                            beforeContentPaddingPx = afterInfo.beforeContentPadding,
                            viewportHeightPx = viewportHeightPx,
                            centerFraction = 0.50f
                        )
                    } else {
                        computeLyricScrollDeltaPx(
                            itemOffsetPx = nowVisible.offset,
                            beforeContentPaddingPx = afterInfo.beforeContentPadding,
                            viewportHeightPx = viewportHeightPx,
                            focalFraction = focalFraction
                        )
                    }
                    if (abs(deltaPx) > 1.5f) {
                        runCatching {
                            listState.animateScrollBy(
                                value = deltaPx,
                                animationSpec = spring(dampingRatio = 0.94f, stiffness = 135f)
                            )
                        }
                    }
                } else {
                    runCatching { listState.animateScrollToItem(index = activeIndex, scrollOffset = targetOffset) }
                }
            } else {
                runCatching { listState.animateScrollToItem(index = activeIndex, scrollOffset = targetOffset) }
                if (compactGlassMode) {
                    withFrameNanos { }
                    val afterInfo = listState.layoutInfo
                    val nowVisible = afterInfo.visibleItemsInfo.firstOrNull { it.index == activeIndex }
                    if (nowVisible != null) {
                        val deltaPx = computeCenteredLyricScrollDeltaPx(
                            itemOffsetPx = nowVisible.offset,
                            itemSizePx = nowVisible.size,
                            beforeContentPaddingPx = afterInfo.beforeContentPadding,
                            viewportHeightPx = viewportHeightPx,
                            centerFraction = 0.50f
                        )
                        if (abs(deltaPx) > 1.5f) {
                            runCatching {
                                listState.animateScrollBy(
                                    value = deltaPx,
                                    animationSpec = spring(dampingRatio = 0.94f, stiffness = 140f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val isCentered = compactGlassMode || lyricStyle == LyricStyle.MINIMAL_FUME

    LazyColumn(
        state = listState,
        userScrollEnabled = userScrollEnabled,
        contentPadding = if (compactGlassMode) {
            // Generous top/bottom padding so line 0 and last line center cleanly with prev/next always framed!
            PaddingValues(top = 64.dp, bottom = 72.dp)
        } else {
            PaddingValues(top = 42.dp, bottom = 180.dp)
        },
        verticalArrangement = Arrangement.spacedBy(if (compactGlassMode) 8.dp else 22.dp),
        modifier = modifier
            .onSizeChanged { viewportHeightPx = it.height.coerceAtLeast(100) }
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithCache {
                val edgeMask = Brush.verticalGradient(
                    0.00f to Color.Transparent,
                    (if (compactGlassMode) 0.08f else 0.09f) to Color.Black,
                    (if (compactGlassMode) 0.92f else 0.85f) to Color.Black,
                    1.00f to Color.Transparent
                )
                onDrawWithContent {
                    drawContent()
                    drawRect(brush = edgeMask, blendMode = BlendMode.DstIn)
                }
            }
    ) {
        itemsIndexed(lines, key = { idx, l -> "lyric_${idx}_${l.timeMs}" }) { index, line ->
            SyncedLyricLineItem(
                line = line,
                isCurrent = index == activeIndex,
                distance = if (activeIndex < 0) (index + 1).coerceAtMost(3) else abs(index - activeIndex),
                signedDelta = if (activeIndex < 0) (index + 1).coerceAtMost(3) else index - activeIndex,
                lyricStyle = lyricStyle,
                isCentered = isCentered,
                safeScale = safeScale,
                lyricDistanceBlur = lyricDistanceBlur,
                lyricGlow = lyricGlow,
                glowColor = glowColor,
                compactGlassMode = compactGlassMode,
                textTintOverride = textTintOverride,
                onTapLine = {
                    userScrollPauseUntilMs = 0L
                    forceResumeCounter++
                    onSeekTo(line.timeMs)
                }
            )
        }
    }
}

/**
 * Isolated GPU-driven lyric line: alpha, scale, wave lift, kinetic tilt, and Android 12+ RenderEffect
 * blur ALL run strictly inside Modifier.graphicsLayer so active line transitions incur ZERO per-frame
 * Text recompositions and glide smoothly at 120fps with organic distance-staggered wave ripples.
 */
@Composable
private fun SyncedLyricLineItem(
    line: LyricLine,
    isCurrent: Boolean,
    distance: Int,
    signedDelta: Int,
    lyricStyle: LyricStyle,
    isCentered: Boolean,
    safeScale: Float,
    lyricDistanceBlur: Boolean,
    lyricGlow: Boolean,
    glowColor: Color,
    compactGlassMode: Boolean = false,
    textTintOverride: Color? = null,
    onTapLine: () -> Unit
) {
    val ext = LocalAuralisColors.current
    val localDensity = LocalDensity.current
    val staggerMs = if (isCurrent) 0 else (distance.coerceAtMost(4) * 26)

    val isPorcelainInk = !ext.isDark && !compactGlassMode && textTintOverride == null
    val alphaState = animateFloatAsState(
        targetValue = when {
            isCurrent -> 1.0f
            compactGlassMode -> when (distance) {
                1 -> 0.62f
                2 -> 0.28f
                else -> 0.12f
            }
            !lyricDistanceBlur -> if (isPorcelainInk) 0.66f else 0.56f
            isPorcelainInk -> when (distance) {
                1 -> 0.54f
                2 -> 0.36f
                else -> 0.24f
            }
            distance == 1 -> 0.42f
            distance == 2 -> 0.26f
            else -> 0.15f
        },
        animationSpec = tween(durationMillis = 480, delayMillis = staggerMs, easing = LyricGlideEasing),
        label = "lyricAlpha"
    )
    val scaleState = animateFloatAsState(
        targetValue = when {
            isCurrent -> if (compactGlassMode) 1.0f else 1.02f
            distance == 1 -> if (compactGlassMode) 0.86f else 0.89f
            else -> if (compactGlassMode) 0.80f else 0.84f
        },
        animationSpec = spring(dampingRatio = 0.86f, stiffness = 175f),
        label = "lyricScale"
    )
    val wavePx = with(localDensity) { (if (compactGlassMode) 3.dp else 5.dp).toPx() }
    val waveOffsetYState = animateFloatAsState(
        targetValue = when {
            isCurrent -> 0f
            signedDelta < 0 -> -wavePx
            else -> wavePx
        },
        animationSpec = spring(dampingRatio = 0.88f, stiffness = 165f),
        label = "lyricWaveY"
    )
    val tiltXState = animateFloatAsState(
        targetValue = if (!compactGlassMode && lyricStyle == LyricStyle.KINETIC_TILT) {
            (signedDelta.coerceIn(-3, 3) * -5.5f)
        } else 0f,
        animationSpec = spring(dampingRatio = 0.88f, stiffness = 165f),
        label = "lyricTiltX"
    )
    val targetBlurPx = with(localDensity) {
        when {
            !lyricDistanceBlur || isCurrent || Build.VERSION.SDK_INT < Build.VERSION_CODES.S -> 0f
            compactGlassMode -> if (distance == 1) 0.55.dp.toPx() else 1.25.dp.toPx()
            distance == 1 -> 1.05.dp.toPx()
            else -> 2.15.dp.toPx()
        }
    }
    val blurPxState = animateFloatAsState(
        targetValue = targetBlurPx,
        animationSpec = tween(durationMillis = 460, delayMillis = staggerMs, easing = LyricGlideEasing),
        label = "lyricBlurPx"
    )
    val glowAlpha by animateFloatAsState(
        targetValue = if (!compactGlassMode && isCurrent && lyricGlow) {
            if (ext.isDark) 0.68f else 0.34f
        } else 0f,
        animationSpec = tween(durationMillis = 400, easing = LyricGlideEasing),
        label = "lyricGlowAlpha"
    )
    val activeShadow = when {
        compactGlassMode -> Shadow(
            color = Color.Black.copy(alpha = if (isCurrent) 0.78f else 0.55f),
            offset = Offset(0f, 1.5f),
            blurRadius = if (isCurrent) 11f else 7f
        )
        glowAlpha > 0.015f -> Shadow(
            color = glowColor.copy(alpha = glowAlpha),
            offset = Offset.Zero,
            blurRadius = 24f
        )
        else -> null
    }

    val effectiveScale = if (compactGlassMode) safeScale.coerceIn(0.85f, 1.12f) else safeScale

    Text(
        text = line.text,
        style = MaterialTheme.typography.headlineMedium.copy(
            fontSize = ((if (compactGlassMode) 15.5f else 29f) * effectiveScale).sp,
            lineHeight = ((if (compactGlassMode) 20.5f else 35f) * effectiveScale).sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (if (compactGlassMode) (-0.015).em else (-0.04).em),
            shadow = activeShadow
        ),
        maxLines = if (compactGlassMode) 2 else Int.MAX_VALUE,
        overflow = if (compactGlassMode) TextOverflow.Ellipsis else TextOverflow.Clip,
        color = when {
            compactGlassMode -> Color.White
            textTintOverride != null -> textTintOverride
            else -> ext.playerOnSurface
        },
        textAlign = if (isCentered) TextAlign.Center else TextAlign.Start,
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                alpha = alphaState.value
                val sc = scaleState.value
                scaleX = sc
                scaleY = sc
                translationY = waveOffsetYState.value
                rotationX = tiltXState.value
                transformOrigin = TransformOrigin(if (isCentered) 0.5f else 0f, 0.5f)
                cameraDistance = 16f * density
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val b = blurPxState.value
                    renderEffect = if (b > 0.25f) BlurEffect(b, b, TileMode.Decal) else null
                }
            }
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onTapLine)
            .padding(vertical = if (compactGlassMode) 1.5.dp else 3.dp)
    )
}

@Composable
private fun QueueStage(
    queue: List<Track>,
    currentIndex: Int,
    isPlaying: Boolean,
    listState: LazyListState = rememberLazyListState(),
    userScrollEnabled: Boolean = true,
    onJump: (Int) -> Unit,
    onRemove: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val ext = LocalAuralisColors.current
    LazyColumn(
        state = listState,
        userScrollEnabled = userScrollEnabled,
        modifier = modifier
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithCache {
                val edgeMask = Brush.verticalGradient(
                    0.00f to Color.Transparent,
                    0.05f to Color.Black,
                    0.92f to Color.Black,
                    1.00f to Color.Transparent
                )
                onDrawWithContent {
                    drawContent()
                    drawRect(brush = edgeMask, blendMode = BlendMode.DstIn)
                }
            },
        contentPadding = PaddingValues(top = 8.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        itemsIndexed(queue, key = { idx, t -> "q_${idx}_${t.id}" }) { idx, item ->
            val isCurrent = idx == currentIndex
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (isCurrent) ext.playerOnSurface.copy(alpha = if (ext.isDark) 0.14f else 0.10f)
                        else Color.Transparent
                    )
                    .clickable { onJump(idx) }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TrackArtwork(
                    artworkUrl = item.artworkUrl,
                    contentDescription = item.title,
                    size = 46.dp,
                    cornerRadius = 10.dp
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = ext.playerOnSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = item.displayArtist,
                        style = MaterialTheme.typography.bodyMedium,
                        color = ext.playerOnSurfaceSubtle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (isCurrent) {
                    AuroraEqualizerBars(isPlaying = isPlaying, tint = ext.playerOnSurface)
                } else {
                    IconButton(onClick = { onRemove(idx) }, modifier = Modifier.size(32.dp)) {
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = "Xóa khỏi hàng chờ",
                            tint = ext.playerOnSurfaceSubtle,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}
