package com.auralis.music.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import com.auralis.music.R
import com.auralis.music.data.model.Track
import com.auralis.music.ui.components.AddToPlaylistBottomSheet
import com.auralis.music.ui.components.AppUpdateGateOverlay
import com.auralis.music.ui.components.AuralisConnectBottomSheet
import com.auralis.music.ui.components.TrackOptionsBottomSheet
import com.auralis.music.ui.effects.AuralisGlassToast
import com.auralis.music.ui.effects.AuralisLaunchIntroOverlay
import com.auralis.music.ui.effects.AuralisSubtlePageAtmosphere
import com.auralis.music.ui.effects.ElasticFloatingNavBar
import com.auralis.music.ui.effects.ElasticNavItem
import com.auralis.music.ui.effects.HapticCue
import com.auralis.music.ui.effects.LocalAuralisHaptics
import com.auralis.music.ui.effects.LocalAuralisLaunchState
import com.auralis.music.ui.effects.rememberArtworkVisuals
import com.auralis.music.ui.effects.rememberAuralisHaptics
import com.auralis.music.ui.effects.rememberAuralisLaunchState
import com.auralis.music.ui.player.FloatingMiniPlayer
import com.auralis.music.ui.player.FullNowPlayingScreen
import com.auralis.music.ui.screens.HomeScreen
import com.auralis.music.ui.screens.LibraryScreen
import com.auralis.music.ui.screens.OnboardingScreen
import com.auralis.music.ui.screens.ProfileHubScreen
import com.auralis.music.ui.screens.SearchScreen
import com.auralis.music.ui.screens.SettingsScreen
import com.auralis.music.ui.theme.AuralisTheme
import com.auralis.music.ui.theme.LocalAuralisColors
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import kotlinx.coroutines.delay

@Composable
fun AuralisRoot(
    viewModel: AuralisViewModel,
    hasAudioPermission: Boolean,
    initialLibrarySubTab: Int = 0,
    onRequestAudioPermission: () -> Unit,
    onThemeChanged: (isDark: Boolean, lightStatusIcons: Boolean) -> Unit
) {
    val prefs by viewModel.preferences.collectAsState()
    val playback by viewModel.playbackState.collectAsState()
    val selectedTab by viewModel.selectedTab.collectAsState()
    val isPlayerExpanded by viewModel.isPlayerExpanded.collectAsState()
    val homeSections by viewModel.homeSections.collectAsState()
    val isHomeLoading by viewModel.isHomeLoading.collectAsState()
    val selectedMood by viewModel.selectedMood.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()
    val searchResults by viewModel.searchResults.collectAsState()
    val searchSuggestions by viewModel.searchSuggestions.collectAsState()
    val isSearchSubmitted by viewModel.isSearchSubmitted.collectAsState()
    val moodGenreGroups by viewModel.moodGenreGroups.collectAsState()
    val isSearching by viewModel.isSearching.collectAsState()
    val favorites by viewModel.favorites.collectAsState()
    val history by viewModel.history.collectAsState()
    val mostListened by viewModel.mostListened.collectAsState()
    val downloads by viewModel.downloads.collectAsState()
    val localTracks by viewModel.localTracks.collectAsState()
    val isScanningLocal by viewModel.isScanningLocal.collectAsState()
    val playlists by viewModel.playlists.collectAsState()
    val activeDownloads by viewModel.activeDownloads.collectAsState()
    val lyrics by viewModel.lyricsState.collectAsState()
    val isLoadingLyrics by viewModel.isLoadingLyrics.collectAsState()
    val animatedBanner by viewModel.animatedBanner.collectAsState()
    val toastMessage by viewModel.toastMessage.collectAsState()
    val importState by viewModel.importState.collectAsState()
    val updateState by viewModel.updateState.collectAsState()
    val connectState by viewModel.connectState.collectAsState()

    val artworkVisuals = rememberArtworkVisuals(playback.currentTrack?.artworkUrl)
    val dynamicSeed = if (prefs.dynamicAlbumColors && playback.currentTrack != null) {
        artworkVisuals.primaryGlow
    } else null

    val favoriteIds = remember(favorites) { favorites.map { it.id }.toSet() }
    val downloadedIds = remember(downloads) { downloads.map { it.id }.toSet() }

    val appContext = LocalContext.current
    var optionsTrack by remember { mutableStateOf<Track?>(null) }
    var playlistTargetTrack by remember { mutableStateOf<Track?>(null) }
    var librarySubTab by remember(initialLibrarySubTab) { mutableIntStateOf(initialLibrarySubTab) }
    var activeToast by remember { mutableStateOf<String?>(null) }
    var activeToastToken by remember { mutableIntStateOf(0) }
    var showSettingsDetail by remember { mutableStateOf(false) }
    var showConnectSheet by remember { mutableStateOf(false) }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri -> if (uri != null) viewModel.exportBackupToUri(appContext, uri) }

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) viewModel.importBackupFromUri(appContext, uri) }

    val launchExportBackup = {
        val dateStr = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        exportBackupLauncher.launch("auralis-backup-$dateStr.json")
    }
    val launchImportBackup = {
        importBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
    }

    val moodCoverPool = remember(homeSections, history) {
        (homeSections.flatMap { it.tracks } + history)
            .mapNotNull { it.artworkUrl?.takeIf { u -> u.isNotBlank() } }
            .distinct()
    }

    val hazeState = remember { HazeState() }
    val haptics = rememberAuralisHaptics(enabled = prefs.hapticsEnabled)

    // Show toasts from any source and guarantee clean auto-dismiss after 2.3s
    // (keying the dismiss timer on activeToastToken prevents consume*() from cancelling the delay!)
    LaunchedEffect(toastMessage) {
        toastMessage?.let {
            activeToast = it
            activeToastToken++
            viewModel.consumeToast()
        }
    }

    LaunchedEffect(playback.errorMessage) {
        playback.errorMessage?.let {
            activeToast = it
            activeToastToken++
            viewModel.clearPlaybackError()
        }
    }

    LaunchedEffect(updateState.statusNote) {
        updateState.statusNote?.let { note ->
            activeToast = note
            activeToastToken++
            viewModel.consumeUpdateStatusNote()
        }
    }

    LaunchedEffect(activeToastToken) {
        if (activeToast != null) {
            delay(2300L)
            activeToast = null
        }
    }

    // Pause playback cleanly if an online mandatory update gate activates
    LaunchedEffect(updateState.isDialogVisible, updateState.isMandatory) {
        if (updateState.isDialogVisible && updateState.isMandatory) {
            viewModel.pausePlaybackForMandatoryUpdate()
        }
    }

    AuralisTheme(
        themeMode = prefs.themeMode,
        dynamicPrimarySeed = dynamicSeed
    ) {
        val ext = LocalAuralisColors.current
        val useLightStatusIcons = ext.isDark ||
            (prefs.onboardingCompleted && !isPlayerExpanded && selectedTab == MainTab.HOME && homeSections.isNotEmpty()) ||
            (isPlayerExpanded && playback.currentTrack != null && prefs.lyricStyle == com.auralis.music.data.model.LyricStyle.GLASS_MV_CARD)
        LaunchedEffect(ext.isDark, useLightStatusIcons) {
            onThemeChanged(ext.isDark, useLightStatusIcons)
        }

        if (!prefs.isLoaded) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
            )
            return@AuralisTheme
        }

        // Evaluated once when prefs finish loading; never cancelled by recompositions.
        val launchState = rememberAuralisLaunchState(startActive = prefs.onboardingCompleted)

        CompositionLocalProvider(
            LocalAuralisHaptics provides haptics,
            LocalAuralisLaunchState provides launchState
        ) {
        Box(modifier = Modifier.fillMaxSize()) {
        // First-launch Animated Onboarding + User Name + Experience Question & Interactive Walkthrough
        AnimatedContent(
            targetState = prefs.onboardingCompleted,
            transitionSpec = {
                (fadeIn(tween(380)) + scaleIn(initialScale = 0.96f, animationSpec = tween(380))) togetherWith
                    (fadeOut(tween(260)) + scaleOut(targetScale = 1.04f, animationSpec = tween(260)))
            },
            label = "onboardingToApp"
        ) { completed ->
            if (!completed) {
                OnboardingScreen(
                    initialName = prefs.userName,
                    profilePicPath = prefs.profilePicPath,
                    memberNumber = prefs.memberNumber,
                    joinedDateText = prefs.joinedDateText,
                    themeMode = prefs.themeMode,
                    blurStyle = prefs.blurStyle,
                    squigglySeekBar = prefs.squigglySeekBar,
                    hasAudioPermission = hasAudioPermission,
                    importState = importState,
                    onStartImport = { raw, name, dest, plat -> viewModel.startMusicImport(raw, name, dest, plat) },
                    onResetImportState = { viewModel.resetImportState() },
                    onPickProfilePhoto = { uri -> viewModel.saveProfilePhoto(appContext, uri) },
                    onSetThemeMode = { viewModel.setThemeMode(it) },
                    onSetBlurStyle = { viewModel.setBlurStyle(it) },
                    onSetSquigglySeekBar = { viewModel.setSquigglySeekBar(it) },
                    onRequestAudioPermission = onRequestAudioPermission,
                    onFinish = { enteredName -> viewModel.completeOnboarding(enteredName, prefs.profilePicPath) }
                )
            } else {
                BackHandler(enabled = isPlayerExpanded) {
                    viewModel.setPlayerExpanded(false)
                }
                BackHandler(enabled = !isPlayerExpanded && selectedTab == MainTab.SETTINGS && showSettingsDetail) {
                    showSettingsDetail = false
                }

                val hasMiniPlayer = playback.currentTrack != null
                val bottomContentPadding = if (hasMiniPlayer) 184.dp else 108.dp
                val sheetOpen = isPlayerExpanded && playback.currentTrack != null
                val density = LocalDensity.current

                // Continuous GPU-driven player sheet openness (0f = collapsed, 1f = full-screen)
                val playerOpenAnim = remember { Animatable(if (sheetOpen) 1f else 0f) }
                var liveDismissFraction by remember { mutableFloatStateOf(0f) }
                var miniExpandFraction by remember { mutableFloatStateOf(0f) }

                LaunchedEffect(sheetOpen) {
                    if (sheetOpen) {
                        liveDismissFraction = 0f
                        if (miniExpandFraction > 0.01f && playerOpenAnim.value < miniExpandFraction) {
                            playerOpenAnim.snapTo(miniExpandFraction)
                        }
                        miniExpandFraction = 0f
                        playerOpenAnim.animateTo(
                            targetValue = 1f,
                            animationSpec = spring(dampingRatio = 0.86f, stiffness = 310f)
                        )
                    } else {
                        miniExpandFraction = 0f
                        if (liveDismissFraction > 0.80f) {
                            playerOpenAnim.snapTo(0f)
                            liveDismissFraction = 0f
                        } else {
                            liveDismissFraction = 0f
                            playerOpenAnim.animateTo(
                                targetValue = 0f,
                                animationSpec = spring(dampingRatio = 0.90f, stiffness = 360f)
                            )
                        }
                    }
                }

                // Real-time lockstep background shell depth scale & corner radius driven directly by finger or spring
                val effectiveOpen = (maxOf(playerOpenAnim.value, miniExpandFraction) * (1f - liveDismissFraction))
                    .coerceIn(0f, 1f)
                val shellScale = 1f - 0.065f * effectiveOpen
                val shellAlpha = 1f - 0.34f * effectiveOpen
                val shellCorner = (28f * effectiveOpen).dp

                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                ) {
                    val rootHeightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)

                    // Entire underlying app shell recedes smoothly in depth in real time with player sheet!
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = shellScale
                                scaleY = shellScale
                                alpha = shellAlpha
                            }
                            .clip(RoundedCornerShape(shellCorner))
                            .background(MaterialTheme.colorScheme.background)
                    ) {
                        // Main scrollable content feeds real-time GPU Haze blur source
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .haze(state = hazeState)
                        ) {
                        AuralisSubtlePageAtmosphere(
                            accentColor = artworkVisuals.primaryGlow,
                            secondaryColor = artworkVisuals.secondaryGlow
                        )

                        // Silky Spring-Driven Directional Glide + Subtle Scale Tab Transitions
                        AnimatedContent(
                            targetState = selectedTab,
                            transitionSpec = {
                                val forward = targetState.ordinal >= initialState.ordinal
                                (slideInHorizontally(
                                    animationSpec = spring(dampingRatio = 0.90f, stiffness = 360f)
                                ) { if (forward) it / 8 else -it / 8 } +
                                    fadeIn(spring(stiffness = 380f)) +
                                    scaleIn(
                                        initialScale = 0.972f,
                                        animationSpec = spring(dampingRatio = 0.88f, stiffness = 360f)
                                    )) togetherWith
                                    (slideOutHorizontally(
                                        animationSpec = spring(dampingRatio = 0.92f, stiffness = 420f)
                                    ) { if (forward) -it / 10 else it / 10 } +
                                        fadeOut(tween(150)) +
                                        scaleOut(targetScale = 0.985f, animationSpec = tween(160)))
                            },
                            label = "mainTabTransition",
                            modifier = Modifier.fillMaxSize()
                        ) { tab ->
                            when (tab) {
                                MainTab.HOME -> HomeScreen(
                                    userName = prefs.userName,
                                    sections = homeSections,
                                    history = history,
                                    mostListened = mostListened,
                                    localTracks = localTracks,
                                    isLoading = isHomeLoading,
                                    selectedMood = selectedMood,
                                    activeTrackId = playback.currentTrack?.id,
                                    isPlaying = playback.isPlaying,
                                    activeDownloads = activeDownloads,
                                    bottomContentPadding = bottomContentPadding,
                                    animatedBannerEnabled = prefs.animatedBannerEnabled && !prefs.dataSaverEnabled,
                                    isHeroVisible = !isPlayerExpanded && selectedTab == MainTab.HOME,
                                    resolveHeroBanner = { tr -> viewModel.resolveAnimatedBannerForHero(tr) },
                                    onSelectMood = { viewModel.loadHomeFeed(it) },
                                    onRefresh = { viewModel.loadHomeFeed() },
                                    onToggleTheme = { viewModel.toggleQuickDarkLight(ext.isDark) },
                                    onOpenSearch = { viewModel.selectTab(MainTab.SEARCH) },
                                    onPlayTracks = { list, idx -> viewModel.playTracks(list, idx, expandPlayer = false) },
                                    onPlayTrackRadio = { tr -> viewModel.playTrackWithSmartRadio(tr, expandPlayer = false) },
                                    onTrackMore = { optionsTrack = it }
                                )

                                MainTab.SEARCH -> SearchScreen(
                                    query = searchQuery,
                                    onlineResults = searchResults,
                                    suggestions = searchSuggestions,
                                    isSearchSubmitted = isSearchSubmitted,
                                    moodGenreGroups = moodGenreGroups,
                                    localTracks = localTracks,
                                    recentSearches = prefs.recentSearches,
                                    coverPool = moodCoverPool,
                                    profilePicPath = prefs.profilePicPath,
                                    isSearching = isSearching,
                                    activeTrackId = playback.currentTrack?.id,
                                    isPlaying = playback.isPlaying,
                                    activeDownloads = activeDownloads,
                                    bottomContentPadding = bottomContentPadding,
                                    onOpenProfile = {
                                        showSettingsDetail = false
                                        viewModel.selectTab(MainTab.SETTINGS)
                                    },
                                    onQueryChange = { viewModel.updateSearchQuery(it) },
                                    onSubmitSearch = { viewModel.submitSearch(it) },
                                    onSelectCategory = { viewModel.openMoodGenreCategory(it) },
                                    onClearRecent = { viewModel.clearRecentSearches() },
                                    onPlayTracks = { list, idx -> viewModel.playTracks(list, idx, expandPlayer = false) },
                                    onPlayTrackRadio = { tr -> viewModel.playTrackWithSmartRadio(tr, expandPlayer = false) },
                                    onTrackMore = { optionsTrack = it }
                                )

                                MainTab.LIBRARY -> LibraryScreen(
                                    favorites = favorites,
                                    playlists = playlists,
                                    localTracks = localTracks,
                                    downloads = downloads,
                                    history = history,
                                    mostListened = mostListened,
                                    profilePicPath = prefs.profilePicPath,
                                    hasAudioPermission = hasAudioPermission,
                                    isScanningLocal = isScanningLocal,
                                    activeTrackId = playback.currentTrack?.id,
                                    isPlaying = playback.isPlaying,
                                    activeDownloads = activeDownloads,
                                    bottomContentPadding = bottomContentPadding,
                                    initialSubTab = librarySubTab,
                                    importState = importState,
                                    onStartImport = { raw, name, dest, plat -> viewModel.startMusicImport(raw, name, dest, plat) },
                                    onResetImportState = { viewModel.resetImportState() },
                                    onOpenProfile = {
                                        showSettingsDetail = false
                                        viewModel.selectTab(MainTab.SETTINGS)
                                    },
                                    observePlaylistTracks = { id -> viewModel.observePlaylistTracks(id) },
                                    onRequestAudioPermission = onRequestAudioPermission,
                                    onRescanLocal = { viewModel.scanLocalMusic() },
                                    onCreatePlaylist = { viewModel.createPlaylist(it) },
                                    onDeletePlaylist = { viewModel.deletePlaylist(it) },
                                    onPlayTracks = { list, idx -> viewModel.playTracks(list, idx, expandPlayer = false) },
                                    onPlayTrackRadio = { tr -> viewModel.playTrackWithSmartRadio(tr, expandPlayer = false) },
                                    onTrackMore = { optionsTrack = it }
                                )

                                MainTab.SETTINGS -> {
                                    AnimatedContent(
                                        targetState = showSettingsDetail,
                                        transitionSpec = {
                                            (slideInHorizontally(spring(dampingRatio = 0.88f, stiffness = 360f)) { if (targetState) it / 6 else -it / 6 } +
                                                fadeIn(tween(220)) +
                                                scaleIn(initialScale = 0.97f, animationSpec = spring(dampingRatio = 0.88f, stiffness = 360f))) togetherWith
                                                (fadeOut(tween(150)) + scaleOut(targetScale = 0.98f, animationSpec = tween(150)))
                                        },
                                        label = "hubToSettings"
                                    ) { inSettings ->
                                        if (inSettings) {
                                            SettingsScreen(
                                                prefs = prefs,
                                                bottomContentPadding = bottomContentPadding,
                                                onBack = { showSettingsDetail = false },
                                                onSetUserName = { viewModel.setUserName(it) },
                                                onReopenGuide = { viewModel.reopenOnboarding() },
                                                onSetThemeMode = { viewModel.setThemeMode(it) },
                                                onSetBlurStyle = { viewModel.setBlurStyle(it) },
                                                onSetLyricStyle = { viewModel.setLyricStyle(it) },
                                                onSetDynamicAlbumColors = { viewModel.setDynamicAlbumColors(it) },
                                                onSetAnimatedBannerEnabled = { viewModel.setAnimatedBannerEnabled(it) },
                                                onSetHapticsEnabled = { viewModel.setHapticsEnabled(it) },
                                                onSetSquigglySeekBar = { viewModel.setSquigglySeekBar(it) },
                                                onSetAudioQuality = { viewModel.setAudioQuality(it) },
                                                onSetEqPreset = { viewModel.setEqPreset(it) },
                                                onSetEqEnabled = { viewModel.setEqEnabled(it) },
                                                onSetEqBands = { bands, name, en -> viewModel.setEqBands(bands, name, en) },
                                                onSetLoudnessNorm = { viewModel.setLoudnessNormEnabled(it) },
                                                onSetSkipSilence = { viewModel.setSkipSilenceEnabled(it) },
                                                onSetLyricScale = { viewModel.setLyricScale(it) },
                                                onSetLyricOffsetMs = { viewModel.setLyricOffsetMs(it) },
                                                onSetLyricDistanceBlur = { viewModel.setLyricDistanceBlur(it) },
                                                onSetLyricGlow = { viewModel.setLyricGlow(it) },
                                                onSetLyricsBackdropBlur = { viewModel.setLyricsBackdropBlur(it) },
                                                onOpenConnectRemote = { showConnectSheet = true },
                                                onExportJsonBackup = launchExportBackup,
                                                onImportJsonBackup = launchImportBackup,
                                                onSetBassBoost = { viewModel.setBassBoost(it) },
                                                onSetPlaybackSpeed = { viewModel.setPlaybackSpeed(it) },
                                                onSetCrossfadeEnabled = { viewModel.setCrossfadeEnabled(it) },
                                                onSetCrossfadeDurationSec = { viewModel.setCrossfadeDurationSec(it) },
                                                onSetDataSaverEnabled = { viewModel.setDataSaverEnabled(it) },
                                                onSetRestoreLastSession = { viewModel.setRestoreLastSession(it) },
                                                isCheckingUpdate = updateState.phase == com.auralis.music.update.UpdateDownloadPhase.CHECKING,
                                                onCheckForUpdate = { viewModel.checkForUpdate(manual = true) }
                                            )
                                        } else {
                                            ProfileHubScreen(
                                                prefs = prefs,
                                                favoritesCount = favorites.size,
                                                downloadsCount = downloads.size,
                                                playlistsCount = playlists.size,
                                                localCount = localTracks.size,
                                                history = history,
                                                bottomContentPadding = bottomContentPadding,
                                                onOpenSettings = { showSettingsDetail = true },
                                                onPickProfilePhoto = { uri -> viewModel.saveProfilePhoto(appContext, uri) },
                                                onSetUserName = { viewModel.setUserName(it) },
                                                onToggleTheme = { viewModel.toggleQuickDarkLight(ext.isDark) },
                                                onRescanLocal = { viewModel.scanLocalMusic() },
                                                onReopenGuide = { viewModel.reopenOnboarding() },
                                                onOpenConnectRemote = { showConnectSheet = true },
                                                onExportJsonBackup = launchExportBackup,
                                                onImportJsonBackup = launchImportBackup,
                                                isCheckingUpdate = updateState.phase == com.auralis.music.update.UpdateDownloadPhase.CHECKING,
                                                onCheckForUpdate = { viewModel.checkForUpdate(manual = true) }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Smooth bottom gradient fade so scrolled text dissolves gracefully behind floating glass
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(if (hasMiniPlayer) 205.dp else 130.dp)
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        MaterialTheme.colorScheme.background.copy(alpha = 0.72f),
                                        MaterialTheme.colorScheme.background.copy(alpha = 0.96f)
                                    )
                                )
                            )
                    )

                    // Floating Stadium Mini-Player + Elastic Frosted Stadium Nav Bar (Emochy/Mochy chrome)
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AnimatedVisibility(
                            visible = hasMiniPlayer && !(sheetOpen && playerOpenAnim.value > 0.92f),
                            enter = slideInVertically(
                                initialOffsetY = { it },
                                animationSpec = spring(dampingRatio = 0.78f, stiffness = 360f)
                            ) + fadeIn(tween(220)),
                            exit = slideOutVertically(targetOffsetY = { it / 2 }, animationSpec = tween(180)) + fadeOut(tween(150))
                        ) {
                            val activeTrack = playback.currentTrack
                            val miniVis = (1f - effectiveOpen * 2.0f).coerceIn(0f, 1f)
                            FloatingMiniPlayer(
                                state = playback,
                                visuals = artworkVisuals,
                                lyrics = lyrics,
                                isFavorite = activeTrack != null && activeTrack.id in favoriteIds,
                                hazeState = hazeState,
                                onExpand = {
                                    haptics.trigger(HapticCue.SHEET_OPEN)
                                    viewModel.setPlayerExpanded(true)
                                },
                                onLiveExpandDrag = { frac ->
                                    miniExpandFraction = frac
                                },
                                onLiveExpandRelease = { vel ->
                                    if (vel >= 0f) {
                                        miniExpandFraction = 0f
                                    }
                                },
                                onTogglePlayPause = {
                                    haptics.trigger(if (playback.isPlaying) HapticCue.PAUSE else HapticCue.PLAY)
                                    viewModel.togglePlayPause()
                                },
                                onSkipNext = {
                                    haptics.trigger(HapticCue.SKIP)
                                    viewModel.skipNext()
                                },
                                onSkipPrevious = {
                                    haptics.trigger(HapticCue.SKIP)
                                    viewModel.skipPrevious()
                                },
                                onToggleFavorite = {
                                    activeTrack?.let {
                                        val willLike = it.id !in favoriteIds
                                        haptics.trigger(if (willLike) HapticCue.LIKE else HapticCue.UNLIKE)
                                        viewModel.toggleFavorite(it)
                                    }
                                },
                                modifier = Modifier.graphicsLayer {
                                    alpha = miniVis
                                    val sc = 0.94f + 0.06f * miniVis
                                    scaleX = sc
                                    scaleY = sc
                                }
                            )
                        }

                        val navItems = remember {
                            listOf(
                                ElasticNavItem(MainTab.HOME.labelVi, Icons.Rounded.Home, Icons.Outlined.Home),
                                ElasticNavItem(MainTab.SEARCH.labelVi, Icons.Rounded.Search, Icons.Outlined.Search),
                                ElasticNavItem(MainTab.LIBRARY.labelVi, Icons.Rounded.LibraryMusic, Icons.Outlined.LibraryMusic),
                                ElasticNavItem(MainTab.SETTINGS.labelVi, drawableRes = R.drawable.ic_auralis_notification)
                            )
                        }
                        ElasticFloatingNavBar(
                            items = navItems,
                            selectedIndex = selectedTab.ordinal,
                            hazeState = hazeState,
                            onSelect = { idx ->
                                val next = MainTab.entries[idx]
                                if (next == MainTab.SETTINGS && selectedTab == MainTab.SETTINGS) {
                                    showSettingsDetail = false
                                }
                                viewModel.selectTab(next)
                            }
                        )
                    }
                    }

                    // Continuous Full-Screen Morphing Now Playing Sheet:
                    // Uses placement .offset {} at alpha = 1f (never alpha = 0f on first frame, which
                    // causes HWUI/ANGLE RenderNode display-list culling in Compose 1.7!).
                    val renderPlayerSheet = playback.currentTrack != null &&
                        (sheetOpen || playerOpenAnim.value > 0.004f || miniExpandFraction > 0.01f)
                    if (renderPlayerSheet) {
                        val activeTrack = playback.currentTrack
                        if (activeTrack != null) {
                            val isFav = activeTrack.id in favoriteIds
                            val isDl = activeTrack.id in downloadedIds || !activeTrack.localDownloadPath.isNullOrBlank()
                            val openFrac = maxOf(playerOpenAnim.value, miniExpandFraction).coerceIn(0f, 1f)
                            val sheetCorner = ((1f - openFrac) * 28f).dp
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .zIndex(10f)
                                    .offset {
                                        val frac = maxOf(playerOpenAnim.value, miniExpandFraction).coerceIn(0f, 1f)
                                        IntOffset(0, ((1f - frac) * rootHeightPx).roundToInt())
                                    }
                                    .then(
                                        if (sheetCorner > 0.5.dp) {
                                            Modifier.clip(RoundedCornerShape(topStart = sheetCorner, topEnd = sheetCorner))
                                        } else Modifier
                                    )
                            ) {
                                FullNowPlayingScreen(
                                    state = playback,
                                    visuals = artworkVisuals,
                                    blurStyle = prefs.blurStyle,
                                    lyricStyle = prefs.lyricStyle,
                                    lyricScale = prefs.lyricScale,
                                    lyricOffsetMs = prefs.lyricOffsetMs,
                                    lyricDistanceBlur = prefs.lyricDistanceBlur,
                                    lyricGlow = prefs.lyricGlow,
                                    lyricsBackdropBlur = prefs.lyricsBackdropBlur,
                                    squigglySeekBar = prefs.squigglySeekBar,
                                    animatedBanner = animatedBanner,
                                    animatedBannerEnabled = prefs.animatedBannerEnabled && !prefs.dataSaverEnabled,
                                    lyrics = lyrics,
                                    isLoadingLyrics = isLoadingLyrics,
                                    isFavorite = isFav,
                                    isDownloaded = isDl,
                                    downloadProgress = activeDownloads[activeTrack.id],
                                    currentEqPreset = prefs.eqPreset,
                                    eqEnabled = prefs.eqEnabled,
                                    eqPresetName = prefs.eqPresetName,
                                    eqBandsDb = prefs.eqBandsDb,
                                    loudnessNormEnabled = prefs.loudnessNormEnabled,
                                    bassBoostStrength = prefs.bassBoostStrength,
                                    onCollapse = {
                                        haptics.trigger(HapticCue.SHEET_CLOSE)
                                        viewModel.setPlayerExpanded(false)
                                    },
                                    onLiveDismissProgress = { frac ->
                                        liveDismissFraction = frac
                                    },
                                    onTogglePlayPause = {
                                        haptics.trigger(if (playback.isPlaying) HapticCue.PAUSE else HapticCue.PLAY)
                                        viewModel.togglePlayPause()
                                    },
                                    onSkipNext = {
                                        haptics.trigger(HapticCue.SKIP)
                                        viewModel.skipNext()
                                    },
                                    onSkipPrevious = {
                                        haptics.trigger(HapticCue.SKIP)
                                        viewModel.skipPrevious()
                                    },
                                    onSeekTo = { viewModel.seekTo(it) },
                                    onToggleShuffle = {
                                        haptics.trigger(HapticCue.TOGGLE)
                                        viewModel.toggleShuffle()
                                    },
                                    onCycleRepeat = {
                                        haptics.trigger(HapticCue.TOGGLE)
                                        viewModel.cycleRepeatMode()
                                    },
                                    onToggleFavorite = { viewModel.toggleFavorite(activeTrack) },
                                    onToggleAnimatedBanner = { viewModel.setAnimatedBannerEnabled(!prefs.animatedBannerEnabled) },
                                    onSelectLyricStyle = {
                                        haptics.trigger(HapticCue.TAP)
                                        viewModel.setLyricStyle(it)
                                    },
                                    onToggleLyricsBackdropBlur = {
                                        haptics.trigger(HapticCue.TOGGLE)
                                        viewModel.setLyricsBackdropBlur(!prefs.lyricsBackdropBlur)
                                    },
                                    onDownloadOrDelete = {
                                        haptics.trigger(HapticCue.TAP)
                                        if (isDl) viewModel.deleteOfflineDownload(activeTrack.id)
                                        else viewModel.downloadTrackOffline(activeTrack)
                                    },
                                    onAddToPlaylist = {
                                        haptics.trigger(HapticCue.TAP)
                                        playlistTargetTrack = activeTrack
                                    },
                                    onJumpQueue = {
                                        haptics.trigger(HapticCue.TAP)
                                        viewModel.jumpToQueueIndex(it)
                                    },
                                    onRemoveQueue = {
                                        haptics.trigger(HapticCue.TAP)
                                        viewModel.removeFromQueue(it)
                                    },
                                    onSelectRadioMode = { viewModel.setRadioTunerMode(it) },
                                    onSelectEqPreset = {
                                        haptics.trigger(HapticCue.TAP)
                                        viewModel.setEqPreset(it)
                                    },
                                    onToggleEqEnabled = { viewModel.setEqEnabled(it) },
                                    onUpdateEqBands = { bands, name, en -> viewModel.setEqBands(bands, name, en) },
                                    onToggleLoudnessNorm = { viewModel.setLoudnessNormEnabled(it) },
                                    onChangeBassBoost = { viewModel.setBassBoost(it) },
                                    onSetSleepTimer = {
                                        haptics.trigger(HapticCue.TOGGLE)
                                        viewModel.setSleepTimer(it)
                                    }
                                )
                            }
                        }
                    }

                    // Sleek Frosted Liquid Glass Toast always floating cleanly above BOTH Shell and Full Player
                    AnimatedVisibility(
                        visible = activeToast != null,
                        enter = slideInVertically(
                            initialOffsetY = { -it },
                            animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f)
                        ) + fadeIn(tween(200)) + scaleIn(initialScale = 0.92f, animationSpec = spring(dampingRatio = 0.74f, stiffness = 420f)),
                        exit = slideOutVertically(targetOffsetY = { -it }, animationSpec = tween(180)) + fadeOut(tween(160)),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .zIndex(20f)
                            .padding(top = 56.dp)
                    ) {
                        activeToast?.let {
                            Box(
                                modifier = Modifier.clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { activeToast = null }
                            ) {
                                AuralisGlassToast(message = it)
                            }
                        }
                    }

                    optionsTrack?.let { tr ->
                        val isFav = tr.id in favoriteIds
                        val isDl = tr.id in downloadedIds || !tr.localDownloadPath.isNullOrBlank()
                        TrackOptionsBottomSheet(
                            track = tr,
                            isFavorite = isFav,
                            isDownloaded = isDl,
                            onDismiss = { optionsTrack = null },
                            onPlayNext = { viewModel.addToQueueNext(tr) },
                            onToggleFavorite = { viewModel.toggleFavorite(tr) },
                            onAddToPlaylist = { playlistTargetTrack = tr },
                            onDownloadOrDelete = {
                                if (isDl) viewModel.deleteOfflineDownload(tr.id)
                                else viewModel.downloadTrackOffline(tr)
                            }
                        )
                    }

                    playlistTargetTrack?.let { tr ->
                        AddToPlaylistBottomSheet(
                            track = tr,
                            playlists = playlists,
                            onDismiss = { playlistTargetTrack = null },
                            onSelectPlaylist = { pl -> viewModel.addTrackToPlaylist(pl.id, pl.name, tr) },
                            onCreatePlaylist = { name -> viewModel.createPlaylist(name) }
                        )
                    }

                    if (showConnectSheet) {
                        AuralisConnectBottomSheet(
                            savedUrl = prefs.lastConnectUrl,
                            uiState = connectState,
                            onConnect = { url -> viewModel.startConnectSession(url) },
                            onDisconnect = { viewModel.stopConnectSession() },
                            onCommand = { type, value -> viewModel.sendConnectCommand(type, value) },
                            onDismiss = {
                                viewModel.stopConnectSession()
                                showConnectSheet = false
                            }
                        )
                    }

                    // Choreographed cold-start launch emblem flight into Home header
                    AuralisLaunchIntroOverlay(state = launchState)
                }
            }
        }

        // Top-most Online Force Update / Optional Update Gate (covers both Onboarding & App Shell)
        AppUpdateGateOverlay(
            state = updateState,
            onStartUpdate = { viewModel.startAppUpdate(appContext) },
            onDismissOptional = { viewModel.dismissOptionalUpdate() },
            onOpenBrowserFallback = { viewModel.openFallbackUpdateUrl(appContext) },
            modifier = Modifier.zIndex(50f)
        )
        }
        }
    }
}
