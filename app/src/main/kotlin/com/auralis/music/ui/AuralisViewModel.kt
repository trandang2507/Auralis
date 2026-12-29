package com.auralis.music.ui

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.auralis.music.AuralisContainer
import com.auralis.music.update.AppUpdateUiState
import com.auralis.music.data.local.PlaylistEntity
import com.auralis.music.data.local.PlaylistTrackEntity
import com.auralis.music.data.local.TrackEntity
import com.auralis.music.data.local.UserPreferences
import com.auralis.music.data.model.AudioQualityPref
import com.auralis.music.data.model.BlurStyle
import com.auralis.music.data.model.EqPreset
import com.auralis.music.data.model.HomeSection
import com.auralis.music.data.model.LyricStyle
import com.auralis.music.data.model.LyricsResult
import com.auralis.music.data.model.PlaylistSummary
import com.auralis.music.data.model.ThemeMode
import com.auralis.music.data.model.Track
import com.auralis.music.data.remote.AnimatedBannerMedia
import com.auralis.music.data.remote.AuralisConnectClient
import com.auralis.music.data.remote.ImportDestination
import com.auralis.music.data.remote.ImportPlatform
import com.auralis.music.data.remote.ImportProgressState
import com.auralis.music.data.remote.MoodGenreGroup
import com.auralis.music.data.remote.MoodGenreItem
import com.auralis.music.data.remote.SearchSuggestionsResult
import com.auralis.music.data.remote.YouTubeMusicClient
import com.auralis.music.playback.PlaybackUiState
import com.auralis.music.playback.RadioTunerMode
import com.auralis.music.playback.SmartRecommendationEngine
import com.auralis.music.playback.UserTasteVector
import com.auralis.music.ui.components.ConnectRemoteUiState
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

enum class MainTab(val labelVi: String) {
    HOME("Khám phá"),
    SEARCH("Tìm kiếm"),
    LIBRARY("Thư viện"),
    SETTINGS("Auralis")
}

data class MoodFilter(val id: String, val label: String, val query: String?)

val DefaultMoodFilters = listOf(
    MoodFilter("all", "Tất cả", null),
    MoodFilter("new_releases", "Nhạc mới", "__NEW_RELEASES__"),
    MoodFilter("vpop", "V-Pop", "V-Pop hit mới nhất"),
    MoodFilter("lofi", "Lo-Fi Chill", "Lofi chill relax beats"),
    MoodFilter("ballad", "Ballad", "Nhạc ballad nhẹ nhàng sâu lắng"),
    MoodFilter("usuk", "US-UK", "Top US UK pop songs official"),
    MoodFilter("kpop", "K-Pop", "K-Pop trending songs"),
    MoodFilter("edm", "EDM", "Electronic dance music hits")
)

class AuralisViewModel(private val container: AuralisContainer) : ViewModel() {

    val playbackState: StateFlow<PlaybackUiState> = container.playbackManager.state
    val activeDownloads: StateFlow<Map<String, Float>> = container.downloadManager.activeDownloads
    val updateState: StateFlow<AppUpdateUiState> = container.updateManager.state

    val preferences: StateFlow<UserPreferences> = container.preferences.preferencesFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, UserPreferences())

    val favorites: StateFlow<List<Track>> = container.database.dao().observeFavorites()
        .map { list -> list.map { it.toModel() } }
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val history: StateFlow<List<Track>> = container.database.dao().observeHistory()
        .map { list -> list.map { it.toModel() } }
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val mostListened: StateFlow<List<Track>> = container.database.dao().observeMostListened()
        .map { list -> list.map { it.toModel() } }
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val downloads: StateFlow<List<Track>> = container.database.dao().observeDownloads()
        .map { list -> list.map { it.toModel() } }
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val playlists: StateFlow<List<PlaylistSummary>> = container.database.dao().observePlaylistSummaries()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    private val _selectedTab = MutableStateFlow(MainTab.HOME)
    val selectedTab: StateFlow<MainTab> = _selectedTab.asStateFlow()

    private val _isPlayerExpanded = MutableStateFlow(false)
    val isPlayerExpanded: StateFlow<Boolean> = _isPlayerExpanded.asStateFlow()

    private val _homeSections = MutableStateFlow<List<HomeSection>>(emptyList())
    val homeSections: StateFlow<List<HomeSection>> = _homeSections.asStateFlow()

    private val _isHomeLoading = MutableStateFlow(true)
    val isHomeLoading: StateFlow<Boolean> = _isHomeLoading.asStateFlow()

    private val _selectedMood = MutableStateFlow(DefaultMoodFilters.first())
    val selectedMood: StateFlow<MoodFilter> = _selectedMood.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _searchResults = MutableStateFlow<List<Track>>(emptyList())
    val searchResults: StateFlow<List<Track>> = _searchResults.asStateFlow()

    private val _searchSuggestions = MutableStateFlow(SearchSuggestionsResult())
    val searchSuggestions: StateFlow<SearchSuggestionsResult> = _searchSuggestions.asStateFlow()

    private val _isSearchSubmitted = MutableStateFlow(false)
    val isSearchSubmitted: StateFlow<Boolean> = _isSearchSubmitted.asStateFlow()

    private val _moodGenreGroups = MutableStateFlow<List<MoodGenreGroup>>(emptyList())
    val moodGenreGroups: StateFlow<List<MoodGenreGroup>> = _moodGenreGroups.asStateFlow()

    private val _isSearching = MutableStateFlow(false)
    val isSearching: StateFlow<Boolean> = _isSearching.asStateFlow()

    private val _localTracks = MutableStateFlow<List<Track>>(emptyList())
    val localTracks: StateFlow<List<Track>> = _localTracks.asStateFlow()

    private val _isScanningLocal = MutableStateFlow(false)
    val isScanningLocal: StateFlow<Boolean> = _isScanningLocal.asStateFlow()

    private val _lyricsState = MutableStateFlow(LyricsResult())
    val lyricsState: StateFlow<LyricsResult> = _lyricsState.asStateFlow()

    private val _isLoadingLyrics = MutableStateFlow(false)
    val isLoadingLyrics: StateFlow<Boolean> = _isLoadingLyrics.asStateFlow()

    private val _animatedBanner = MutableStateFlow<AnimatedBannerMedia?>(null)
    val animatedBanner: StateFlow<AnimatedBannerMedia?> = _animatedBanner.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private val _importState = MutableStateFlow(ImportProgressState())
    val importState: StateFlow<ImportProgressState> = _importState.asStateFlow()

    private val _connectState = MutableStateFlow(ConnectRemoteUiState())
    val connectState: StateFlow<ConnectRemoteUiState> = _connectState.asStateFlow()

    private var homeJob: Job? = null
    private var importJob: Job? = null
    private var searchJob: Job? = null
    private var suggestJob: Job? = null
    private var searchPrefetchJob: Job? = null
    private var connectPollJob: Job? = null

    private val homeCacheJson = Json { ignoreUnknownKeys = true; isLenient = true }
    private val homeCacheFile: File by lazy { File(container.appContext.cacheDir, "home_cache_v1.json") }

    init {
        container.playbackManager.connect()
        loadHomeFeed()
        loadMoodsAndGenres()
        scanLocalMusic()
        observeCurrentTrackForLyrics()
        observeCurrentTrackForAnimatedBanner()
        container.updateManager.checkForUpdate(manual = false)
    }

    fun loadMoodsAndGenres() {
        viewModelScope.launch {
            val groups = runCatching { container.ytClient.getMoodsAndGenres() }.getOrDefault(emptyList())
            if (groups.isNotEmpty()) {
                _moodGenreGroups.value = groups
            }
        }
    }

    private fun observeCurrentTrackForLyrics() {
        viewModelScope.launch {
            var fetchedTrackId = ""
            var fetchedDurSec = -1L
            playbackState
                .distinctUntilChangedBy { st ->
                    val id = st.currentTrack?.id.orEmpty()
                    val effectiveDurSec = (st.durationMs.takeIf { it > 5_000L } ?: st.currentTrack?.durationMs ?: 0L) / 1000L
                    // Re-trigger ONLY on track switch OR when real player duration arrives (>5s delta from initial metadata!)
                    val durBucket = if (id == fetchedTrackId && fetchedDurSec >= 0L && kotlin.math.abs(effectiveDurSec - fetchedDurSec) < 5L) {
                        fetchedDurSec
                    } else {
                        effectiveDurSec
                    }
                    "$id|$durBucket"
                }
                .collect { st ->
                    val track = st.currentTrack
                    if (track == null) {
                        fetchedTrackId = ""
                        fetchedDurSec = -1L
                        _lyricsState.value = LyricsResult()
                        return@collect
                    }
                    val effectiveDurMs = st.durationMs.takeIf { it > 5_000L } ?: track.durationMs
                    val isNewTrack = track.id != fetchedTrackId
                    fetchedTrackId = track.id
                    fetchedDurSec = effectiveDurMs / 1000L
                    if (isNewTrack) _isLoadingLyrics.value = true
                    val res = runCatching {
                        container.lrcLibClient.fetchLyrics(
                            title = track.title,
                            artist = track.artist,
                            durationMs = effectiveDurMs,
                            videoId = track.id
                        )
                    }.getOrDefault(LyricsResult())
                    if (playbackState.value.currentTrack?.id == track.id) {
                        if (isNewTrack || res.hasSynced || !_lyricsState.value.hasSynced) {
                            _lyricsState.value = res
                        }
                        _isLoadingLyrics.value = false
                    }
                }
        }
    }

    private fun observeCurrentTrackForAnimatedBanner() {
        viewModelScope.launch {
            playbackState
                .distinctUntilChangedBy { it.currentTrack?.id }
                .collect { st ->
                    val track = st.currentTrack
                    if (track == null) {
                        _animatedBanner.value = null
                        return@collect
                    }
                    _animatedBanner.value = null
                    if (preferences.value.dataSaverEnabled) return@collect
                    val media = runCatching {
                        container.animatedBannerResolver.resolveForTrack(track)
                    }.getOrNull()
                    if (playbackState.value.currentTrack?.id == track.id) {
                        _animatedBanner.value = media
                    }
                }
        }
    }

    suspend fun resolveAnimatedBannerForHero(track: Track): AnimatedBannerMedia? {
        if (preferences.value.dataSaverEnabled) return null
        return runCatching { container.animatedBannerResolver.resolveForTrack(track) }.getOrNull()
    }

    fun selectTab(tab: MainTab) {
        _selectedTab.value = tab
    }

    fun setPlayerExpanded(expanded: Boolean) {
        _isPlayerExpanded.value = expanded
    }

    private suspend fun readCachedHomeSections(): List<HomeSection> = withContext(Dispatchers.IO) {
        runCatching {
            if (!homeCacheFile.exists()) return@runCatching emptyList()
            val raw = homeCacheFile.readText(Charsets.UTF_8)
            if (raw.isBlank()) return@runCatching emptyList()
            homeCacheJson.decodeFromString(ListSerializer(HomeSection.serializer()), raw)
                .filter { it.tracks.isNotEmpty() }
        }.getOrDefault(emptyList())
    }

    private suspend fun writeCachedHomeSections(sections: List<HomeSection>) = withContext(Dispatchers.IO) {
        if (sections.isEmpty()) return@withContext
        runCatching {
            val encoded = homeCacheJson.encodeToString(
                ListSerializer(HomeSection.serializer()),
                sections.take(8)
            )
            val tmp = File(homeCacheFile.parentFile, "${homeCacheFile.name}.tmp")
            tmp.writeText(encoded, Charsets.UTF_8)
            tmp.renameTo(homeCacheFile)
        }
    }

    fun loadHomeFeed(forceMood: MoodFilter? = null) {
        val mood = forceMood ?: _selectedMood.value
        _selectedMood.value = mood
        homeJob?.cancel()
        homeJob = viewModelScope.launch {
            var hadInstantCache = false
            if (mood.query == null && _homeSections.value.isEmpty()) {
                val cached = readCachedHomeSections()
                if (cached.isNotEmpty()) {
                    _homeSections.value = cached
                    _isHomeLoading.value = false
                    hadInstantCache = true
                }
            } else if (mood.query == null && _homeSections.value.isNotEmpty()) {
                hadInstantCache = true
            }

            if (!hadInstantCache) {
                _isHomeLoading.value = true
            }

            val sections = runCatching {
                when (mood.query) {
                    "__NEW_RELEASES__" -> container.ytClient.getNewReleases().sections
                    null -> buildPersonalizedHomeFeed()
                    else -> {
                        val tracks = container.ytClient.searchSongsFast(mood.query, limit = 20)
                        if (tracks.isNotEmpty()) {
                            listOf(
                                HomeSection(
                                    id = "mood_${mood.id}",
                                    title = "Tuyển chọn ${mood.label}",
                                    subtitle = "Gợi ý theo tâm trạng của bạn",
                                    tracks = tracks
                                )
                            )
                        } else emptyList()
                    }
                }
            }.getOrDefault(emptyList())

            if (sections.isNotEmpty()) {
                _homeSections.value = sections
                if (mood.query == null) {
                    writeCachedHomeSections(sections)
                }
            } else if (!hadInstantCache) {
                _homeSections.value = emptyList()
            }
            _isHomeLoading.value = false
        }
    }

    private suspend fun buildPersonalizedHomeFeed(): List<HomeSection> = withContext(Dispatchers.IO) {
        // Warm visitorData ONCE up front so all parallel branches share one session
        runCatching { container.ytClient.warmSession() }

        val dao = container.database.dao()
        val frequent = runCatching { dao.getFrequentlyCompletedSnapshot().map { it.toModel() } }.getOrDefault(emptyList())
        val favs = runCatching { dao.getFavoritesSnapshot().map { it.toModel() } }.getOrDefault(emptyList())
        val hist = runCatching { dao.getHistorySnapshot().map { it.toModel() } }.getOrDefault(emptyList())
        val heavilySkipped = runCatching { dao.getHeavilySkippedIdsSnapshot().toSet() }.getOrDefault(emptySet())

        val taste = SmartRecommendationEngine.selectTasteSeeds(
            frequentTracks = frequent,
            favorites = favs,
            history = hist,
            heavilySkippedIds = heavilySkipped,
            maxSeeds = 4
        )
        val seedIds = LinkedHashSet<String>().apply {
            taste.seeds.forEach { add(it.id) }
            taste.topArtist?.seed?.id?.let { add(it) }
        }.toList()

        coroutineScope {
            val generalDef = async { runCatching { container.ytClient.getHomeFeed() }.getOrDefault(emptyList()) }
            val newRelDef = async { runCatching { container.ytClient.getNewReleases() }.getOrNull() }
            val radioDefs = seedIds.mapIndexed { idx, sid ->
                async {
                    sid to runCatching {
                        container.ytClient.getSmartRadioBundle(sid, limit = 18, includeRelatedTab = idx < 2)
                    }.getOrNull()
                }
            }

            val bundles = radioDefs.map { it.await() }
            val radioBySeedId = LinkedHashMap<String, List<Track>>()
            val relatedBySeedId = LinkedHashMap<String, List<Track>>()
            for ((sid, bundle) in bundles) {
                radioBySeedId[sid] = bundle?.automixTracks.orEmpty()
                if (!bundle?.relatedTabTracks.isNullOrEmpty()) {
                    relatedBySeedId[sid] = bundle!!.relatedTabTracks
                }
            }
            val newRelTracks = withTimeoutOrNull(3_500L) { newRelDef.await() }?.combinedTracks.orEmpty()
            SmartRecommendationEngine.buildPersonalizedHomeShelves(
                seeds = taste.seeds,
                topArtist = taste.topArtist,
                radioBySeedId = radioBySeedId,
                relatedBySeedId = relatedBySeedId,
                frequentTracks = taste.frequentTracks,
                favorites = taste.cleanFavorites,
                history = hist,
                newReleaseTracks = newRelTracks,
                generalHomeSections = generalDef.await(),
                heavilySkippedIds = taste.heavilySkippedIds,
                tasteVector = taste.tasteVector
            )
        }
    }

    private suspend fun buildCurrentTasteVector(): UserTasteVector = withContext(Dispatchers.IO) {
        val dao = container.database.dao()
        val frequent = runCatching { dao.getFrequentlyCompletedSnapshot().map { it.toModel() } }.getOrDefault(emptyList())
        val favs = runCatching { dao.getFavoritesSnapshot().map { it.toModel() } }.getOrDefault(emptyList())
        val hist = runCatching { dao.getHistorySnapshot().map { it.toModel() } }.getOrDefault(emptyList())
        val skipped = runCatching { dao.getHeavilySkippedIdsSnapshot().toSet() }.getOrDefault(emptySet())
        SmartRecommendationEngine.buildUserTasteVector(
            frequentTracks = frequent,
            favorites = favs,
            history = hist,
            heavilySkippedIds = skipped
        )
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
        searchJob?.cancel()
        suggestJob?.cancel()
        if (query.isBlank()) {
            _isSearchSubmitted.value = false
            _searchSuggestions.value = SearchSuggestionsResult()
            _searchResults.value = emptyList()
            _isSearching.value = false
            return
        }
        _isSearchSubmitted.value = false
        val clean = query.trim()
        suggestJob = viewModelScope.launch {
            delay(160L)
            val taste = buildCurrentTasteVector()
            val sug = runCatching { container.ytClient.getSearchSuggestions(clean, tasteVector = taste) }
                .getOrDefault(SearchSuggestionsResult())
            if (_searchQuery.value.trim() == clean) {
                _searchSuggestions.value = sug
            }
        }
    }

    fun submitSearch(query: String = _searchQuery.value) {
        val clean = query.trim()
        if (clean.isBlank()) return
        _searchQuery.value = clean
        _isSearchSubmitted.value = true
        suggestJob?.cancel()
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            container.preferences.addRecentSearch(clean)
            executeSearch(clean)
        }
    }

    fun openMoodGenreCategory(item: MoodGenreItem) {
        _searchQuery.value = item.label
        _isSearchSubmitted.value = true
        suggestJob?.cancel()
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            _isSearching.value = true
            val tracks = runCatching {
                container.ytClient.getCategoryTracks(
                    browseId = item.browseId,
                    params = item.params,
                    fallbackQuery = item.label
                )
            }.getOrDefault(emptyList())
            _searchResults.value = tracks
            _isSearching.value = false
        }
    }

    private suspend fun executeSearch(query: String) {
        _isSearching.value = true
        searchPrefetchJob?.cancel()
        val taste = buildCurrentTasteVector()
        val results = runCatching { container.ytClient.searchSongs(query, limit = 25, tasteVector = taste) }
            .getOrDefault(emptyList())
        _searchResults.value = results
        _isSearching.value = false
        // Silently warm the #1 search result stream URL so tapping it starts playing almost instantly
        val topHit = results.firstOrNull()
        if (topHit != null) {
            val kbps = preferences.value.audioQuality.targetBitrateKbps
            searchPrefetchJob = viewModelScope.launch(Dispatchers.IO) {
                container.ytClient.prefetchStream(topHit.id, kbps)
            }
        }
    }

    fun clearRecentSearches() {
        viewModelScope.launch { container.preferences.clearRecentSearches() }
    }

    fun scanLocalMusic() {
        viewModelScope.launch {
            _isScanningLocal.value = true
            val scanned = runCatching { container.localScanner.scanLocalTracks() }.getOrDefault(emptyList())
            _localTracks.value = scanned
            _isScanningLocal.value = false
        }
    }

    fun playTracks(tracks: List<Track>, startIndex: Int = 0, expandPlayer: Boolean = false) {
        container.playbackManager.playTracks(tracks, startIndex)
        if (expandPlayer) _isPlayerExpanded.value = true
    }

    fun playTrackWithSmartRadio(track: Track, expandPlayer: Boolean = false) {
        container.playbackManager.playTrackWithSmartRadio(track)
        if (expandPlayer) _isPlayerExpanded.value = true
    }

    fun playSingleTrack(track: Track, expandPlayer: Boolean = true) {
        container.playbackManager.playTrackWithSmartRadio(track)
        if (expandPlayer) _isPlayerExpanded.value = true
    }

    fun addToQueueNext(track: Track) {
        container.playbackManager.addToQueueNext(track)
        showToast("Đã thêm \"${track.title}\" vào phát kế tiếp")
    }

    fun removeFromQueue(index: Int) = container.playbackManager.removeFromQueue(index)
    fun jumpToQueueIndex(index: Int) = container.playbackManager.jumpToQueueIndex(index)
    fun setRadioTunerMode(mode: RadioTunerMode) {
        container.playbackManager.setRadioTunerMode(mode)
        showToast("Đã chỉnh Radio theo gu \"${mode.labelVi}\"")
    }
    fun togglePlayPause() = container.playbackManager.togglePlayPause()
    fun skipNext() = container.playbackManager.skipNext()
    fun skipPrevious() = container.playbackManager.skipPrevious()
    fun seekTo(positionMs: Long) = container.playbackManager.seekTo(positionMs)
    fun toggleShuffle() = container.playbackManager.toggleShuffle()
    fun cycleRepeatMode() = container.playbackManager.cycleRepeatMode()
    fun setSleepTimer(minutes: Int?) {
        container.playbackManager.setSleepTimerMinutes(minutes)
        showToast(if (minutes == null) "Đã tắt hẹn giờ ngủ" else "Hẹn giờ tắt nhạc sau $minutes phút")
    }
    fun clearPlaybackError() = container.playbackManager.clearError()

    fun toggleFavorite(track: Track) {
        viewModelScope.launch(Dispatchers.IO) {
            val dao = container.database.dao()
            val existing = dao.getTrackById(track.id)
            val newFav = !(existing?.isFavorite ?: track.isFavorite)
            if (existing == null) {
                dao.upsertTrack(TrackEntity.fromModel(track.copy(isFavorite = newFav)))
            } else {
                dao.setFavorite(track.id, newFav)
            }
            showToast(if (newFav) "Đã thêm vào Yêu thích" else "Đã bỏ khỏi Yêu thích")
        }
    }

    fun downloadTrackOffline(track: Track) {
        viewModelScope.launch {
            showToast("Đang tải \"${track.title}\" để nghe offline...")
            val res = container.downloadManager.downloadTrack(track)
            res.onSuccess {
                showToast("Đã lưu offline: ${track.title}")
            }.onFailure { err ->
                showToast("Không thể tải: ${err.message ?: "Lỗi mạng"}")
            }
        }
    }

    fun deleteOfflineDownload(trackId: String) {
        viewModelScope.launch {
            container.downloadManager.deleteDownload(trackId)
            showToast("Đã xóa bản tải offline")
        }
    }

    fun createPlaylist(name: String) {
        val clean = name.trim()
        if (clean.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            container.database.dao().insertPlaylist(PlaylistEntity(name = clean))
            showToast("Đã tạo playlist \"$clean\"")
        }
    }

    fun deletePlaylist(playlistId: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            container.database.dao().clearPlaylistTracks(playlistId)
            container.database.dao().deletePlaylist(playlistId)
            showToast("Đã xóa playlist")
        }
    }

    fun addTrackToPlaylist(playlistId: Long, playlistName: String, track: Track) {
        viewModelScope.launch(Dispatchers.IO) {
            val dao = container.database.dao()
            val existing = dao.getTrackById(track.id)
            if (existing == null) {
                dao.upsertTrack(TrackEntity.fromModel(track))
            }
            dao.addTrackToPlaylist(PlaylistTrackEntity(playlistId = playlistId, trackId = track.id))
            showToast("Đã thêm vào \"$playlistName\"")
        }
    }

    fun observePlaylistTracks(playlistId: Long): StateFlow<List<Track>> =
        container.database.dao().observePlaylistTracks(playlistId)
            .map { list -> list.map { it.toModel() } }
            .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    fun resetImportState() {
        if (!_importState.value.isImporting) {
            _importState.value = ImportProgressState()
        }
    }

    fun startMusicImport(
        rawInput: String,
        customPlaylistName: String,
        destination: ImportDestination,
        platform: ImportPlatform
    ) {
        importJob?.cancel()
        importJob = viewModelScope.launch(Dispatchers.IO) {
            _importState.value = ImportProgressState(
                isImporting = true,
                stageMessage = "Đang đọc dữ liệu từ ${platform.displayName}...",
                savedDestination = destination
            )
            val result = runCatching {
                val parsed = container.musicImporter.parseInput(
                    rawInput = rawInput,
                    fallbackName = customPlaylistName.ifBlank { platform.displayName }
                )
                val finalPlaylistName = customPlaylistName.ifBlank { parsed.playlistTitle }
                val totalSeedCount = if (parsed.directTracks.isNotEmpty()) parsed.directTracks.size else parsed.seeds.size

                _importState.update {
                    it.copy(
                        stageMessage = "Đang ghép bài hát từ ${parsed.platformLabel}...",
                        playlistName = finalPlaylistName,
                        totalCount = totalSeedCount,
                        matchedCount = 0
                    )
                }

                val playableTracks = container.musicImporter.resolveToPlayableTracks(parsed) { matched, total, label ->
                    _importState.update {
                        it.copy(
                            matchedCount = matched,
                            totalCount = total,
                            currentTrackLabel = label
                        )
                    }
                }

                require(playableTracks.isNotEmpty()) {
                    "Không ghép được bài hát nào từ nguồn này. Hãy kiểm tra liên kết công khai hoặc thử dán tên bài hát."
                }

                val dao = container.database.dao()
                var createdPlaylistId: Long? = null

                if (destination == ImportDestination.PLAYLIST) {
                    createdPlaylistId = dao.insertPlaylist(
                        PlaylistEntity(
                            name = finalPlaylistName,
                            coverUrl = playableTracks.firstOrNull()?.artworkUrl
                        )
                    )
                    playableTracks.forEach { track ->
                        val existing = dao.getTrackById(track.id)
                        if (existing == null) {
                            dao.upsertTrack(TrackEntity.fromModel(track))
                        }
                        dao.addTrackToPlaylist(
                            PlaylistTrackEntity(playlistId = createdPlaylistId, trackId = track.id)
                        )
                    }
                } else {
                    playableTracks.forEach { track ->
                        val existing = dao.getTrackById(track.id)
                        if (existing == null) {
                            dao.upsertTrack(TrackEntity.fromModel(track.copy(isFavorite = true)))
                        } else {
                            dao.setFavorite(track.id, true)
                        }
                    }
                }

                Triple(parsed.platformLabel, finalPlaylistName, createdPlaylistId to playableTracks)
            }

            result.onSuccess { (platformLabel, finalName, pair) ->
                val (pid, tracks) = pair
                _importState.value = ImportProgressState(
                    isImporting = false,
                    stageMessage = "Hoàn tất!",
                    playlistName = finalName,
                    matchedCount = tracks.size,
                    totalCount = tracks.size,
                    importedTracks = tracks,
                    createdPlaylistId = pid,
                    savedDestination = destination,
                    completed = true
                )
                showToast("Đã nhập ${tracks.size} bài từ $platformLabel")
            }.onFailure { err ->
                _importState.value = ImportProgressState(
                    isImporting = false,
                    savedDestination = destination,
                    errorMessage = err.message ?: "Không thể nhập danh sách từ nguồn này."
                )
            }
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { container.preferences.setThemeMode(mode) }
    }

    fun completeOnboarding(userName: String, profilePicPath: String? = null) {
        viewModelScope.launch { container.preferences.completeOnboarding(userName, profilePicPath) }
    }

    fun saveProfilePhoto(context: android.content.Context, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val savedPath = runCatching {
                val outFile = java.io.File(context.filesDir, "auralis_avatar_${System.currentTimeMillis()}.jpg")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    outFile.outputStream().use { output -> input.copyTo(output) }
                }
                if (outFile.exists() && outFile.length() > 0L) outFile.absolutePath else null
            }.getOrNull()
            if (savedPath != null) {
                container.preferences.setProfilePicPath(savedPath)
                showToast("Đã cập nhật ảnh hồ sơ")
            }
        }
    }

    fun reopenOnboarding() {
        viewModelScope.launch { container.preferences.setOnboardingCompleted(false) }
    }

    fun setUserName(name: String) {
        viewModelScope.launch {
            container.preferences.setUserName(name)
            showToast("Đã cập nhật tên hiển thị")
        }
    }

    fun toggleQuickDarkLight(currentlyDark: Boolean) {
        setThemeMode(if (currentlyDark) ThemeMode.LIGHT else ThemeMode.DARK)
    }

    fun setBlurStyle(style: BlurStyle) {
        viewModelScope.launch { container.preferences.setBlurStyle(style) }
    }

    fun setLyricStyle(style: LyricStyle) {
        viewModelScope.launch { container.preferences.setLyricStyle(style) }
    }

    fun setDynamicAlbumColors(enabled: Boolean) {
        viewModelScope.launch { container.preferences.setDynamicAlbumColors(enabled) }
    }

    fun setAnimatedBannerEnabled(enabled: Boolean) {
        viewModelScope.launch { container.preferences.setAnimatedBannerEnabled(enabled) }
    }

    fun setHapticsEnabled(enabled: Boolean) {
        viewModelScope.launch { container.preferences.setHapticsEnabled(enabled) }
    }

    fun setSquigglySeekBar(enabled: Boolean) {
        viewModelScope.launch { container.preferences.setSquigglySeekBar(enabled) }
    }

    fun setAudioQuality(quality: AudioQualityPref) {
        viewModelScope.launch { container.preferences.setAudioQuality(quality) }
    }

    fun setEqPreset(preset: EqPreset) {
        viewModelScope.launch {
            container.preferences.setEqPreset(preset)
            container.playbackManager.applyEqualizerPreset(preset)
        }
    }

    fun setBassBoost(strength: Int) {
        viewModelScope.launch {
            container.preferences.setBassBoost(strength)
            container.playbackManager.applyBassBoost(strength)
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        viewModelScope.launch {
            container.preferences.setPlaybackSpeed(speed)
            container.playbackManager.setPlaybackSpeed(speed)
        }
    }

    fun setCrossfadeEnabled(enabled: Boolean) {
        viewModelScope.launch { container.preferences.setCrossfadeEnabled(enabled) }
    }

    fun setCrossfadeDurationSec(seconds: Int) {
        viewModelScope.launch { container.preferences.setCrossfadeDurationSec(seconds) }
    }

    fun setEqEnabled(enabled: Boolean) {
        viewModelScope.launch {
            container.preferences.setEqEnabled(enabled)
            container.playbackManager.applyCustomEqBands(enabled, preferences.value.eqBandsDb)
        }
    }

    fun setEqBands(bandsDb: List<Float>, presetName: String, enabled: Boolean) {
        viewModelScope.launch {
            container.playbackManager.applyCustomEqBands(enabled, bandsDb)
            container.preferences.setEqBands(bandsDb, presetName, enabled)
        }
    }

    fun setLoudnessNormEnabled(enabled: Boolean) {
        viewModelScope.launch {
            container.preferences.setLoudnessNormEnabled(enabled)
            container.playbackManager.applyLoudnessNormalization(enabled)
        }
    }

    fun setSkipSilenceEnabled(enabled: Boolean) {
        viewModelScope.launch { container.preferences.setSkipSilenceEnabled(enabled) }
    }

    fun setLyricScale(scale: Float) {
        viewModelScope.launch { container.preferences.setLyricScale(scale) }
    }

    fun setLyricOffsetMs(offsetMs: Int) {
        viewModelScope.launch { container.preferences.setLyricOffsetMs(offsetMs) }
    }

    fun setLyricDistanceBlur(enabled: Boolean) {
        viewModelScope.launch { container.preferences.setLyricDistanceBlur(enabled) }
    }

    fun setLyricGlow(enabled: Boolean) {
        viewModelScope.launch { container.preferences.setLyricGlow(enabled) }
    }

    fun setLyricsBackdropBlur(enabled: Boolean) {
        viewModelScope.launch { container.preferences.setLyricsBackdropBlur(enabled) }
    }

    fun setDataSaverEnabled(enabled: Boolean) {
        viewModelScope.launch {
            container.preferences.setDataSaverEnabled(enabled)
            if (enabled) _animatedBanner.value = null
        }
    }

    fun setRestoreLastSession(enabled: Boolean) {
        viewModelScope.launch { container.preferences.setRestoreLastSession(enabled) }
    }

    fun exportBackupToUri(context: Context, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val payload = container.backupManager.exportToJson()
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(payload.toByteArray(Charsets.UTF_8))
                } ?: error("Không thể mở tệp đích để lưu.")
            }.onSuccess {
                showToast("Đã xuất bản sao lưu Auralis (.json)")
            }.onFailure { err ->
                showToast("Xuất sao lưu thất bại: ${err.message ?: "Lỗi ghi tệp"}")
            }
        }
    }

    fun importBackupFromUri(context: Context, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val raw = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    ?: error("Không đọc được tệp sao lưu.")
                container.backupManager.importFromJson(raw)
            }.onSuccess { summary ->
                showToast("Đã khôi phục ${summary.favoritesRestored} yêu thích & ${summary.playlistsRestored} playlist")
            }.onFailure { err ->
                showToast("Tệp sao lưu không hợp lệ: ${err.message ?: "Lỗi đọc JSON"}")
            }
        }
    }

    fun startConnectSession(rawUrl: String) {
        val normalized = AuralisConnectClient.normalizeBaseUrl(rawUrl)
        if (normalized.isBlank()) {
            _connectState.update { it.copy(errorMessage = "Hãy nhập địa chỉ IP hoặc link từ Auralis Desktop.") }
            return
        }
        connectPollJob?.cancel()
        viewModelScope.launch { container.preferences.setLastConnectUrl(normalized) }
        _connectState.value = ConnectRemoteUiState(activeUrl = normalized, isConnecting = true)

        connectPollJob = viewModelScope.launch(Dispatchers.IO) {
            var failures = 0
            while (isActive) {
                val res = container.connectClient.fetchState(normalized)
                res.onSuccess { remote ->
                    failures = 0
                    _connectState.value = ConnectRemoteUiState(
                        activeUrl = normalized,
                        isConnecting = false,
                        isConnected = true,
                        remoteState = remote,
                        errorMessage = null
                    )
                }.onFailure { err ->
                    failures++
                    if (failures >= 2 || !_connectState.value.isConnected) {
                        _connectState.update {
                            it.copy(
                                isConnecting = false,
                                isConnected = false,
                                errorMessage = err.message ?: "Không kết nối được tới máy tính (kiểm tra chung Wi-Fi)."
                            )
                        }
                        if (!_connectState.value.isConnected) return@launch
                    }
                }
                delay(1200L)
            }
        }
    }

    fun stopConnectSession() {
        connectPollJob?.cancel()
        connectPollJob = null
        _connectState.update { it.copy(isConnecting = false, isConnected = false) }
    }

    fun sendConnectCommand(type: String, value: Float? = null) {
        val url = _connectState.value.activeUrl
        if (url.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            container.connectClient.sendCommand(url, type, value).onSuccess {
                delay(140L)
                container.connectClient.fetchState(url).onSuccess { fresh ->
                    _connectState.update { it.copy(remoteState = fresh, isConnected = true, errorMessage = null) }
                }
            }.onFailure { err ->
                showToast(err.message ?: "Mất kết nối Auralis Connect")
            }
        }
    }

    // Intent handlers (System Open-With audio, YouTube links, Assistant Voice Search)
    fun handleExternalAudioUri(uri: Uri) {
        viewModelScope.launch {
            val track = container.localScanner.inspectExternalAudioUri(uri)
            playSingleTrack(track, expandPlayer = true)
        }
    }

    fun handleSharedOrDeepLinkText(text: String) {
        val videoId = YouTubeMusicClient.extractVideoIdFromUrl(text)
        if (videoId != null) {
            viewModelScope.launch {
                val track = container.ytClient.getTrackMetadata(videoId)
                    ?: Track(id = videoId, title = "YouTube Audio", artist = "Auralis Stream")
                playSingleTrack(track, expandPlayer = true)
            }
        } else {
            selectTab(MainTab.SEARCH)
            submitSearch(text)
        }
    }

    fun handleVoicePlaySearch(query: String) {
        val clean = query.trim()
        if (clean.isBlank()) return
        viewModelScope.launch {
            val tracks = runCatching { container.ytClient.searchSongs(clean, limit = 15) }
                .getOrDefault(emptyList())
            if (tracks.isNotEmpty()) {
                playTracks(tracks, 0, expandPlayer = true)
            } else {
                selectTab(MainTab.SEARCH)
                submitSearch(clean)
            }
        }
    }

    fun showToast(message: String) {
        _toastMessage.value = message
    }

    fun consumeToast() {
        _toastMessage.value = null
    }

    // Self-hosted GitHub Releases Auto-Update controls
    fun checkForUpdate(manual: Boolean = true) {
        container.updateManager.checkForUpdate(manual = manual)
    }

    fun startAppUpdate(activityContext: Context) {
        container.updateManager.startDownloadAndInstall(activityContext)
    }

    fun dismissOptionalUpdate() {
        container.updateManager.dismissOptionalUpdate()
    }

    fun openFallbackUpdateUrl(activityContext: Context) {
        container.updateManager.openFallbackBrowserDownload(activityContext)
    }

    fun pausePlaybackForMandatoryUpdate() {
        container.playbackManager.pausePlayback()
    }

    fun consumeUpdateStatusNote() {
        container.updateManager.clearStatusNote()
    }

    class Factory(private val container: AuralisContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return AuralisViewModel(container) as T
        }
    }
}
