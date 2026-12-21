package com.auralis.music.playback

import android.app.PendingIntent
import android.content.Intent
import android.media.audiofx.AudioEffect
import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.HeartRating
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.auralis.music.AuralisApp
import com.auralis.music.MainActivity
import com.auralis.music.R
import com.auralis.music.data.local.TrackEntity
import com.auralis.music.data.model.AudioQualityPref
import com.auralis.music.data.model.EqPreset
import com.auralis.music.data.model.Track
import com.auralis.music.data.model.TrackSource
import com.auralis.music.ui.components.highResArtworkUrl
import com.auralis.music.widget.AuralisWidgetReceiver
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.IOException

@OptIn(UnstableApi::class)
class AuralisMediaService : MediaLibraryService() {

    companion object {
        const val ROOT_ID = "auralis_root"
        const val NODE_FAVORITES = "auralis_favorites"
        const val NODE_RECENT = "auralis_recent"
        const val NODE_LOCAL = "auralis_local"
        const val NODE_DOWNLOADS = "auralis_downloads"

        const val CMD_SET_EQ = "com.auralis.music.CMD_SET_EQ"
        const val CMD_SET_EQ_BANDS = "com.auralis.music.CMD_SET_EQ_BANDS"
        const val CMD_SET_LOUDNESS = "com.auralis.music.CMD_SET_LOUDNESS"
        const val CMD_SET_BASS = "com.auralis.music.CMD_SET_BASS"
        const val CMD_TOGGLE_FAVORITE = "com.auralis.music.CMD_TOGGLE_FAVORITE"
        const val CMD_TOGGLE_SHUFFLE = "com.auralis.music.CMD_TOGGLE_SHUFFLE"
        const val ARG_EQ_PRESET = "eq_preset"
        const val ARG_EQ_ENABLED = "eq_enabled"
        const val ARG_EQ_BANDS = "eq_bands"
        const val ARG_LOUDNESS_ENABLED = "loudness_enabled"
        const val ARG_BASS_STRENGTH = "bass_strength"

        const val EXTRA_TRACK_ID = "auralis_track_id"
        const val EXTRA_TRACK_SOURCE = "auralis_track_source"
        const val EXTRA_TRACK_DURATION = "auralis_track_duration"

        @Volatile
        var activeAudioSessionId: Int = C.AUDIO_SESSION_ID_UNSET
            private set

        fun trackToMediaItem(track: Track): MediaItem {
            val extras = Bundle().apply {
                putString(EXTRA_TRACK_ID, track.id)
                putString(EXTRA_TRACK_SOURCE, track.source.name)
                putLong(EXTRA_TRACK_DURATION, track.durationMs)
            }
            val hdArtUri = highResArtworkUrl(track.artworkUrl, targetPx = 640)?.let { Uri.parse(it) }
            val metadataBuilder = MediaMetadata.Builder()
                .setTitle(track.title)
                .setDisplayTitle(track.title)
                .setArtist(track.displayArtist)
                .setAlbumArtist(track.displayArtist)
                .setSubtitle(track.displayArtist)
                .setAlbumTitle(track.album.ifBlank { "Auralis" })
                .setArtworkUri(hdArtUri)
                .setUserRating(HeartRating(track.isFavorite))
                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .setExtras(extras)
            if (track.durationMs > 0L) {
                metadataBuilder.setDurationMs(track.durationMs)
            }

            return MediaItem.Builder()
                .setMediaId(track.id)
                .setUri(track.playbackUriString)
                .setMediaMetadata(metadataBuilder.build())
                .build()
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var player: ExoPlayer
    private var standbyPlayer: ExoPlayer? = null
    private lateinit var sharedMediaSourceFactory: DefaultMediaSourceFactory
    private lateinit var sharedAudioAttributes: AudioAttributes
    private var mediaLibrarySession: MediaLibrarySession? = null
    private val audioEffects = AudioEffectsController()
    @Volatile private var cachedAudioQuality: AudioQualityPref = AudioQualityPref.HIGH
    @Volatile private var crossfadeEnabled: Boolean = false
    @Volatile private var crossfadeDurationSec: Int = CrossfadeMath.DEFAULT_SECONDS
    @Volatile private var skipSilenceEnabled: Boolean = false
    @Volatile private var favoriteIdSet: Set<String> = emptySet()
    private var announcedAudioSessionId: Int = C.AUDIO_SESSION_ID_UNSET

    // Dual-deck equal-power crossfade state
    private var crossfadeMonitorJob: Job? = null
    private var crossfadeRampJob: Job? = null
    private var isCrossfading: Boolean = false
    private var suppressNextTransitionCancel: Boolean = false
    private var armedNextMediaId: String? = null
    private var armedNextIndex: Int = C.INDEX_UNSET
    private var armedQueueCount: Int = 0
    private var lastCrossfadeSourceTrackKey: String? = null

    private val primaryPlayerListener = object : Player.Listener {
        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            activeAudioSessionId = audioSessionId
            audioEffects.attachToSession(audioSessionId)
            announceAudioEffectSession(audioSessionId)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying && player.audioSessionId != C.AUDIO_SESSION_ID_UNSET) {
                activeAudioSessionId = player.audioSessionId
                audioEffects.attachToSession(player.audioSessionId)
                announceAudioEffectSession(player.audioSessionId)
            }
            if (!isPlaying && isCrossfading) {
                cancelActiveCrossfade()
            }
            broadcastWidgetState()
            broadcastSystemMusicState(metaChanged = false)
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            disarmStandbyDeck()
            updateSystemNotificationButtons()
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            disarmStandbyDeck()
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK && isCrossfading) {
                cancelActiveCrossfade()
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (suppressNextTransitionCancel) {
                suppressNextTransitionCancel = false
            } else {
                if (isCrossfading) cancelActiveCrossfade()
                disarmStandbyDeck()
            }
            mediaItem?.mediaId?.let { id ->
                serviceScope.launch(Dispatchers.IO) {
                    runCatching { appContainer.database.dao().recordPlay(id) }
                }
            }
            updateSystemNotificationButtons()
            broadcastWidgetState()
            broadcastSystemMusicState(metaChanged = true)
        }
    }

    private val appContainer
        get() = (application as AuralisApp).container

    override fun onCreate() {
        super.onCreate()

        // Custom Media3 Notification with Auralis monochrome icon & rich system MediaStyle card
        val notificationProvider = DefaultMediaNotificationProvider.Builder(this)
            .setChannelId(AuralisApp.PLAYBACK_CHANNEL_ID)
            .setChannelName(R.string.notification_channel_name)
            .build().apply {
                setSmallIcon(R.drawable.ic_auralis_notification)
            }
        setMediaNotificationProvider(notificationProvider)

        // Local file/content URIs bypass disk cache; HTTP YouTube streams route through 512KB ChunkedRange + 128MB SimpleCache
        val httpFactory = ChunkedRangeDataSource.Factory(appContainer.okHttpClient)
        val cachedHttpFactory = CacheDataSource.Factory()
            .setCache(appContainer.playerCache)
            .setUpstreamDataSourceFactory(httpFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        val localFactory = DefaultDataSource.Factory(this)

        val routedUpstreamFactory = DataSource.Factory {
            val localDs = localFactory.createDataSource()
            val cacheDs = cachedHttpFactory.createDataSource()
            object : DataSource {
                private var active: DataSource = cacheDs
                override fun addTransferListener(transferListener: androidx.media3.datasource.TransferListener) {
                    localDs.addTransferListener(transferListener)
                    cacheDs.addTransferListener(transferListener)
                }
                override fun open(dataSpec: DataSpec): Long {
                    val scheme = dataSpec.uri.scheme
                    active = if (scheme == "file" || scheme == "content" || scheme == "asset") localDs else cacheDs
                    return active.open(dataSpec)
                }
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int = active.read(buffer, offset, length)
                override fun getUri(): Uri? = active.uri
                override fun getResponseHeaders(): Map<String, List<String>> = active.responseHeaders
                override fun close() = active.close()
            }
        }

        // Transparently resolves auralis://yt/<videoId> into fresh playable audio streams with zero blocking DataStore reads
        val resolvingFactory = ResolvingDataSource.Factory(routedUpstreamFactory) { dataSpec ->
            val uri = dataSpec.uri
            if (uri.scheme == "auralis" && uri.host == "yt") {
                val videoId = uri.pathSegments.firstOrNull()
                    ?: throw IOException("Thiếu mã bài hát YouTube")

                // 1. Check offline downloaded file first
                val localFile = runBlocking(Dispatchers.IO) {
                    appContainer.database.dao().getTrackById(videoId)?.localDownloadPath
                }?.let { File(it) }?.takeIf { it.exists() && it.length() > 1024L }

                if (localFile != null) {
                    return@Factory dataSpec.withUri(Uri.fromFile(localFile))
                }

                // 2. Only bypass network resolution when the ENTIRE requested span is already cached on disk
                val cache = appContainer.playerCache
                val cachedLen = runCatching {
                    androidx.media3.datasource.cache.ContentMetadata.getContentLength(cache.getContentMetadata(videoId))
                }.getOrDefault(C.LENGTH_UNSET.toLong())
                if (cachedLen > 0L && dataSpec.position < cachedLen) {
                    val needed = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
                        dataSpec.length
                    } else {
                        cachedLen - dataSpec.position
                    }
                    if (needed > 0L && cache.isCached(videoId, dataSpec.position, needed)) {
                        return@Factory dataSpec.buildUpon()
                            .setKey(videoId)
                            .build()
                    }
                }

                // 3. Resolve live YouTube Music audio stream (uses sticky healthy client + instant prefetch cache)
                val targetKbps = cachedAudioQuality.targetBitrateKbps
                val resolved = runBlocking(Dispatchers.IO) {
                    appContainer.ytClient.resolveAudioStream(videoId, targetKbps)
                } ?: throw IOException("Không thể trích xuất luồng phát cho $videoId")

                val headers = dataSpec.httpRequestHeaders.toMutableMap()
                headers["User-Agent"] = resolved.userAgent
                if (resolved.requireBoundedRange) {
                    headers[ChunkedRangeDataSource.HEADER_BOUNDED_RANGE] = "1"
                }
                resolved.contentLength?.takeIf { it > 0L }?.let { len ->
                    headers[ChunkedRangeDataSource.HEADER_CONTENT_LENGTH] = len.toString()
                }
                DataSpec.Builder()
                    .setUri(Uri.parse(resolved.url))
                    .setPosition(dataSpec.position)
                    .setLength(dataSpec.length)
                    .setKey(videoId)
                    .setFlags(dataSpec.flags)
                    .setHttpRequestHeaders(headers)
                    .build()
            } else {
                dataSpec
            }
        }

        sharedMediaSourceFactory = DefaultMediaSourceFactory(resolvingFactory)
        sharedAudioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        player = buildAudioDeck(handleAudioFocus = true)
        player.addListener(primaryPlayerListener)
        startCrossfadeMonitor()

        // Keep favorite heart icon on Origin Island / Lock Screen / System Media Card live-synced with Room DB
        serviceScope.launch {
            appContainer.database.dao().observeFavorites().collect { favs ->
                favoriteIdSet = favs.map { it.id }.toSet()
                updateSystemNotificationButtons()
            }
        }

        // Keep quality, crossfade, skipSilence, 6-band EQ, loudness, Bass & playback speed synced reactively
        serviceScope.launch {
            var appliedInitial = false
            appContainer.preferences.preferencesFlow.collect { prefs ->
                cachedAudioQuality = prefs.audioQuality
                val prevCrossfade = crossfadeEnabled
                crossfadeEnabled = prefs.crossfadeEnabled
                crossfadeDurationSec = CrossfadeMath.clampSeconds(prefs.crossfadeDurationSec)
                skipSilenceEnabled = prefs.skipSilenceEnabled
                player.skipSilenceEnabled = prefs.skipSilenceEnabled
                standbyPlayer?.skipSilenceEnabled = prefs.skipSilenceEnabled
                if (prevCrossfade && !crossfadeEnabled) {
                    cancelActiveCrossfade()
                    disarmStandbyDeck()
                }
                audioEffects.applyCustomBands(prefs.eqEnabled, prefs.eqBandsDb)
                audioEffects.applyLoudnessNormalization(prefs.loudnessNormEnabled)
                if (!appliedInitial) {
                    appliedInitial = true
                    audioEffects.applyBassBoost(prefs.bassBoostStrength)
                    player.setPlaybackSpeed(prefs.playbackSpeed)
                }
            }
        }

        val sessionActivityIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("open_player", true)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val bitmapLoader = AuralisBitmapLoader(this, appContainer.okHttpClient)

        mediaLibrarySession = MediaLibrarySession.Builder(this, player, AuralisLibraryCallback())
            .setSessionActivity(sessionActivityIntent)
            .setBitmapLoader(bitmapLoader)
            .setCustomLayout(buildCustomNotificationButtons())
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? {
        return mediaLibrarySession
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            AuralisWidgetReceiver.ACTION_PLAY_PAUSE -> {
                if (player.isPlaying) player.pause() else player.play()
            }
            AuralisWidgetReceiver.ACTION_NEXT -> {
                if (player.hasNextMediaItem()) player.seekToNextMediaItem()
            }
            AuralisWidgetReceiver.ACTION_PREV -> {
                if (player.hasPreviousMediaItem()) player.seekToPreviousMediaItem()
                else player.seekTo(0L)
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    private fun buildCustomNotificationButtons(): List<CommandButton> {
        val currentId = if (::player.isInitialized) player.currentMediaItem?.mediaId else null
        val isFav = currentId != null && currentId in favoriteIdSet
        val isShuffle = if (::player.isInitialized) player.shuffleModeEnabled else false

        val heartBtn = CommandButton.Builder()
            .setDisplayName(if (isFav) "Bỏ yêu thích" else "Yêu thích")
            .setIconResId(if (isFav) R.drawable.ic_notif_heart_filled else R.drawable.ic_notif_heart_outline)
            .setSessionCommand(SessionCommand(CMD_TOGGLE_FAVORITE, Bundle.EMPTY))
            .build()

        val shuffleBtn = CommandButton.Builder()
            .setDisplayName(if (isShuffle) "Tắt trộn bài" else "Trộn bài")
            .setIconResId(if (isShuffle) R.drawable.ic_notif_shuffle_on else R.drawable.ic_notif_shuffle_off)
            .setSessionCommand(SessionCommand(CMD_TOGGLE_SHUFFLE, Bundle.EMPTY))
            .build()

        return listOf(heartBtn, shuffleBtn)
    }

    private fun updateSystemNotificationButtons() {
        mediaLibrarySession?.setCustomLayout(buildCustomNotificationButtons())
    }

    /**
     * Broadcasts standard Android AudioEffect control session so vivo Super Audio / Hi-Fi /
     * Dolby / System Equalizer and spatial headphone DSP recognize Auralis identically to Spotify.
     */
    private fun announceAudioEffectSession(sessionId: Int) {
        if (sessionId == C.AUDIO_SESSION_ID_UNSET || sessionId == announcedAudioSessionId) return
        closeAudioEffectSession()
        announcedAudioSessionId = sessionId
        runCatching {
            sendBroadcast(
                Intent(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION).apply {
                    putExtra(AudioEffect.EXTRA_AUDIO_SESSION, sessionId)
                    putExtra(AudioEffect.EXTRA_PACKAGE_NAME, packageName)
                    putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
                }
            )
        }
    }

    private fun closeAudioEffectSession() {
        val oldId = announcedAudioSessionId
        if (oldId == C.AUDIO_SESSION_ID_UNSET) return
        announcedAudioSessionId = C.AUDIO_SESSION_ID_UNSET
        runCatching {
            sendBroadcast(
                Intent(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION).apply {
                    putExtra(AudioEffect.EXTRA_AUDIO_SESSION, oldId)
                    putExtra(AudioEffect.EXTRA_PACKAGE_NAME, packageName)
                }
            )
        }
    }

    /**
     * Broadcasts standard Android music metadata & playstate intents (`com.android.music.*`)
     * read by OEM media widgets (vivo Origin Player), Bluetooth car stereos, smartwatches, and KWGT.
     */
    private fun broadcastSystemMusicState(metaChanged: Boolean) {
        val current = player.currentMediaItem ?: return
        val meta = current.mediaMetadata
        val title = meta.title?.toString().orEmpty()
        val artist = meta.artist?.toString().orEmpty()
        val album = meta.albumTitle?.toString().orEmpty().ifBlank { "Auralis" }
        val duration = player.duration.takeIf { it > 0L }
            ?: meta.extras?.getLong(EXTRA_TRACK_DURATION)
            ?: 0L
        val pos = player.currentPosition.coerceAtLeast(0L)
        val playing = player.isPlaying

        val actions = if (metaChanged) {
            listOf("com.android.music.metachanged", "com.android.music.playstatechanged")
        } else {
            listOf("com.android.music.playstatechanged")
        }
        for (act in actions) {
            runCatching {
                sendBroadcast(
                    Intent(act).apply {
                        putExtra("id", current.mediaId.hashCode().toLong())
                        putExtra("track", title)
                        putExtra("artist", artist)
                        putExtra("album", album)
                        putExtra("duration", duration)
                        putExtra("position", pos)
                        putExtra("playing", playing)
                        putExtra("package", packageName)
                    }
                )
            }
        }
    }

    private fun toggleCurrentTrackFavorite() {
        val current = player.currentMediaItem ?: return
        val id = current.mediaId
        val meta = current.mediaMetadata
        serviceScope.launch(Dispatchers.IO) {
            val dao = appContainer.database.dao()
            val existing = dao.getTrackById(id)
            val nextFav = !(existing?.isFavorite ?: (id in favoriteIdSet))
            if (existing == null) {
                val src = meta.extras?.getString(EXTRA_TRACK_SOURCE)
                    ?.let { runCatching { TrackSource.valueOf(it) }.getOrNull() }
                    ?: TrackSource.YOUTUBE
                val track = Track(
                    id = id,
                    title = meta.title?.toString().orEmpty().ifBlank { "Đang phát" },
                    artist = meta.artist?.toString().orEmpty(),
                    album = meta.albumTitle?.toString().orEmpty(),
                    durationMs = meta.extras?.getLong(EXTRA_TRACK_DURATION) ?: 0L,
                    artworkUrl = meta.artworkUri?.toString(),
                    source = src,
                    isFavorite = nextFav
                )
                dao.upsertTrack(TrackEntity.fromModel(track))
            } else {
                dao.setFavorite(id, nextFav)
            }
        }
    }

    private fun broadcastWidgetState() {
        val current = player.currentMediaItem
        val meta = current?.mediaMetadata
        val updateIntent = Intent(this, AuralisWidgetReceiver::class.java).apply {
            action = AuralisWidgetReceiver.ACTION_UPDATE
            putExtra("title", meta?.title?.toString() ?: "Auralis")
            putExtra("artist", meta?.artist?.toString() ?: "Chạm để phát nhạc")
            putExtra("isPlaying", player.isPlaying)
        }
        sendBroadcast(updateIntent)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        crossfadeMonitorJob?.cancel()
        crossfadeRampJob?.cancel()
        closeAudioEffectSession()
        activeAudioSessionId = C.AUDIO_SESSION_ID_UNSET
        audioEffects.release()
        runCatching {
            standbyPlayer?.release()
            standbyPlayer = null
        }
        mediaLibrarySession?.run {
            player.release()
            release()
            mediaLibrarySession = null
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    /**
     * Builds an ExoPlayer audio deck sharing our fast-start LoadControl and YouTube/local
     * ResolvingDataSource + 128MB SimpleCache pipeline.
     */
    private fun buildAudioDeck(handleAudioFocus: Boolean): ExoPlayer {
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 15_000,
                /* maxBufferMs = */ 50_000,
                /* bufferForPlaybackMs = */ 800,
                /* bufferForPlaybackAfterRebufferMs = */ 1_500
            )
            .setTargetBufferBytes(6 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
        return ExoPlayer.Builder(this)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(sharedMediaSourceFactory)
            .setAudioAttributes(sharedAudioAttributes, handleAudioFocus)
            .setHandleAudioBecomingNoisy(handleAudioFocus)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
            .apply {
                skipSilenceEnabled = this@AuralisMediaService.skipSilenceEnabled
            }
    }

    private fun ensureStandbyDeck(): ExoPlayer {
        standbyPlayer?.let { return it }
        return buildAudioDeck(handleAudioFocus = false).also { standbyPlayer = it }
    }

    private fun disarmStandbyDeck() {
        armedNextMediaId = null
        armedNextIndex = C.INDEX_UNSET
        armedQueueCount = 0
        if (!isCrossfading) {
            standbyPlayer?.let { deck ->
                runCatching {
                    deck.playWhenReady = false
                    deck.stop()
                    deck.clearMediaItems()
                    deck.volume = 0f
                }
            }
        }
    }

    private fun cancelActiveCrossfade() {
        crossfadeRampJob?.cancel()
        crossfadeRampJob = null
        isCrossfading = false
        if (::player.isInitialized) {
            player.volume = 1f
        }
        standbyPlayer?.let { deck ->
            runCatching {
                deck.volume = 0f
                deck.playWhenReady = false
                deck.stop()
                deck.clearMediaItems()
            }
        }
        armedNextMediaId = null
        armedNextIndex = C.INDEX_UNSET
        armedQueueCount = 0
    }

    private fun startCrossfadeMonitor() {
        crossfadeMonitorJob?.cancel()
        crossfadeMonitorJob = serviceScope.launch {
            while (isActive) {
                if (!crossfadeEnabled || isCrossfading || !player.isPlaying) {
                    delay(300L)
                    continue
                }

                val duration = player.duration
                val position = player.currentPosition
                val effectiveMs = CrossfadeMath.computeEffectiveCrossfadeMs(duration, crossfadeDurationSec)
                val nextIdx = player.nextMediaItemIndex

                if (effectiveMs <= 0L ||
                    player.repeatMode == Player.REPEAT_MODE_ONE ||
                    nextIdx == C.INDEX_UNSET ||
                    nextIdx < 0 ||
                    nextIdx >= player.mediaItemCount
                ) {
                    disarmStandbyDeck()
                    delay(350L)
                    continue
                }

                val remaining = duration - position
                val nextItem = player.getMediaItemAt(nextIdx)
                val currentKey = "${player.currentMediaItemIndex}_${player.currentMediaItem?.mediaId}"

                if (!CrossfadeMath.shouldPreArm(remaining, effectiveMs)) {
                    if (armedNextMediaId != null && remaining > effectiveMs + CrossfadeMath.PRE_ARM_LEAD_MS + 2_500L) {
                        disarmStandbyDeck()
                    }
                    delay(if (remaining > effectiveMs + 15_000L) 400L else 120L)
                    continue
                }

                // Pre-arm standby deck with the full queue starting at nextIdx so Song B buffers to STATE_READY early
                if (armedNextMediaId != nextItem.mediaId ||
                    armedNextIndex != nextIdx ||
                    armedQueueCount != player.mediaItemCount
                ) {
                    val deck = ensureStandbyDeck()
                    val queueItems = (0 until player.mediaItemCount).map { idx -> player.getMediaItemAt(idx) }
                    deck.setAudioAttributes(sharedAudioAttributes, /* handleAudioFocus = */ false)
                    deck.volume = 0f
                    deck.playWhenReady = false
                    deck.repeatMode = player.repeatMode
                    deck.shuffleModeEnabled = player.shuffleModeEnabled
                    deck.playbackParameters = player.playbackParameters
                    deck.setMediaItems(queueItems, nextIdx, 0L)
                    deck.prepare()
                    armedNextMediaId = nextItem.mediaId
                    armedNextIndex = nextIdx
                    armedQueueCount = queueItems.size
                }

                // Trigger seamless dual-deck equal-power swap once inside crossfade window & Song B is buffered
                val readyDeck = standbyPlayer
                if (CrossfadeMath.shouldTriggerSwap(remaining, effectiveMs) &&
                    readyDeck != null &&
                    readyDeck.playbackState == Player.STATE_READY &&
                    lastCrossfadeSourceTrackKey != currentKey
                ) {
                    lastCrossfadeSourceTrackKey = currentKey
                    executeDualDeckCrossfade(
                        incomingDeck = readyDeck,
                        crossfadeMs = remaining.coerceIn(1_000L, effectiveMs)
                    )
                    delay(150L)
                } else {
                    delay(60L)
                }
            }
        }
    }

    /**
     * Performs a true zero-seam dual-deck equal-power crossfade:
     *  - Outgoing deck keeps playing Song A continuously without seeking, fading along cos(π/2 * t).
     *  - Incoming deck (already buffered to STATE_READY at 0:00) takes over MediaLibrarySession & AudioFocus,
     *    fading Song B along sin(π/2 * t) for constant studio loudness.
     */
    private fun executeDualDeckCrossfade(incomingDeck: ExoPlayer, crossfadeMs: Long) {
        val outgoingDeck = player
        isCrossfading = true
        armedNextMediaId = null
        armedNextIndex = C.INDEX_UNSET
        armedQueueCount = 0

        // Hand off AudioFocus cleanly before starting incomingDeck so Android never pauses outgoingDeck
        outgoingDeck.setAudioAttributes(sharedAudioAttributes, /* handleAudioFocus = */ false)
        outgoingDeck.setHandleAudioBecomingNoisy(false)
        outgoingDeck.removeListener(primaryPlayerListener)

        incomingDeck.setAudioAttributes(sharedAudioAttributes, /* handleAudioFocus = */ true)
        incomingDeck.setHandleAudioBecomingNoisy(true)
        incomingDeck.volume = 0f
        suppressNextTransitionCancel = true
        incomingDeck.addListener(primaryPlayerListener)

        // Swap primary deck & rebind MediaLibrarySession seamlessly (keeps same session token & Origin Island!)
        player = incomingDeck
        standbyPlayer = outgoingDeck
        mediaLibrarySession?.setPlayer(incomingDeck)

        incomingDeck.play()

        // Sync audio effects, Room play history, Origin Island & widget to incoming Song B immediately
        if (incomingDeck.audioSessionId != C.AUDIO_SESSION_ID_UNSET) {
            activeAudioSessionId = incomingDeck.audioSessionId
            audioEffects.attachToSession(incomingDeck.audioSessionId)
            announceAudioEffectSession(incomingDeck.audioSessionId)
        }
        incomingDeck.currentMediaItem?.mediaId?.let { id ->
            serviceScope.launch(Dispatchers.IO) {
                runCatching { appContainer.database.dao().recordPlay(id) }
            }
        }
        updateSystemNotificationButtons()
        broadcastWidgetState()
        broadcastSystemMusicState(metaChanged = true)

        crossfadeRampJob?.cancel()
        crossfadeRampJob = serviceScope.launch {
            val startTime = android.os.SystemClock.elapsedRealtime()
            try {
                while (isActive && isCrossfading) {
                    val elapsed = android.os.SystemClock.elapsedRealtime() - startTime
                    val progress = (elapsed.toFloat() / crossfadeMs.toFloat()).coerceIn(0f, 1f)
                    val (outVol, inVol) = CrossfadeMath.equalPowerVolumes(progress)
                    outgoingDeck.volume = outVol
                    incomingDeck.volume = inVol
                    if (progress >= 1f) break
                    delay(30L)
                }
            } finally {
                incomingDeck.volume = 1f
                runCatching {
                    outgoingDeck.volume = 0f
                    outgoingDeck.playWhenReady = false
                    outgoingDeck.stop()
                    outgoingDeck.clearMediaItems()
                }
                isCrossfading = false
                suppressNextTransitionCancel = false
                lastCrossfadeSourceTrackKey = null
            }
        }
    }

    private inner class AuralisLibraryCallback : MediaLibrarySession.Callback {

        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult {
            val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS
                .buildUpon()
                .add(SessionCommand(CMD_SET_EQ, Bundle.EMPTY))
                .add(SessionCommand(CMD_SET_EQ_BANDS, Bundle.EMPTY))
                .add(SessionCommand(CMD_SET_LOUDNESS, Bundle.EMPTY))
                .add(SessionCommand(CMD_SET_BASS, Bundle.EMPTY))
                .add(SessionCommand(CMD_TOGGLE_FAVORITE, Bundle.EMPTY))
                .add(SessionCommand(CMD_TOGGLE_SHUFFLE, Bundle.EMPTY))
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(sessionCommands)
                .setCustomLayout(buildCustomNotificationButtons())
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                CMD_SET_EQ -> {
                    val presetName = args.getString(ARG_EQ_PRESET)
                    val preset = presetName?.let { runCatching { EqPreset.valueOf(it) }.getOrNull() }
                    if (preset != null) audioEffects.applyPreset(preset)
                }
                CMD_SET_EQ_BANDS -> {
                    val enabled = args.getBoolean(ARG_EQ_ENABLED, false)
                    val bands = args.getFloatArray(ARG_EQ_BANDS)?.toList() ?: List(6) { 0f }
                    audioEffects.applyCustomBands(enabled, bands)
                }
                CMD_SET_LOUDNESS -> {
                    val enabled = args.getBoolean(ARG_LOUDNESS_ENABLED, true)
                    audioEffects.applyLoudnessNormalization(enabled)
                }
                CMD_SET_BASS -> {
                    val strength = args.getInt(ARG_BASS_STRENGTH, 0)
                    audioEffects.applyBassBoost(strength)
                }
                CMD_TOGGLE_FAVORITE -> {
                    toggleCurrentTrackFavorite()
                }
                CMD_TOGGLE_SHUFFLE -> {
                    player.shuffleModeEnabled = !player.shuffleModeEnabled
                    updateSystemNotificationButtons()
                }
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val root = MediaItem.Builder()
                .setMediaId(ROOT_ID)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle("Auralis")
                        .setIsBrowsable(true)
                        .setIsPlayable(false)
                        .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                        .build()
                )
                .build()
            return Futures.immediateFuture(LibraryResult.ofItem(root, params))
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
            serviceScope.future(Dispatchers.IO) {
                val items: List<MediaItem> = when (parentId) {
                    ROOT_ID -> listOf(
                        browsableFolder(NODE_FAVORITES, "Yêu thích"),
                        browsableFolder(NODE_RECENT, "Nghe gần đây"),
                        browsableFolder(NODE_DOWNLOADS, "Đã tải offline"),
                        browsableFolder(NODE_LOCAL, "Nhạc trên máy")
                    )
                    NODE_FAVORITES -> appContainer.database.dao().getFavoritesSnapshot()
                        .map { trackToMediaItem(it.toModel()) }
                    NODE_RECENT -> appContainer.database.dao().getHistorySnapshot()
                        .map { trackToMediaItem(it.toModel()) }
                    NODE_DOWNLOADS -> appContainer.database.dao().getDownloadsSnapshot()
                        .map { trackToMediaItem(it.toModel()) }
                    NODE_LOCAL -> appContainer.localScanner.scanLocalTracks()
                        .map { trackToMediaItem(it) }
                    else -> emptyList()
                }
                LibraryResult.ofItemList(ImmutableList.copyOf(items), params)
            }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<Void>> = serviceScope.future(Dispatchers.IO) {
            val results = appContainer.ytClient.searchSongs(query, limit = 15)
            session.notifySearchResultChanged(browser, query, results.size, params)
            LibraryResult.ofVoid(params)
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
            serviceScope.future(Dispatchers.IO) {
                val results = appContainer.ytClient.searchSongs(query, limit = pageSize.coerceIn(5, 25))
                    .map { trackToMediaItem(it) }
                LibraryResult.ofItemList(ImmutableList.copyOf(results), params)
            }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>
        ): ListenableFuture<MutableList<MediaItem>> {
            val updated = mediaItems.map { item ->
                if (item.localConfiguration != null) item
                else item.buildUpon().setUri("auralis://yt/${item.mediaId}").build()
            }.toMutableList()
            return Futures.immediateFuture(updated)
        }

        private fun browsableFolder(id: String, title: String): MediaItem =
            MediaItem.Builder()
                .setMediaId(id)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(title)
                        .setIsBrowsable(true)
                        .setIsPlayable(false)
                        .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS)
                        .build()
                )
                .build()
    }
}
