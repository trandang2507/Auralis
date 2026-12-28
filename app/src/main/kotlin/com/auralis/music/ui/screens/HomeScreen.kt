package com.auralis.music.ui.screens

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Size as CoilSize
import com.auralis.music.data.model.HomeSection
import com.auralis.music.data.model.Track
import com.auralis.music.data.remote.AnimatedBannerMedia
import com.auralis.music.playback.SmartRecommendationEngine
import com.auralis.music.ui.DefaultMoodFilters
import com.auralis.music.ui.MoodFilter
import com.auralis.music.ui.components.ShimmerTrackRow
import com.auralis.music.ui.components.SpeedDialSquareTile
import com.auralis.music.ui.components.TrackRowItem
import com.auralis.music.ui.components.TrackSquareCard
import com.auralis.music.ui.components.preloadHighResArtwork
import kotlin.math.abs
import com.auralis.music.ui.effects.AnimatedCoverBanner
import com.auralis.music.ui.effects.AuralisBrandHeader
import com.auralis.music.ui.effects.HapticCue
import com.auralis.music.ui.effects.LiquidGlassSurface
import com.auralis.music.ui.effects.LocalAuralisHaptics
import com.auralis.music.ui.effects.SpringPressable
import com.auralis.music.ui.effects.auralisLaunchRise
import com.auralis.music.ui.theme.LocalAuralisColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import java.util.Calendar

@Composable
fun HomeScreen(
    userName: String,
    sections: List<HomeSection>,
    history: List<Track>,
    mostListened: List<Track> = emptyList(),
    localTracks: List<Track>,
    isLoading: Boolean,
    selectedMood: MoodFilter,
    activeTrackId: String?,
    isPlaying: Boolean,
    activeDownloads: Map<String, Float>,
    bottomContentPadding: Dp,
    animatedBannerEnabled: Boolean = true,
    isHeroVisible: Boolean = true,
    resolveHeroBanner: suspend (Track) -> AnimatedBannerMedia? = { null },
    onSelectMood: (MoodFilter) -> Unit,
    onRefresh: () -> Unit,
    onToggleTheme: () -> Unit,
    onOpenSearch: () -> Unit,
    onPlayTracks: (List<Track>, Int) -> Unit,
    onPlayTrackRadio: (Track) -> Unit = { onPlayTracks(listOf(it), 0) },
    onTrackMore: (Track) -> Unit
) {
    val ext = LocalAuralisColors.current
    val haptics = LocalAuralisHaptics.current
    val greeting = remember(userName) {
        val base = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
            in 5..11 -> "Chào buổi sáng"
            in 12..17 -> "Chào buổi chiều"
            else -> "Chào buổi tối"
        }
        if (userName.isNotBlank()) "$base, ${userName.trim()}" else base
    }

    // Collect top 5 hero spotlight tracks: taste-first when personalized + freshest new drop
    val heroTracks = remember(sections, selectedMood.id) {
        SmartRecommendationEngine.selectHeroTracks(
            sections = sections,
            isNewReleasesMode = selectedMood.id == "new_releases",
            limit = 5
        )
    }

    // 3x3 Speed Dial square tiles: prefer genuinely most-completed songs, then recent history, then instant picks
    val speedDialSource = remember(mostListened, history, sections, selectedMood) {
        if (selectedMood.id != "all") emptyList()
        else if (mostListened.size >= 3) mostListened.take(6)
        else if (history.size >= 3) history.take(6)
        else sections.flatMap { it.tracks }.distinctBy { it.id }.drop(1).take(6)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = bottomContentPadding)
    ) {
        // 1. Emochy-style Full-Bleed Editorial Hero Carousel + Translucent Floating Header Bar
        item(key = "editorial_hero") {
            if (heroTracks.isNotEmpty()) {
                EditorialHeroHeader(
                    greeting = greeting,
                    heroTracks = heroTracks,
                    isDark = ext.isDark,
                    animatedBannerEnabled = animatedBannerEnabled,
                    isHeroVisible = isHeroVisible,
                    resolveHeroBanner = resolveHeroBanner,
                    onPlayHero = { idx ->
                        haptics.trigger(HapticCue.PLAY)
                        heroTracks.getOrNull(idx)?.let { onPlayTrackRadio(it) }
                    },
                    onOpenSearch = {
                        haptics.trigger(HapticCue.TAP)
                        onOpenSearch()
                    },
                    onToggleTheme = {
                        haptics.trigger(HapticCue.TOGGLE)
                        onToggleTheme()
                    }
                )
            } else {
                // Clean compact top bar while loading or offline
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 14.dp)
                ) {
                    HomeTopActionRow(
                        onHero = false,
                        isDark = ext.isDark,
                        onOpenSearch = {
                            haptics.trigger(HapticCue.TAP)
                            onOpenSearch()
                        },
                        onToggleTheme = {
                            haptics.trigger(HapticCue.TOGGLE)
                            onToggleTheme()
                        }
                    )
                    Spacer(Modifier.height(18.dp))
                    Text(
                        text = greeting,
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }
            }
        }

        // 2. Clean Borderless Monochrome Filter Pills (Apple Music / Emochy aesthetic)
        item(key = "moods") {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .auralisLaunchRise(1)
                    .padding(top = 8.dp, bottom = 10.dp)
            ) {
                items(DefaultMoodFilters, key = { it.id }) { mood ->
                    val selected = mood.id == selectedMood.id
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (selected) ext.chipSelectedBg else ext.chipFill)
                            .clickable {
                                haptics.trigger(HapticCue.TAP)
                                onSelectMood(mood)
                            }
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = mood.label,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) ext.chipSelectedFg else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        // 3. Emochy Signature 3x3 Speed Dial Square Tile Grid (Recently Played or Instant Picks)
        if (speedDialSource.size >= 3) {
            item(key = "speed_dial_grid") {
                Column(
                    modifier = Modifier
                        .auralisLaunchRise(2)
                        .padding(horizontal = 20.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = when {
                            mostListened.size >= 3 -> "HAY NGHE NHẤT"
                            history.size >= 3 -> "NGHE TIẾP GẦN ĐÂY"
                            else -> "CHỌN NHANH"
                        },
                        style = MaterialTheme.typography.labelSmall.copy(
                            letterSpacing = 0.08.em,
                            fontWeight = FontWeight.Bold
                        ),
                        color = ext.subtleText
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = when {
                            mostListened.size >= 3 -> "Bài bạn nghe trọn nhiều nhất"
                            history.size >= 3 -> "Quay lại giai điệu quen"
                            else -> "Mở ngay trong một chạm"
                        },
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Spacer(Modifier.height(12.dp))
                    speedDialSource.chunked(3).forEachIndexed { rowIdx, rowTracks ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            rowTracks.forEach { tr ->
                                SpeedDialSquareTile(
                                    track = tr,
                                    isActive = tr.id == activeTrackId,
                                    isPlaying = isPlaying,
                                    onClick = {
                                        haptics.trigger(HapticCue.PLAY)
                                        onPlayTrackRadio(tr)
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            repeat(3 - rowTracks.size) { Spacer(Modifier.weight(1f)) }
                        }
                        if (rowIdx == 0 && speedDialSource.size > 3) Spacer(Modifier.height(10.dp))
                    }
                }
            }
        }

        // 4. Loading Skeletons / Offline Card / Editorial Shelves
        if (isLoading && sections.isEmpty()) {
            items(6) { ShimmerTrackRow() }
        } else if (sections.isEmpty()) {
            item(key = "offline_banner") {
                LiquidGlassSurface(
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 16.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Chưa tải được bảng xếp hạng trực tuyến",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Kiểm tra kết nối mạng hoặc nghe nhạc offline đã lưu trên thiết bị.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = ext.subtleText
                        )
                        Spacer(Modifier.height(14.dp))
                        SpringPressable(onClick = onRefresh, shape = RoundedCornerShape(50)) {
                            Row(
                                modifier = Modifier
                                    .background(ext.chipSelectedBg)
                                    .padding(horizontal = 20.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Rounded.Refresh, null, tint = ext.chipSelectedFg, modifier = Modifier.size(18.dp))
                                Text("Thử tải lại", color = ext.chipSelectedFg, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }
        } else {
            sections.forEachIndexed { sIdx, section ->
                item(key = "sec_header_${section.id}") {
                    Column(
                        modifier = Modifier
                            .auralisLaunchRise((sIdx + 3).coerceAtMost(6))
                            .padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 10.dp)
                    ) {
                        if (section.subtitle.isNotBlank()) {
                            Text(
                                text = section.subtitle.uppercase(),
                                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.06.em),
                                color = ext.subtleText
                            )
                            Spacer(Modifier.height(2.dp))
                        }
                        Text(
                            text = section.title,
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                    }
                }

                if (sIdx % 2 == 0) {
                    item(key = "sec_carousel_${section.id}") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            itemsIndexed(section.tracks, key = { _, t -> "${section.id}_${t.id}" }) { idx, track ->
                                TrackSquareCard(
                                    track = track,
                                    isActive = track.id == activeTrackId,
                                    isPlaying = isPlaying,
                                    onClick = {
                                        haptics.trigger(HapticCue.PLAY)
                                        onPlayTrackRadio(track)
                                    },
                                    onMoreClick = { onTrackMore(track) }
                                )
                            }
                        }
                    }
                } else {
                    itemsIndexed(
                        items = section.tracks.take(6),
                        key = { _, t -> "${section.id}_row_${t.id}" }
                    ) { idx, track ->
                        TrackRowItem(
                            track = track,
                            isActive = track.id == activeTrackId,
                            isPlaying = isPlaying,
                            downloadProgress = activeDownloads[track.id],
                            onClick = {
                                haptics.trigger(HapticCue.PLAY)
                                onPlayTrackRadio(track)
                            },
                            onMoreClick = { onTrackMore(track) },
                            modifier = Modifier.padding(horizontal = 8.dp)
                        )
                    }
                }
            }
        }

        // 5. Local Device Tracks Strip if present
        if (localTracks.isNotEmpty() && selectedMood.id == "all") {
            item(key = "local_strip_header") {
                Column(modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 8.dp)) {
                    Text(
                        text = "TRÊN THIẾT BỊ",
                        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.08.em),
                        color = ext.subtleText
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "Nhạc sẵn có (${localTracks.size})",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }
            }
            itemsIndexed(localTracks.take(6), key = { _, t -> "home_local_${t.id}" }) { idx, track ->
                TrackRowItem(
                    track = track,
                    isActive = track.id == activeTrackId,
                    isPlaying = isPlaying,
                    onClick = { onPlayTracks(localTracks, idx) },
                    onMoreClick = { onTrackMore(track) },
                    modifier = Modifier.padding(horizontal = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun HomeTopActionRow(
    onHero: Boolean,
    isDark: Boolean,
    onOpenSearch: () -> Unit,
    onToggleTheme: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pillBg = if (onHero) Color.Black.copy(alpha = if (isDark) 0.36f else 0.44f)
    else if (isDark) Color.White.copy(alpha = 0.09f) else Color.Black.copy(alpha = 0.08f)
    val iconTint = if (onHero) Color.White else MaterialTheme.colorScheme.onBackground

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        AuralisBrandHeader(tintOnHero = onHero)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(pillBg),
                contentAlignment = Alignment.Center
            ) {
                IconButton(onClick = onOpenSearch, modifier = Modifier.fillMaxSize()) {
                    Icon(Icons.Rounded.Search, contentDescription = "Tìm kiếm", tint = iconTint, modifier = Modifier.size(20.dp))
                }
            }
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(pillBg),
                contentAlignment = Alignment.Center
            ) {
                IconButton(onClick = onToggleTheme, modifier = Modifier.fillMaxSize()) {
                    Icon(
                        imageVector = if (isDark) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                        contentDescription = "Chuyển Dark/Light Mode",
                        tint = iconTint,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        }
    }
}

/**
 * Emochy / Mochy-Music inspired full-bleed Editorial Hero Carousel:
 * edge-to-edge album artwork dissolving smoothly into the Obsidian / Porcelain canvas,
 * translucent frosted white "Phát ngay" stadium pill, and silky auto-advance.
 */
@Composable
private fun EditorialHeroHeader(
    greeting: String,
    heroTracks: List<Track>,
    isDark: Boolean,
    animatedBannerEnabled: Boolean,
    isHeroVisible: Boolean,
    resolveHeroBanner: suspend (Track) -> AnimatedBannerMedia?,
    onPlayHero: (Int) -> Unit,
    onOpenSearch: () -> Unit,
    onToggleTheme: () -> Unit
) {
    val context = LocalContext.current
    val bg = MaterialTheme.colorScheme.background
    val pagerState = rememberPagerState(pageCount = { heroTracks.size })
    val heroBannerCache = remember { mutableStateMapOf<String, AnimatedBannerMedia?>() }
    var activeHeroBanner by remember { mutableStateOf<AnimatedBannerMedia?>(null) }

    // Pre-warm all Hero covers into Coil RAM cache before the first touch -> 0ms paint, zero decode hitch
    LaunchedEffect(heroTracks) {
        heroTracks.forEach { track ->
            preloadHighResArtwork(context, track.artworkUrl)
        }
    }

    // Resolve motion banners strictly after pager settles (never mid-swipe) and cache per track ID
    LaunchedEffect(heroTracks, animatedBannerEnabled, isHeroVisible) {
        if (!animatedBannerEnabled || !isHeroVisible || heroTracks.isEmpty()) {
            activeHeroBanner = null
            return@LaunchedEffect
        }
        snapshotFlow { pagerState.settledPage to pagerState.isScrollInProgress }
            .distinctUntilChanged()
            .collectLatest { (settledPage, scrolling) ->
                if (scrolling) return@collectLatest
                val track = heroTracks.getOrNull(settledPage) ?: return@collectLatest
                if (heroBannerCache.containsKey(track.id)) {
                    activeHeroBanner = heroBannerCache[track.id]
                    return@collectLatest
                }
                delay(280L)
                if (pagerState.isScrollInProgress || pagerState.settledPage != settledPage) return@collectLatest
                val media = runCatching { resolveHeroBanner(track) }.getOrNull()
                heroBannerCache[track.id] = media
                if (!pagerState.isScrollInProgress && heroTracks.getOrNull(pagerState.settledPage)?.id == track.id) {
                    activeHeroBanner = media
                }
            }
    }

    // Gentle auto-advance that resets cleanly after manual swipes
    LaunchedEffect(heroTracks.size, pagerState.settledPage) {
        if (heroTracks.size <= 1) return@LaunchedEffect
        delay(8500L)
        if (!pagerState.isScrollInProgress) {
            val next = (pagerState.currentPage + 1) % heroTracks.size
            runCatching {
                pagerState.animateScrollToPage(
                    page = next,
                    animationSpec = tween(durationMillis = 650, easing = FastOutSlowInEasing)
                )
            }
        }
    }

    // Critically-damped snap spring: effortless flick, zero overshoot kick at the end of a swipe
    val heroFlingBehavior = PagerDefaults.flingBehavior(
        state = pagerState,
        snapPositionalThreshold = 0.24f,
        snapAnimationSpec = spring(
            dampingRatio = 0.90f,
            stiffness = 380f
        )
    )

    val topScrimBrush = remember(isDark) {
        Brush.verticalGradient(
            0f to Color.Black.copy(alpha = if (isDark) 0.62f else 0.56f),
            0.65f to Color.Black.copy(alpha = if (isDark) 0.24f else 0.20f),
            1f to Color.Transparent
        )
    }
    val bottomDissolveBrush = remember(bg, isDark) {
        if (isDark) {
            Brush.verticalGradient(
                0.28f to Color.Transparent,
                0.62f to Color.Black.copy(alpha = 0.58f),
                0.86f to bg.copy(alpha = 0.90f),
                0.96f to bg,
                1.00f to bg
            )
        } else {
            // Porcelain Light dissolve: never paint a dark band behind dark ink!
            // Starts lifting smoothly into pure luminous Pearl right behind the greeting & title
            // while keeping the upper 40% album artwork vivid and untouched.
            Brush.verticalGradient(
                0.18f to Color.Transparent,
                0.38f to bg.copy(alpha = 0.42f),
                0.50f to bg.copy(alpha = 0.84f),
                0.64f to bg.copy(alpha = 0.96f),
                0.78f to bg,
                1.00f to bg
            )
        }
    }
    val heroTextHalo = remember(bg, isDark) {
        if (isDark) {
            Shadow(color = Color.Black.copy(alpha = 0.45f), offset = Offset(0f, 1.5f), blurRadius = 8f)
        } else {
            Shadow(color = bg.copy(alpha = 0.92f), offset = Offset(0f, 1f), blurRadius = 10f)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(352.dp)
            .clipToBounds()
    ) {
        HorizontalPager(
            state = pagerState,
            key = { index -> heroTracks.getOrNull(index)?.id ?: index },
            beyondViewportPageCount = heroTracks.size.coerceAtMost(2),
            flingBehavior = heroFlingBehavior,
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
        ) { page ->
            val track = heroTracks[page]
            val isSettledPage by remember(page) {
                derivedStateOf { page == pagerState.settledPage && !pagerState.isScrollInProgress }
            }
            val matchedBanner = if (isSettledPage) activeHeroBanner?.takeIf { it.trackId == track.id } else null

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds()
                    .clickable { onPlayHero(page) }
            ) {
                // Single unified banner composable across ALL pages -> NEVER tears down/remounts when page settles!
                // Parallax & zoom are computed strictly inside graphicsLayer -> 0 recompositions per swipe frame!
                AnimatedCoverBanner(
                    artworkUrl = track.artworkUrl,
                    contentDescription = track.title,
                    animatedBanner = matchedBanner,
                    isPlaying = true,
                    playbackPositionMs = 0L,
                    isVisible = isHeroVisible && isSettledPage,
                    enabled = animatedBannerEnabled,
                    enableKenBurns = true,
                    crossfadeMs = 0,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val pageOffset = ((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction)
                                .coerceIn(-1f, 1f)
                            val absOffset = abs(pageOffset)
                            val zoom = 1.03f + 0.045f * absOffset
                            scaleX = zoom
                            scaleY = zoom
                            translationX = -pageOffset * size.width * 0.16f
                            alpha = 1f - 0.14f * absOffset
                        }
                )

                // Top readability vignette (for status bar + floating brand header)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(120.dp)
                        .background(topScrimBrush)
                )

                // Bottom velvety dissolve directly into the page canvas (Obsidian Dark or Porcelain Light)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(bottomDissolveBrush)
                )

                // Hero Content Overlay (bottom-left editorial typography + Emochy white play pill)
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 20.dp, bottom = 22.dp)
                        .graphicsLayer {
                            val pageOffset = ((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction)
                                .coerceIn(-1f, 1f)
                            translationX = pageOffset * size.width * 0.08f
                            alpha = (1f - abs(pageOffset) * 1.05f).coerceIn(0f, 1f)
                        }
                ) {
                    Text(
                        text = greeting.uppercase(),
                        style = MaterialTheme.typography.labelSmall.copy(
                            letterSpacing = 0.09.em,
                            fontWeight = FontWeight.Bold,
                            shadow = heroTextHalo
                        ),
                        color = if (isDark) Color.White.copy(alpha = 0.78f) else Color(0xFF1A1A22).copy(alpha = 0.86f)
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontSize = 26.sp,
                            lineHeight = 30.sp,
                            fontWeight = FontWeight.ExtraBold,
                            shadow = heroTextHalo
                        ),
                        color = if (isDark) Color.White else Color(0xFF0A0A0F),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(3.dp))
                    val heroSubtitle = if (track.album.startsWith("Mới • ")) {
                        "${track.displayArtist} · ${track.album}"
                    } else {
                        track.displayArtist
                    }
                    Text(
                        text = heroSubtitle,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            shadow = heroTextHalo
                        ),
                        color = if (isDark) Color.White.copy(alpha = 0.78f) else Color(0xFF343442),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(14.dp))
                    // Iconic Mochy Hero Play Stadium Pill
                    SpringPressable(
                        onClick = { onPlayHero(page) },
                        shape = RoundedCornerShape(50),
                        pressedScale = 0.93f
                    ) {
                        Row(
                            modifier = Modifier
                                .background(
                                    if (isDark) Color.White.copy(alpha = 0.90f)
                                    else Color(0xFF111114)
                                )
                                .padding(horizontal = 18.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = "Phát ngay",
                                tint = if (isDark) Color(0xFF121215) else Color.White,
                                modifier = Modifier.size(19.dp)
                            )
                            Text(
                                text = "Phát ngay",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                color = if (isDark) Color(0xFF121215) else Color.White
                            )
                        }
                    }
                }
            }
        }

        // Rock-steady pinned pager indicator dots aligned cleanly with the "Phát ngay" pill
        if (heroTracks.size > 1) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 20.dp, bottom = 22.dp)
                    .height(38.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                repeat(heroTracks.size) { dotIdx ->
                    val active = dotIdx == pagerState.currentPage
                    val dotWidth by animateDpAsState(
                        targetValue = if (active) 18.dp else 5.dp,
                        animationSpec = spring(dampingRatio = 0.86f, stiffness = 420f),
                        label = "heroDot"
                    )
                    Box(
                        modifier = Modifier
                            .height(5.dp)
                            .width(dotWidth)
                            .clip(CircleShape)
                            .background(
                                (if (isDark) Color.White else Color(0xFF111114))
                                    .copy(alpha = if (active) 0.94f else if (isDark) 0.28f else 0.34f)
                            )
                    )
                }
            }
        }

        // Floating Header Bar pinned neatly below status bar
        HomeTopActionRow(
            onHero = true,
            isDark = isDark,
            onOpenSearch = onOpenSearch,
            onToggleTheme = onToggleTheme,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp)
        )
    }
}
