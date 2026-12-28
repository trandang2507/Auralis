package com.auralis.music.ui.effects

import android.graphics.Matrix
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.auralis.music.data.remote.AnimatedBannerMedia
import com.auralis.music.playback.ChunkedRangeDataSource
import com.auralis.music.ui.components.HighResBannerImage
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

internal data class KenBurnsTransform(
    val scale: Float,
    val panFraction: Float
)

/**
 * C1-continuous Ken Burns transform anchored at neutral (scale = 1.0, pan = 0.0) when phase = 0
 * OR weight = 0. Prevents single-frame scale/position jumps when swipes start or settle.
 */
internal fun computeKenBurnsTransform(phaseRad: Float, weight: Float): KenBurnsTransform {
    val w = weight.coerceIn(0f, 1f)
    if (w <= 0.0001f) return KenBurnsTransform(scale = 1f, panFraction = 0f)
    val zoomFrac = 0.5f - 0.5f * cos(phaseRad)
    val panFrac = sin(phaseRad)
    return KenBurnsTransform(
        scale = 1f + 0.055f * zoomFrac * w,
        panFraction = panFrac * 0.016f * w
    )
}

/**
 * Full-bleed Now Playing & Hero visual banner with 3-tier motion priority:
 *  1) Apple Music Animated Motion Cover (3:4 portrait HLS `.m3u8`) or YouTube Official MV (`video/mp4`)
 *     decoded on hardware GPU into a Compose-friendly [TextureView] (obeys rounded corners,
 *     alpha dissolve [BlendMode.DstIn], and smooth shared-element Cover <-> Lyrics morph).
 *  2) Always renders crisp 1200px [HighResBannerImage] underneath with a zero-recomposition,
 *     C1-continuous Ken Burns cinema drift when static-only — zero black flashes, zero post-swipe
 *     image jump, zero audio-focus stealing, auto-pauses whenever app backgrounds or scrolls away.
 */
@OptIn(UnstableApi::class)
@Composable
fun AnimatedCoverBanner(
    artworkUrl: String?,
    contentDescription: String,
    animatedBanner: AnimatedBannerMedia?,
    isPlaying: Boolean,
    playbackPositionMs: Long,
    isVisible: Boolean,
    enabled: Boolean,
    enableKenBurns: Boolean = true,
    crossfadeMs: Int = 0,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var isAppForeground by remember { mutableStateOf(true) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> isAppForeground = true
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> isAppForeground = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val activeMedia = if (enabled && isVisible) animatedBanner else null
    var firstFrameRendered by remember(activeMedia?.videoUrl) { mutableStateOf(false) }
    var videoFailed by remember(activeMedia?.videoUrl) { mutableStateOf(false) }
    val videoShowing = activeMedia != null && firstFrameRendered && !videoFailed

    val videoAlphaState = animateFloatAsState(
        targetValue = if (videoShowing) 1f else 0f,
        animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
        label = "mvBannerCrossfade"
    )

    // Smooth, zero-jump Ken Burns drift: blends weight 0 <-> 1 and advances phase strictly in GPU draw phase
    val kenBurnsActive = enabled && enableKenBurns && isPlaying && isVisible && isAppForeground && !videoShowing
    val kenBurnsWeightState = animateFloatAsState(
        targetValue = if (kenBurnsActive) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (kenBurnsActive) 950 else 380,
            easing = FastOutSlowInEasing
        ),
        label = "coverKenBurnsWeight"
    )
    val driftPhaseState = remember(artworkUrl) { mutableFloatStateOf(0f) }

    LaunchedEffect(kenBurnsActive, artworkUrl) {
        if (!kenBurnsActive) return@LaunchedEffect
        var lastNanos = 0L
        val twoPi = (2.0 * PI).toFloat()
        val radPerSec = twoPi / 24f // gentle 24-second full cinema breath
        while (true) {
            withFrameNanos { frameNanos ->
                if (lastNanos != 0L) {
                    val dt = ((frameNanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    driftPhaseState.floatValue = (driftPhaseState.floatValue + dt * radPerSec) % twoPi
                }
                lastNanos = frameNanos
            }
        }
    }

    Box(modifier = modifier.fillMaxSize().clipToBounds()) {
        // Layer 0: Always-ready crisp 1200px HD artwork (0ms instant paint, zero black frame, zero recomposition!)
        HighResBannerImage(
            artworkUrl = artworkUrl,
            contentDescription = contentDescription,
            crossfadeMs = crossfadeMs,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val transform = computeKenBurnsTransform(
                        phaseRad = driftPhaseState.floatValue,
                        weight = kenBurnsWeightState.value
                    )
                    scaleX = transform.scale
                    scaleY = transform.scale
                    translationX = size.width * transform.panFraction
                }
        )

        // Layer 1: Muted hardware-decoded Motion Cover / MV TextureView (fades in after first frame)
        if (activeMedia != null && !videoFailed) {
            var videoW by remember(activeMedia.videoUrl) { mutableIntStateOf(0) }
            var videoH by remember(activeMedia.videoUrl) { mutableIntStateOf(0) }
            var textureViewRef by remember(activeMedia.videoUrl) { mutableStateOf<TextureView?>(null) }

            val videoPlayer = remember(activeMedia.videoUrl) {
                val httpFactory = DefaultHttpDataSource.Factory()
                    .setUserAgent(activeMedia.userAgent)
                    .setAllowCrossProtocolRedirects(true)
                    .setConnectTimeoutMs(8_000)
                    .setReadTimeoutMs(15_000)
                // Wrap with 512KB ChunkedRangeDataSource so YouTube googlevideo.com MV MP4s never hit 403/1MB cap
                // (non-googlevideo HLS URLs like Apple Music pass through automatically)
                val chunkedFactory = DataSource.Factory {
                    ChunkedRangeDataSource(httpFactory.createDataSource())
                }

                val loadControl = DefaultLoadControl.Builder()
                    .setBufferDurationsMs(
                        /* minBufferMs = */ 2_500,
                        /* maxBufferMs = */ 12_000,
                        /* bufferForPlaybackMs = */ 650,
                        /* bufferForPlaybackAfterRebufferMs = */ 1_200
                    )
                    .build()

                ExoPlayer.Builder(context)
                    .setMediaSourceFactory(DefaultMediaSourceFactory(chunkedFactory))
                    .setLoadControl(loadControl)
                    .setHandleAudioBecomingNoisy(false)
                    .build()
                    .apply {
                        // CRITICAL: never steal AudioFocus from AuralisMediaService, 100% muted
                        setAudioAttributes(AudioAttributes.DEFAULT, /* handleAudioFocus = */ false)
                        volume = 0f
                        repeatMode = Player.REPEAT_MODE_ONE

                        val itemBuilder = MediaItem.Builder().setUri(activeMedia.videoUrl)
                        if (activeMedia.isHls) {
                            itemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
                        }
                        setMediaItem(itemBuilder.build())
                        if (activeMedia.syncToAudio) {
                            val initPos = (playbackPositionMs + activeMedia.startOffsetMs).coerceAtLeast(0L)
                            if (initPos > 300L) seekTo(initPos)
                        } else if (activeMedia.startOffsetMs > 0L) {
                            seekTo(activeMedia.startOffsetMs)
                        }
                        prepare()
                    }
            }

            DisposableEffect(videoPlayer) {
                val listener = object : Player.Listener {
                    override fun onRenderedFirstFrame() {
                        firstFrameRendered = true
                    }

                    override fun onVideoSizeChanged(videoSize: VideoSize) {
                        if (videoSize.width > 0 && videoSize.height > 0) {
                            videoW = videoSize.width
                            videoH = videoSize.height
                            textureViewRef?.let { tv -> applyCenterCropMatrix(tv, videoW, videoH) }
                        }
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        videoFailed = true
                    }
                }
                videoPlayer.addListener(listener)
                onDispose {
                    videoPlayer.removeListener(listener)
                    runCatching { videoPlayer.clearVideoTextureView(textureViewRef) }
                    runCatching { videoPlayer.release() }
                }
            }

            // Sync play/pause strictly with song playback + foreground visibility (0 battery when backgrounded)
            LaunchedEffect(videoPlayer, isPlaying, isVisible, isAppForeground) {
                videoPlayer.playWhenReady = isPlaying && isVisible && isAppForeground
            }

            // Lock Official MV playback clock tightly to audio + intro offset (<= 650ms drift)
            LaunchedEffect(videoPlayer, activeMedia.syncToAudio, playbackPositionMs / 500L) {
                if (activeMedia.syncToAudio && firstFrameRendered && isVisible) {
                    val targetMs = (playbackPositionMs + activeMedia.startOffsetMs).coerceAtLeast(0L)
                    val clampedTarget = if (videoPlayer.duration > 1_000L) {
                        targetMs.coerceAtMost(videoPlayer.duration - 350L)
                    } else targetMs
                    val drift = abs(videoPlayer.currentPosition - clampedTarget)
                    if (drift > 650L) {
                        videoPlayer.seekTo(clampedTarget)
                    }
                }
            }

            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).apply {
                        isOpaque = false
                        textureViewRef = this
                        addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                            if (videoW > 0 && videoH > 0) {
                                applyCenterCropMatrix(this, videoW, videoH)
                            }
                        }
                        videoPlayer.setVideoTextureView(this)
                    }
                },
                update = { tv ->
                    textureViewRef = tv
                    if (videoW > 0 && videoH > 0) {
                        applyCenterCropMatrix(tv, videoW, videoH)
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = videoAlphaState.value }
            )
        }
    }
}

private fun applyCenterCropMatrix(tv: TextureView, videoW: Int, videoH: Int) {
    val viewW = tv.width.toFloat()
    val viewH = tv.height.toFloat()
    if (viewW <= 0f || viewH <= 0f || videoW <= 0 || videoH <= 0) return

    val videoRatio = videoW.toFloat() / videoH.toFloat()
    val viewRatio = viewW / viewH
    val scaleX: Float
    val scaleY: Float
    if (videoRatio > viewRatio) {
        scaleX = videoRatio / viewRatio
        scaleY = 1f
    } else {
        scaleX = 1f
        scaleY = viewRatio / videoRatio
    }
    val matrix = Matrix().apply {
        setScale(scaleX, scaleY, viewW / 2f, viewH / 2f)
    }
    tv.setTransform(matrix)
}
