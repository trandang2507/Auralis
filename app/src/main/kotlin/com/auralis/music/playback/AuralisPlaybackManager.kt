package com.auralis.music.playback

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.auralis.music.data.local.AuralisDao
import com.auralis.music.data.local.PreferencesRepository
import com.auralis.music.data.local.TrackEntity
import com.auralis.music.data.model.AudioQualityPref
import com.auralis.music.data.model.EqPreset
import com.auralis.music.data.model.RepeatModeState
import com.auralis.music.data.model.Track
import com.auralis.music.data.model.TrackSource
import com.auralis.music.data.remote.YouTubeMusicClient
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class PlaybackUiState(
    val currentTrack: Track? = null,
    val queue: List<Track> = emptyList(),
    val currentIndex: Int = -1,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatModeState = RepeatModeState.OFF,
    val playbackSpeed: Float = 1.0f,
    val sleepTimerRemainingMs: Long? = null,
    val errorMessage: String? = null,
    val radioMode: RadioTunerMode = RadioTunerMode.BALANCED
)

class AuralisPlaybackManager(
    private val context: Context,
    private val dao: AuralisDao,
    private val ytClient: YouTubeMusicClient,
    private val preferences: PreferencesRepository? = null,
    private val onEvictTrackCache: (String) -> Unit = {}
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var positionJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var prefetchJob: Job? = null
    private var pendingQueueAction: (() -> Unit)? = null
    @Volatile private var currentTargetBitrateKbps: Int = AudioQualityPref.HIGH.targetBitrateKbps

    private val trackRegistry = LinkedHashMap<String, Track>()
    private val retryCountsByTrack = HashMap<String, Int>()
    private var radioJob: Job? = null
    private var radioRequestNonce: Long = 0L
    private var lastSessionSavedAtMs: Long = 0L
    private var sessionRestoreAttempted: Boolean = false
    @Volatile private var restoreLastSessionEnabled: Boolean = true
    @Volatile private var savedSessionTrackId: String = ""
    @Volatile private var savedSessionPosMs: Long = 0L

    // Real continuous listening accumulator (only counts genuine playback, never seek jumps or quick clicks)
    private var listenedTrack: Track? = null
    private var accumulatedListenMs: Long = 0L
    private var lastObservedPosMs: Long = -1L
    private var observedDurationMs: Long = 0L
    private var completedAwarded: Boolean = false

    companion object {
        private const val MAX_AUTO_RETRIES_PER_TRACK = 5
        private const val PREFETCH_NEXT_COUNT = 2
        private const val PREFETCH_PREV_COUNT = 1

        private val RECOVERABLE_ERROR_CODES = setOf(
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
        )
    }

    init {
        preferences?.let { repo ->
            scope.launch {
                repo.preferencesFlow.collect { prefs ->
                    currentTargetBitrateKbps = prefs.audioQuality.targetBitrateKbps
                    restoreLastSessionEnabled = prefs.restoreLastSession
                    savedSessionTrackId = prefs.lastSessionTrackId
                    savedSessionPosMs = prefs.lastSessionPositionMs
                    if (prefs.isLoaded && !sessionRestoreAttempted && controller != null) {
                        maybeRestoreLastSession(controller!!)
                    }
                }
            }
        }
    }

    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    fun connect() {
        if (controller != null || controllerFuture != null) return
        val sessionToken = SessionToken(context, ComponentName(context, AuralisMediaService::class.java))
        val future = MediaController.Builder(context, sessionToken).buildAsync()
        controllerFuture = future
        future.addListener({
            runCatching {
                val ctrl = future.get()
                controller = ctrl
                attachListener(ctrl)
                syncFromController(ctrl)
                startPositionTicker()
                pendingQueueAction?.invoke()
                pendingQueueAction = null
                if (!sessionRestoreAttempted && savedSessionTrackId.isNotBlank()) {
                    maybeRestoreLastSession(ctrl)
                }
            }
        }, MoreExecutors.directExecutor())
    }

    private fun maybeRestoreLastSession(ctrl: MediaController) {
        if (sessionRestoreAttempted) return
        sessionRestoreAttempted = true
        if (!restoreLastSessionEnabled || ctrl.mediaItemCount > 0 || pendingQueueAction != null) return
        val targetId = savedSessionTrackId.takeIf { it.isNotBlank() } ?: return
        val targetPos = savedSessionPosMs.coerceAtLeast(0L)
        scope.launch(Dispatchers.IO) {
            val savedTrack = dao.getTrackById(targetId)?.toModel()
                ?: dao.getHistorySnapshot().firstOrNull()?.toModel()
                ?: return@launch
            launch(Dispatchers.Main.immediate) {
                val activeCtrl = controller ?: return@launch
                if (activeCtrl.mediaItemCount > 0) return@launch
                trackRegistry[savedTrack.id] = savedTrack
                val item = AuralisMediaService.trackToMediaItem(savedTrack)
                activeCtrl.setMediaItems(listOf(item), 0, targetPos)
                activeCtrl.prepare()
                activeCtrl.pause()
                syncFromController(activeCtrl)
            }
        }
    }

    private fun persistPlaybackCheckpoint(trackId: String?, posMs: Long, force: Boolean = false) {
        val repo = preferences ?: return
        if (trackId.isNullOrBlank()) return
        val now = System.currentTimeMillis()
        if (!force && now - lastSessionSavedAtMs < 4_000L) return
        lastSessionSavedAtMs = now
        scope.launch(Dispatchers.IO) {
            repo.saveLastPlaybackSession(trackId, posMs.coerceAtLeast(0L))
        }
    }

    private fun attachListener(ctrl: MediaController) {
        ctrl.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    _state.value.currentTrack?.id?.let { retryCountsByTrack.remove(it) }
                } else {
                    persistPlaybackCheckpoint(
                        _state.value.currentTrack?.id,
                        ctrl.currentPosition,
                        force = true
                    )
                }
                syncFromController(ctrl)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                syncFromController(ctrl)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val naturalEnd = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO
                finalizeListenSession(reachedNaturalEnd = naturalEnd)
                syncFromController(ctrl)
                val st = _state.value
                st.currentTrack?.let { current ->
                    resetListenSession(current, st.durationMs)
                    touchTrackHistoryOnly(current)
                    persistPlaybackCheckpoint(current.id, 0L, force = true)
                }
                // Folia-style nearby queue prefetch (2 ahead, 1 behind) for instant next/prev
                scheduleNearbyPrefetch(st.queue, st.currentIndex)
                // Auto-extend with Smart Genre Radio + Truly Most-Listened when nearing end of queue
                val track = st.currentTrack
                if (track != null &&
                    st.currentIndex >= (st.queue.lastIndex - 1).coerceAtLeast(0) &&
                    st.queue.size < 30
                ) {
                    appendSmartRadio(track, expectedNonce = null)
                }
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                syncFromController(ctrl)
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                syncFromController(ctrl)
            }

            override fun onPlayerError(error: PlaybackException) {
                val failedTrack = _state.value.currentTrack
                val currentAttempts = failedTrack?.let { retryCountsByTrack[it.id] ?: 0 } ?: MAX_AUTO_RETRIES_PER_TRACK
                if (error.errorCode in RECOVERABLE_ERROR_CODES &&
                    failedTrack != null &&
                    failedTrack.source == TrackSource.YOUTUBE &&
                    currentAttempts < MAX_AUTO_RETRIES_PER_TRACK
                ) {
                    val resumePos = ctrl.currentPosition.coerceAtLeast(0L)
                    retryCountsByTrack[failedTrack.id] = currentAttempts + 1
                    _state.update { it.copy(isBuffering = true, errorMessage = null) }
                    scope.launch(Dispatchers.IO) {
                        // Exclude failing client, clear stale/corrupt disk cache bytes, and switch cleanly to next healthy client
                        ytClient.reportPlaybackFailure(failedTrack.id)
                        onEvictTrackCache(failedTrack.id)
                        // Pre-resolve the fresh backup client before waking ExoPlayer so prepare() is instant
                        ytClient.resolveAudioStream(
                            videoId = failedTrack.id,
                            targetBitrateKbps = currentTargetBitrateKbps,
                            forceProbe = true
                        )
                        launch(Dispatchers.Main.immediate) {
                            if (ctrl.currentMediaItem?.mediaId == failedTrack.id) {
                                if (resumePos > 1500L) ctrl.seekTo(resumePos)
                                ctrl.prepare()
                                ctrl.play()
                            }
                        }
                    }
                    return
                }

                val friendlyMsg = when (error.errorCode) {
                    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
                        "Mạng không ổn định hoặc hết thời gian kết nối. Hãy thử lại."
                    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ->
                        "Nguồn phát tạm từ chối bài này. Chạm bài khác hoặc thử lại sau."
                    else ->
                        "Không thể phát bài này sau nhiều lần tự động chuyển nguồn. Chạm bài khác hoặc thử lại."
                }
                _state.update {
                    it.copy(
                        isBuffering = false,
                        isPlaying = false,
                        errorMessage = friendlyMsg
                    )
                }
            }
        })
    }

    private fun startPositionTicker() {
        positionJob?.cancel()
        positionJob = scope.launch {
            while (isActive) {
                val ctrl = controller
                if (ctrl != null) {
                    val pos = ctrl.currentPosition.coerceAtLeast(0L)
                    val dur = ctrl.duration.takeIf { it > 0L }
                        ?: _state.value.currentTrack?.durationMs
                        ?: 0L
                    val activeTrack = _state.value.currentTrack
                    if (activeTrack != null) {
                        trackListenTick(activeTrack, ctrl.isPlaying, pos, dur)
                        if (ctrl.isPlaying) {
                            persistPlaybackCheckpoint(activeTrack.id, pos, force = false)
                        }
                    }
                    _state.update {
                        if (it.positionMs != pos || it.durationMs != dur) {
                            it.copy(positionMs = pos, durationMs = dur)
                        } else it
                    }
                }
                delay(200L)
            }
        }
    }

    private fun resetListenSession(track: Track?, durationMs: Long = 0L) {
        listenedTrack = track
        accumulatedListenMs = 0L
        lastObservedPosMs = -1L
        observedDurationMs = durationMs.coerceAtLeast(track?.durationMs ?: 0L)
        completedAwarded = false
    }

    private fun trackListenTick(track: Track, isPlaying: Boolean, posMs: Long, durMs: Long) {
        if (listenedTrack?.id != track.id) {
            resetListenSession(track, durMs)
        }
        if (durMs > 0L) observedDurationMs = durMs
        if (!isPlaying) {
            lastObservedPosMs = -1L
            return
        }
        if (lastObservedPosMs >= 0L) {
            val delta = posMs - lastObservedPosMs
            if (delta in 1L..1_500L) {
                accumulatedListenMs += delta
            } else if (delta < -10_000L && completedAwarded && posMs < 5_000L) {
                // Replayed from start after finishing -> allow counting next genuine listen
                accumulatedListenMs = 0L
                completedAwarded = false
            }
        }
        lastObservedPosMs = posMs

        if (!completedAwarded && SmartRecommendationEngine.shouldCountCompletedListen(
                accumulatedMs = accumulatedListenMs,
                durationMs = observedDurationMs,
                reachedNaturalEnd = false
            )
        ) {
            completedAwarded = true
            val awardedMs = accumulatedListenMs
            persistCompletedListen(track, awardedMs)
        }
    }

    private fun finalizeListenSession(reachedNaturalEnd: Boolean) {
        val tr = listenedTrack ?: return
        val acc = accumulatedListenMs
        val dur = observedDurationMs.coerceAtLeast(tr.durationMs)
        if (!completedAwarded) {
            if (SmartRecommendationEngine.shouldCountCompletedListen(acc, dur, reachedNaturalEnd)) {
                completedAwarded = true
                persistCompletedListen(tr, acc)
            } else if (acc >= 1_000L) {
                val quickSkip = SmartRecommendationEngine.isQuickSkip(acc, dur, reachedNaturalEnd)
                val addMs = if (acc >= 5_000L) acc else 0L
                if (quickSkip || addMs > 0L) {
                    scope.launch(Dispatchers.IO) {
                        ensureTrackRowExists(tr)
                        dao.recordPartialListen(tr.id, addMs, if (quickSkip) 1 else 0)
                    }
                }
            }
        }
        resetListenSession(null, 0L)
    }

    private suspend fun ensureTrackRowExists(track: Track) {
        val existing = dao.getTrackById(track.id)
        if (existing == null) {
            dao.upsertTrack(
                TrackEntity.fromModel(
                    track.copy(
                        playCount = 0,
                        lastPlayedAt = System.currentTimeMillis()
                    )
                )
            )
        }
    }

    private fun touchTrackHistoryOnly(track: Track) {
        scope.launch(Dispatchers.IO) {
            val existing = dao.getTrackById(track.id)
            dao.upsertTrack(
                TrackEntity.fromModel(
                    track.copy(
                        isFavorite = existing?.isFavorite ?: track.isFavorite,
                        localDownloadPath = existing?.localDownloadPath ?: track.localDownloadPath,
                        playCount = existing?.playCount ?: 0,
                        totalListenMs = existing?.totalListenMs ?: 0L,
                        quickSkipCount = existing?.quickSkipCount ?: 0,
                        lastPlayedAt = System.currentTimeMillis()
                    )
                )
            )
        }
    }

    private fun persistCompletedListen(track: Track, listenedMs: Long) {
        scope.launch(Dispatchers.IO) {
            ensureTrackRowExists(track)
            dao.recordCompletedListen(track.id, listenedMs.coerceAtLeast(0L), System.currentTimeMillis())
        }
    }

    private fun syncFromController(ctrl: MediaController) {
        val count = ctrl.mediaItemCount
        val queue = (0 until count).map { idx ->
            mediaItemToTrack(ctrl.getMediaItemAt(idx))
        }
        val currentIdx = ctrl.currentMediaItemIndex.takeIf { it in queue.indices } ?: -1
        val current = queue.getOrNull(currentIdx)
        val repeat = when (ctrl.repeatMode) {
            Player.REPEAT_MODE_ONE -> RepeatModeState.ONE
            Player.REPEAT_MODE_ALL -> RepeatModeState.ALL
            else -> RepeatModeState.OFF
        }
        _state.update {
            it.copy(
                currentTrack = current,
                queue = queue,
                currentIndex = currentIdx,
                isPlaying = ctrl.isPlaying,
                isBuffering = ctrl.playbackState == Player.STATE_BUFFERING,
                positionMs = ctrl.currentPosition.coerceAtLeast(0L),
                durationMs = ctrl.duration.takeIf { d -> d > 0L } ?: current?.durationMs ?: 0L,
                shuffleEnabled = ctrl.shuffleModeEnabled,
                repeatMode = repeat,
                playbackSpeed = ctrl.playbackParameters.speed,
                errorMessage = if (ctrl.isPlaying) null else it.errorMessage
            )
        }
    }

    private fun mediaItemToTrack(item: MediaItem): Track {
        trackRegistry[item.mediaId]?.let { return it }
        val meta = item.mediaMetadata
        val extras = meta.extras
        val source = extras?.getString(AuralisMediaService.EXTRA_TRACK_SOURCE)
            ?.let { runCatching { TrackSource.valueOf(it) }.getOrNull() }
            ?: TrackSource.YOUTUBE
        return Track(
            id = item.mediaId,
            title = meta.title?.toString().orEmpty().ifBlank { "Đang phát" },
            artist = meta.artist?.toString().orEmpty(),
            album = meta.albumTitle?.toString().orEmpty(),
            durationMs = extras?.getLong(AuralisMediaService.EXTRA_TRACK_DURATION) ?: 0L,
            artworkUrl = meta.artworkUri?.toString(),
            source = source,
            mediaUri = item.localConfiguration?.uri?.toString().orEmpty()
        )
    }

    /**
     * Plays a single chosen track immediately (e.g. from Search / Home / History)
     * and fills Up Next with a Smart Genre Radio + Truly Most-Listened blend
     * instead of dumping raw keyword-matched search results into the queue.
     */
    fun playTrackWithSmartRadio(track: Track) {
        finalizeListenSession(reachedNaturalEnd = false)
        val nonce = ++radioRequestNonce
        radioJob?.cancel()
        trackRegistry[track.id] = track
        touchTrackHistoryOnly(track)

        val action = {
            val ctrl = controller
            if (ctrl != null) {
                retryCountsByTrack.remove(track.id)
                val item = AuralisMediaService.trackToMediaItem(track)
                ctrl.setMediaItems(listOf(item), 0, 0L)
                ctrl.prepare()
                ctrl.play()
                resetListenSession(track, track.durationMs)
                _state.update { it.copy(errorMessage = null, isBuffering = true) }
                appendSmartRadio(track, expectedNonce = nonce)
            }
        }

        if (controller != null) {
            action()
        } else {
            pendingQueueAction = action
            connect()
        }
    }

    fun playTracks(tracks: List<Track>, startIndex: Int = 0) {
        if (tracks.isEmpty()) return
        finalizeListenSession(reachedNaturalEnd = false)
        val nonce = ++radioRequestNonce
        radioJob?.cancel()
        val safeIdx = startIndex.coerceIn(0, tracks.lastIndex)
        tracks.forEach { trackRegistry[it.id] = it }

        // Save active track metadata into Room DB WITHOUT falsely inflating playCount on click
        touchTrackHistoryOnly(tracks[safeIdx])

        val action = {
            val ctrl = controller
            if (ctrl != null) {
                retryCountsByTrack.remove(tracks[safeIdx].id)
                val items = tracks.map { AuralisMediaService.trackToMediaItem(it) }
                ctrl.setMediaItems(items, safeIdx, 0L)
                ctrl.prepare()
                ctrl.play()
                resetListenSession(tracks[safeIdx], tracks[safeIdx].durationMs)
                _state.update { it.copy(errorMessage = null, isBuffering = true) }
                scheduleNearbyPrefetch(tracks, safeIdx)
                // Pre-populate Smart Radio suggestions when playing a single track
                if (tracks.size == 1) {
                    appendSmartRadio(tracks.first(), expectedNonce = nonce)
                }
            }
        }

        if (controller != null) {
            action()
        } else {
            pendingQueueAction = action
            connect()
        }
    }

    fun addToQueueNext(track: Track) {
        trackRegistry[track.id] = track
        val ctrl = controller ?: return
        val insertIdx = (ctrl.currentMediaItemIndex + 1).coerceIn(0, ctrl.mediaItemCount)
        ctrl.addMediaItem(insertIdx, AuralisMediaService.trackToMediaItem(track))
        syncFromController(ctrl)
    }

    fun removeFromQueue(index: Int) {
        val ctrl = controller ?: return
        if (index in 0 until ctrl.mediaItemCount && index != ctrl.currentMediaItemIndex) {
            ctrl.removeMediaItem(index)
            syncFromController(ctrl)
        }
    }

    fun jumpToQueueIndex(index: Int) {
        val ctrl = controller ?: return
        if (index in 0 until ctrl.mediaItemCount) {
            ctrl.seekToDefaultPosition(index)
            ctrl.play()
        }
    }

    fun togglePlayPause() {
        val ctrl = controller ?: return
        if (ctrl.isPlaying) ctrl.pause() else ctrl.play()
    }

    fun pausePlayback() {
        val ctrl = controller ?: return
        if (ctrl.isPlaying) ctrl.pause()
    }

    fun skipNext() {
        val ctrl = controller ?: return
        if (ctrl.hasNextMediaItem()) ctrl.seekToNextMediaItem()
    }

    fun skipPrevious() {
        val ctrl = controller ?: return
        if (ctrl.currentPosition > 3500L) {
            ctrl.seekTo(0L)
        } else if (ctrl.hasPreviousMediaItem()) {
            ctrl.seekToPreviousMediaItem()
        } else {
            ctrl.seekTo(0L)
        }
    }

    fun seekTo(positionMs: Long) {
        val clamped = positionMs.coerceAtLeast(0L)
        controller?.seekTo(clamped)
        _state.update { it.copy(positionMs = clamped) }
        persistPlaybackCheckpoint(_state.value.currentTrack?.id, clamped, force = true)
    }

    fun toggleShuffle() {
        val ctrl = controller ?: return
        ctrl.shuffleModeEnabled = !ctrl.shuffleModeEnabled
    }

    fun cycleRepeatMode() {
        val ctrl = controller ?: return
        ctrl.repeatMode = when (ctrl.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 2.0f)
        controller?.setPlaybackSpeed(clamped)
        _state.update { it.copy(playbackSpeed = clamped) }
    }

    fun applyEqualizerPreset(preset: EqPreset) {
        val ctrl = controller ?: return
        val args = Bundle().apply { putString(AuralisMediaService.ARG_EQ_PRESET, preset.name) }
        ctrl.sendCustomCommand(SessionCommand(AuralisMediaService.CMD_SET_EQ, Bundle.EMPTY), args)
    }

    fun applyCustomEqBands(enabled: Boolean, bandsDb: List<Float>) {
        val ctrl = controller ?: return
        val args = Bundle().apply {
            putBoolean(AuralisMediaService.ARG_EQ_ENABLED, enabled)
            putFloatArray(AuralisMediaService.ARG_EQ_BANDS, FloatArray(6) { idx -> bandsDb.getOrElse(idx) { 0f } })
        }
        ctrl.sendCustomCommand(SessionCommand(AuralisMediaService.CMD_SET_EQ_BANDS, Bundle.EMPTY), args)
    }

    fun applyLoudnessNormalization(enabled: Boolean) {
        val ctrl = controller ?: return
        val args = Bundle().apply { putBoolean(AuralisMediaService.ARG_LOUDNESS_ENABLED, enabled) }
        ctrl.sendCustomCommand(SessionCommand(AuralisMediaService.CMD_SET_LOUDNESS, Bundle.EMPTY), args)
    }

    fun applyBassBoost(strength: Int) {
        val ctrl = controller ?: return
        val args = Bundle().apply { putInt(AuralisMediaService.ARG_BASS_STRENGTH, strength.coerceIn(0, 1000)) }
        ctrl.sendCustomCommand(SessionCommand(AuralisMediaService.CMD_SET_BASS, Bundle.EMPTY), args)
    }

    fun setSleepTimerMinutes(minutes: Int?) {
        sleepTimerJob?.cancel()
        if (minutes == null || minutes <= 0) {
            _state.update { it.copy(sleepTimerRemainingMs = null) }
            return
        }
        val endTime = System.currentTimeMillis() + minutes * 60_000L
        sleepTimerJob = scope.launch {
            while (isActive) {
                val remaining = endTime - System.currentTimeMillis()
                if (remaining <= 0L) {
                    controller?.pause()
                    _state.update { it.copy(sleepTimerRemainingMs = null) }
                    break
                }
                _state.update { it.copy(sleepTimerRemainingMs = remaining) }
                delay(1000L)
            }
        }
    }

    fun clearError() {
        _state.update { it.copy(errorMessage = null) }
    }

    fun setRadioTunerMode(mode: RadioTunerMode) {
        if (_state.value.radioMode == mode) return
        _state.update { it.copy(radioMode = mode) }
        val current = _state.value.currentTrack ?: return
        val nonce = ++radioRequestNonce
        appendSmartRadio(current, expectedNonce = nonce, mode = mode, replaceUpcoming = true)
    }

    private fun scheduleNearbyPrefetch(queue: List<Track>, currentIndex: Int) {
        if (queue.isEmpty() || currentIndex !in queue.indices) return
        prefetchJob?.cancel()
        val targets = buildList {
            for (step in 1..PREFETCH_NEXT_COUNT) {
                queue.getOrNull(currentIndex + step)?.let { add(it) }
            }
            for (step in 1..PREFETCH_PREV_COUNT) {
                queue.getOrNull(currentIndex - step)?.let { add(it) }
            }
        }.filter { it.source == TrackSource.YOUTUBE && it.localDownloadPath.isNullOrBlank() }
            .distinctBy { it.id }

        if (targets.isEmpty()) return
        prefetchJob = scope.launch(Dispatchers.IO) {
            // Brief yield so the currently tapped track wins full network priority first
            delay(450L)
            val kbps = currentTargetBitrateKbps
            for (t in targets) {
                if (!isActive) break
                ytClient.prefetchStream(t.id, kbps)
            }
        }
    }

    private fun appendSmartRadio(
        seedTrack: Track,
        expectedNonce: Long?,
        mode: RadioTunerMode = _state.value.radioMode,
        replaceUpcoming: Boolean = false
    ) {
        radioJob?.cancel()
        radioJob = scope.launch(Dispatchers.IO) {
            var seedVideoId = if (seedTrack.source == TrackSource.YOUTUBE && seedTrack.id.length == 11) {
                seedTrack.id
            } else null

            if (seedVideoId == null && seedTrack.title.isNotBlank()) {
                val query = "${seedTrack.artist} ${seedTrack.title}".trim()
                val hit = runCatching { ytClient.searchSongs(query, limit = 3).firstOrNull() }.getOrNull()
                if (hit != null && hit.id.length == 11) seedVideoId = hit.id
            }

            var automixTracks = emptyList<Track>()
            var relatedTabTracks = emptyList<Track>()
            if (seedVideoId != null) {
                val baseBundle = runCatching {
                    ytClient.getSmartRadioBundle(seedVideoId, limit = 24, includeRelatedTab = true)
                }.getOrNull()
                if (baseBundle != null) {
                    automixTracks = baseBundle.automixTracks
                    relatedTabTracks = baseBundle.relatedTabTracks

                    if ((mode == RadioTunerMode.DISCOVER || mode == RadioTunerMode.POPULAR) && baseBundle.tunerChips.isNotEmpty()) {
                        val matcher = if (mode == RadioTunerMode.DISCOVER) {
                            Regex("khám phá|discover|ít phổ biến|deep", RegexOption.IGNORE_CASE)
                        } else {
                            Regex("đình đám|popular|quen", RegexOption.IGNORE_CASE)
                        }
                        val chip = baseBundle.tunerChips.firstOrNull { matcher.containsMatchIn(it.label) }
                        if (chip != null) {
                            val tuned = runCatching {
                                ytClient.getSmartRadioBundle(
                                    videoId = seedVideoId,
                                    limit = 24,
                                    includeRelatedTab = false,
                                    chipParams = chip.params
                                )
                            }.getOrNull()
                            if (tuned != null && tuned.automixTracks.size >= 4) {
                                automixTracks = tuned.automixTracks
                            }
                        }
                    }
                }
            }

            val frequent = runCatching {
                dao.getFrequentlyCompletedSnapshot().map { it.toModel() }
            }.getOrDefault(emptyList())
            val favorites = runCatching {
                dao.getFavoritesSnapshot().map { it.toModel() }
            }.getOrDefault(emptyList())
            val history = runCatching {
                dao.getHistorySnapshot().map { it.toModel() }
            }.getOrDefault(emptyList())
            val heavilySkipped = runCatching {
                dao.getHeavilySkippedIdsSnapshot().toSet()
            }.getOrDefault(emptySet())
            val recentIds = history.take(6).map { it.id }

            launch(Dispatchers.Main.immediate) {
                if (expectedNonce != null && expectedNonce != radioRequestNonce) return@launch
                val ctrl = controller ?: return@launch
                val curIdx = ctrl.currentMediaItemIndex.coerceAtLeast(0)
                val existingIds = if (replaceUpcoming) {
                    (0..curIdx.coerceAtMost((ctrl.mediaItemCount - 1).coerceAtLeast(0)))
                        .mapNotNull { i -> if (i < ctrl.mediaItemCount) ctrl.getMediaItemAt(i).mediaId else null }
                        .toSet()
                } else {
                    (0 until ctrl.mediaItemCount).map { ctrl.getMediaItemAt(it).mediaId }.toSet()
                }
                val blended = SmartRecommendationEngine.buildSmartUpNextQueue(
                    seedTrack = seedTrack,
                    relatedTracks = automixTracks,
                    relatedTabTracks = relatedTabTracks,
                    frequentTracks = frequent,
                    favorites = favorites,
                    history = history,
                    existingIds = existingIds,
                    recentIds = recentIds,
                    heavilySkippedIds = heavilySkipped,
                    mode = mode,
                    limit = 16
                )
                blended.forEach { trackRegistry[it.id] = it }
                if (blended.isNotEmpty()) {
                    if (replaceUpcoming && ctrl.mediaItemCount > curIdx + 1) {
                        ctrl.removeMediaItems(curIdx + 1, ctrl.mediaItemCount)
                    }
                    ctrl.addMediaItems(blended.map { AuralisMediaService.trackToMediaItem(it) })
                    syncFromController(ctrl)
                    val st = _state.value
                    scheduleNearbyPrefetch(st.queue, st.currentIndex)
                }
            }
        }
    }
}
