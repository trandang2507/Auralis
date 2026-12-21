package com.auralis.music.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.LibraryAdd
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auralis.music.data.model.PlaylistSummary
import com.auralis.music.data.model.Track
import com.auralis.music.data.remote.ImportDestination
import com.auralis.music.data.remote.ImportPlatform
import com.auralis.music.data.remote.ImportProgressState
import com.auralis.music.ui.components.CreatePlaylistDialog
import com.auralis.music.ui.components.MusicImportModalSheet
import com.auralis.music.ui.components.PlatformBrandBadge
import com.auralis.music.ui.components.TrackArtwork
import com.auralis.music.ui.components.TrackRowItem
import com.auralis.music.ui.effects.HapticCue
import com.auralis.music.ui.effects.LocalAuralisHaptics
import com.auralis.music.ui.effects.SpringPressable
import com.auralis.music.ui.theme.LocalAuralisColors
import kotlinx.coroutines.flow.StateFlow

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LibraryScreen(
    favorites: List<Track>,
    playlists: List<PlaylistSummary>,
    localTracks: List<Track>,
    downloads: List<Track>,
    history: List<Track>,
    mostListened: List<Track> = emptyList(),
    profilePicPath: String,
    hasAudioPermission: Boolean,
    isScanningLocal: Boolean,
    activeTrackId: String?,
    isPlaying: Boolean,
    activeDownloads: Map<String, Float>,
    bottomContentPadding: Dp,
    initialSubTab: Int = 0,
    importState: ImportProgressState = ImportProgressState(),
    onStartImport: (rawInput: String, customPlaylistName: String, destination: ImportDestination, platform: ImportPlatform) -> Unit = { _, _, _, _ -> },
    onResetImportState: () -> Unit = {},
    onOpenProfile: () -> Unit,
    observePlaylistTracks: (Long) -> StateFlow<List<Track>>,
    onRequestAudioPermission: () -> Unit,
    onRescanLocal: () -> Unit,
    onCreatePlaylist: (String) -> Unit,
    onDeletePlaylist: (Long) -> Unit,
    onPlayTracks: (List<Track>, Int) -> Unit,
    onPlayTrackRadio: (Track) -> Unit = { onPlayTracks(listOf(it), 0) },
    onTrackMore: (Track) -> Unit
) {
    val ext = LocalAuralisColors.current
    val haptics = LocalAuralisHaptics.current
    var selectedSubTab by remember(initialSubTab) { mutableIntStateOf(initialSubTab) }
    var openedPlaylist by remember { mutableStateOf<PlaylistSummary?>(null) }
    var showCreatePlaylist by remember { mutableStateOf(false) }
    var showImportSheet by remember { mutableStateOf(false) }
    var filterQuery by remember { mutableStateOf("") }

    fun List<Track>.applyFilter(): List<Track> {
        val q = filterQuery.trim()
        if (q.isEmpty()) return this
        return filter { it.title.contains(q, true) || it.displayArtist.contains(q, true) }
    }

    val subTabs = listOf(
        "Yêu thích (${favorites.size})",
        "Playlist (${playlists.size})",
        "Trên máy (${localTracks.size})",
        "Đã tải (${downloads.size})",
        "Lịch sử",
        "Hay nghe (${mostListened.size})"
    )

    if (openedPlaylist != null) {
        val pl = openedPlaylist!!
        val plTracks by remember(pl.id) { observePlaylistTracks(pl.id) }.collectAsState()
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = bottomContentPadding)
        ) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { openedPlaylist = null }) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Quay lại")
                        }
                        Text(pl.name, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                        IconButton(onClick = {
                            onDeletePlaylist(pl.id)
                            openedPlaylist = null
                        }) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Xóa playlist", tint = MaterialTheme.colorScheme.error)
                        }
                    }
                    if (plTracks.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        PlayShuffleActionBar(
                            onPlayAll = { onPlayTracks(plTracks, 0) },
                            onShuffleAll = { onPlayTracks(plTracks.shuffled(), 0) }
                        )
                    }
                }
            }
            if (plTracks.isEmpty()) {
                item {
                    EmptyLibraryCard(
                        title = "Playlist chưa có bài hát",
                        subtitle = "Nhấn biểu tượng ⋮ ở bất kỳ bài hát nào để thêm vào playlist này."
                    )
                }
            } else {
                itemsIndexed(plTracks, key = { _, t -> "pl_${pl.id}_${t.id}" }) { idx, track ->
                    TrackRowItem(
                        track = track,
                        isActive = track.id == activeTrackId,
                        isPlaying = isPlaying,
                        downloadProgress = activeDownloads[track.id],
                        onClick = { onPlayTracks(plTracks, idx) },
                        onMoreClick = { onTrackMore(track) },
                        modifier = Modifier.padding(horizontal = 8.dp)
                    )
                }
            }
        }
        return
    }

    val libListState = rememberLazyListState()
    val libScrolled by remember {
        derivedStateOf {
            libListState.firstVisibleItemIndex > 0 || libListState.firstVisibleItemScrollOffset > 36
        }
    }

    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = libListState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = statusBarTop + 128.dp, bottom = bottomContentPadding)
        ) {
        // Emochy Wrapped Multi-Row Capsule Filter Chips
        item(key = "lib_tabs") {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 22.dp, end = 22.dp, top = 2.dp, bottom = 14.dp)
            ) {
                subTabs.forEachIndexed { idx, label ->
                    val selected = selectedSubTab == idx
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (selected) ext.chipSelectedBg else ext.chipFill)
                            .border(0.65.dp, if (selected) ext.chipSelectedBg else ext.chromeHairline, RoundedCornerShape(50))
                            .clickable {
                                haptics.trigger(HapticCue.TAP)
                                selectedSubTab = idx
                            }
                            .padding(horizontal = 16.dp, vertical = 9.dp)
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) ext.chipSelectedFg else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        // Compact "Nhập nhạc từ Spotify, Apple Music, YouTube, Tidal..." banner card right inside Library
        item(key = "lib_import_banner") {
            SpringPressable(
                onClick = {
                    haptics.trigger(HapticCue.SHEET_OPEN)
                    showImportSheet = true
                },
                shape = RoundedCornerShape(18.dp),
                pressedScale = 0.97f,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 22.dp, end = 22.dp, bottom = 12.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (ext.isDark) Color(0xFF19191E) else Color(0xFFF0F0F7))
                        .border(0.7.dp, ext.chromeHairline, RoundedCornerShape(18.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Mini overlapping platform icon preview strip (Spotify + Apple + YouTube Music)
                    Row(horizontalArrangement = Arrangement.spacedBy((-8).dp)) {
                        PlatformBrandBadge(platform = ImportPlatform.SPOTIFY, size = 28.dp)
                        PlatformBrandBadge(platform = ImportPlatform.APPLE_MUSIC, size = 28.dp)
                        PlatformBrandBadge(platform = ImportPlatform.YOUTUBE_MUSIC, size = 28.dp)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Nhập nhạc từ nguồn khác",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Spotify, Apple Music, YouTube, Tidal & liên kết",
                            style = MaterialTheme.typography.bodySmall,
                            color = ext.subtleText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        imageVector = Icons.Rounded.LibraryAdd,
                        contentDescription = "Nhập nhạc",
                        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        when (selectedSubTab) {
            0 -> {
                val list = favorites.applyFilter()
                if (list.isEmpty()) {
                    item {
                        EmptyLibraryCard(
                            title = if (filterQuery.isBlank()) "Chưa có bài hát yêu thích" else "Không tìm thấy kết quả",
                            subtitle = "Chạm đúp bìa album hoặc chạm biểu tượng trái tim khi nghe nhạc để lưu lại."
                        )
                    }
                } else {
                    item {
                        PlayShuffleActionBar(
                            onPlayAll = { onPlayTracks(list, 0) },
                            onShuffleAll = { onPlayTracks(list.shuffled(), 0) },
                            modifier = Modifier.padding(horizontal = 22.dp, vertical = 6.dp)
                        )
                    }
                    itemsIndexed(list, key = { _, t -> "fav_${t.id}" }) { idx, track ->
                        TrackRowItem(
                            track = track,
                            isActive = track.id == activeTrackId,
                            isPlaying = isPlaying,
                            downloadProgress = activeDownloads[track.id],
                            onClick = { onPlayTracks(list, idx) },
                            onMoreClick = { onTrackMore(track) },
                            modifier = Modifier.padding(horizontal = 10.dp)
                        )
                    }
                }
            }

            1 -> {
                val filteredPlaylists = if (filterQuery.isBlank()) playlists
                else playlists.filter { it.name.contains(filterQuery.trim(), true) }
                if (filteredPlaylists.isEmpty()) {
                    item {
                        EmptyLibraryCard(
                            title = "Chưa có playlist riêng",
                            subtitle = "Nhấn dấu + góc trên để tạo bộ sưu tập âm nhạc của riêng bạn."
                        )
                    }
                } else {
                    val rows = filteredPlaylists.chunked(2)
                    itemsIndexed(rows, key = { idx, _ -> "pl_grid_$idx" }) { _, rowItems ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 22.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            rowItems.forEach { pl ->
                                SpringPressable(
                                    onClick = { openedPlaylist = pl },
                                    shape = RoundedCornerShape(16.dp),
                                    pressedScale = 0.95f,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Column {
                                        TrackArtwork(
                                            artworkUrl = pl.coverUrl,
                                            contentDescription = pl.name,
                                            size = 160.dp,
                                            cornerRadius = 16.dp,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .aspectRatio(1f)
                                        )
                                        Spacer(Modifier.height(8.dp))
                                        Text(
                                            text = pl.name,
                                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${pl.trackCount} bài hát",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = ext.subtleText
                                        )
                                    }
                                }
                            }
                            if (rowItems.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }

            2 -> {
                if (!hasAudioPermission) {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 22.dp, vertical = 12.dp)
                                .clip(RoundedCornerShape(22.dp))
                                .background(ext.cardSurface)
                                .border(0.65.dp, ext.chromeHairline, RoundedCornerShape(22.dp))
                                .padding(22.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(Icons.Rounded.FolderOpen, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(36.dp))
                            Spacer(Modifier.height(10.dp))
                            Text("Cho phép đọc nhạc trên máy", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Auralis cần quyền đọc tệp âm thanh để quét MP3, FLAC, M4A, WAV trong bộ nhớ máy.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = ext.subtleText
                            )
                            Spacer(Modifier.height(14.dp))
                            SpringPressable(onClick = onRequestAudioPermission, shape = RoundedCornerShape(50)) {
                                Box(
                                    modifier = Modifier
                                        .background(ext.chipSelectedBg)
                                        .padding(horizontal = 22.dp, vertical = 11.dp)
                                ) {
                                    Text("Cấp quyền & Quét nhạc", color = ext.chipSelectedFg, style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    }
                } else {
                    val list = localTracks.applyFilter()
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 22.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (list.isNotEmpty()) {
                                PlayShuffleActionBar(
                                    onPlayAll = { onPlayTracks(list, 0) },
                                    onShuffleAll = { onPlayTracks(list.shuffled(), 0) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            IconButton(onClick = onRescanLocal) {
                                Icon(Icons.Rounded.Refresh, contentDescription = "Quét lại", tint = MaterialTheme.colorScheme.onBackground)
                            }
                        }
                    }
                    if (list.isEmpty() && !isScanningLocal) {
                        item {
                            EmptyLibraryCard(
                                title = "Chưa thấy tệp nhạc trên thiết bị",
                                subtitle = "Sao chép file MP3/FLAC/M4A vào thư mục Music hoặc Download rồi nhấn quét lại."
                            )
                        }
                    } else {
                        itemsIndexed(list, key = { _, t -> "loc_${t.id}" }) { idx, track ->
                            TrackRowItem(
                                track = track,
                                isActive = track.id == activeTrackId,
                                isPlaying = isPlaying,
                                onClick = { onPlayTracks(list, idx) },
                                onMoreClick = { onTrackMore(track) },
                                modifier = Modifier.padding(horizontal = 10.dp)
                            )
                        }
                    }
                }
            }

            3 -> {
                val list = downloads.applyFilter()
                if (list.isEmpty()) {
                    item {
                        EmptyLibraryCard(
                            title = "Chưa có bài hát tải offline",
                            subtitle = "Nhấn biểu tượng tải xuống trên màn hình phát nhạc để nghe không cần mạng."
                        )
                    }
                } else {
                    item {
                        PlayShuffleActionBar(
                            onPlayAll = { onPlayTracks(list, 0) },
                            onShuffleAll = { onPlayTracks(list.shuffled(), 0) },
                            modifier = Modifier.padding(horizontal = 22.dp, vertical = 6.dp)
                        )
                    }
                    itemsIndexed(list, key = { _, t -> "dl_${t.id}" }) { idx, track ->
                        TrackRowItem(
                            track = track,
                            isActive = track.id == activeTrackId,
                            isPlaying = isPlaying,
                            onClick = { onPlayTracks(list, idx) },
                            onMoreClick = { onTrackMore(track) },
                            modifier = Modifier.padding(horizontal = 10.dp)
                        )
                    }
                }
            }

            4 -> {
                val list = history.applyFilter()
                if (list.isEmpty()) {
                    item {
                        EmptyLibraryCard(
                            title = "Lịch sử phát trống",
                            subtitle = "Các bài hát bạn vừa nghe sẽ tự động hiển thị tại đây."
                        )
                    }
                } else {
                    itemsIndexed(list, key = { _, t -> "hist_${t.id}" }) { _, track ->
                        TrackRowItem(
                            track = track,
                            isActive = track.id == activeTrackId,
                            isPlaying = isPlaying,
                            downloadProgress = activeDownloads[track.id],
                            onClick = { onPlayTrackRadio(track) },
                            onMoreClick = { onTrackMore(track) },
                            modifier = Modifier.padding(horizontal = 10.dp)
                        )
                    }
                }
            }

            else -> {
                val list = mostListened.applyFilter()
                if (list.isEmpty()) {
                    item {
                        EmptyLibraryCard(
                            title = "Chưa có bài hát Hay nghe",
                            subtitle = "Chỉ những bài bạn nghe trọn từ 75% thời lượng trở lên mới được tính vào Hay nghe."
                        )
                    }
                } else {
                    item {
                        PlayShuffleActionBar(
                            onPlayAll = { onPlayTracks(list, 0) },
                            onShuffleAll = { onPlayTracks(list.shuffled(), 0) },
                            modifier = Modifier.padding(horizontal = 22.dp, vertical = 6.dp)
                        )
                    }
                    itemsIndexed(list, key = { _, t -> "top_${t.id}" }) { idx, track ->
                        TrackRowItem(
                            track = track,
                            isActive = track.id == activeTrackId,
                            isPlaying = isPlaying,
                            downloadProgress = activeDownloads[track.id],
                            onClick = { onPlayTracks(list, idx) },
                            onMoreClick = { onTrackMore(track) },
                            modifier = Modifier.padding(horizontal = 10.dp)
                        )
                    }
                }
            }
        }
        }

        // Pinned Sticky Glass Library Search Header
        val pageBg = MaterialTheme.colorScheme.background
        val libScrimAlpha by animateFloatAsState(
            targetValue = if (libScrolled) 0.94f else 0f,
            animationSpec = spring(stiffness = 380f),
            label = "libStickyScrim"
        )
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        0.0f to pageBg.copy(alpha = libScrimAlpha),
                        0.80f to pageBg.copy(alpha = libScrimAlpha * 0.90f),
                        1.0f to Color.Transparent
                    )
                )
                .statusBarsPadding()
                .padding(horizontal = 22.dp, vertical = 10.dp)
        ) {
            AnimatedVisibility(
                visible = !libScrolled,
                enter = expandVertically(spring(stiffness = 420f)) + fadeIn(),
                exit = shrinkVertically(spring(stiffness = 420f)) + fadeOut()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Thư viện",
                        style = MaterialTheme.typography.displaySmall.copy(
                            fontSize = 36.sp,
                            fontWeight = FontWeight.ExtraBold
                        ),
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(ext.chipFill)
                                .clickable {
                                    haptics.trigger(HapticCue.SHEET_OPEN)
                                    showImportSheet = true
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.LibraryAdd, contentDescription = "Nhập nhạc từ nguồn khác", tint = MaterialTheme.colorScheme.onBackground, modifier = Modifier.size(19.dp))
                        }
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(ext.chipFill)
                                .clickable {
                                    haptics.trigger(HapticCue.TAP)
                                    showCreatePlaylist = true
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "Tạo playlist", tint = MaterialTheme.colorScheme.onBackground, modifier = Modifier.size(21.dp))
                        }
                        CompactAvatarButton(
                            profilePicPath = profilePicPath,
                            onClick = {
                                haptics.trigger(HapticCue.TAP)
                                onOpenProfile()
                            }
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                        .clip(RoundedCornerShape(50))
                        .background(
                            if (libScrolled) ext.chromeFill
                            else if (ext.isDark) Color(0xFF161619) else Color(0xFFEBEBF2)
                        )
                        .border(0.65.dp, if (libScrolled) ext.chromeHairline else Color.Transparent, RoundedCornerShape(50))
                        .padding(horizontal = 18.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        if (filterQuery.isEmpty()) {
                            Text(
                                text = "Tìm trong thư viện của bạn",
                                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp),
                                color = ext.subtleText.copy(alpha = 0.78f)
                            )
                        }
                        BasicTextField(
                            value = filterQuery,
                            onValueChange = { filterQuery = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(
                                fontSize = 15.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (filterQuery.isNotEmpty()) {
                        IconButton(onClick = { filterQuery = "" }, modifier = Modifier.size(26.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = "Xóa", tint = ext.subtleText, modifier = Modifier.size(17.dp))
                        }
                    }
                }

                AnimatedVisibility(visible = libScrolled) {
                    CompactAvatarButton(
                        profilePicPath = profilePicPath,
                        onClick = {
                            haptics.trigger(HapticCue.TAP)
                            onOpenProfile()
                        }
                    )
                }
            }
        }
    }

    if (showCreatePlaylist) {
        CreatePlaylistDialog(
            onDismiss = { showCreatePlaylist = false },
            onConfirm = { name ->
                onCreatePlaylist(name)
                showCreatePlaylist = false
            }
        )
    }

    if (showImportSheet) {
        MusicImportModalSheet(
            importState = importState,
            onStartImport = onStartImport,
            onResetImportState = onResetImportState,
            onPlayImported = { tracks ->
                if (tracks.isNotEmpty()) onPlayTracks(tracks, 0)
            },
            onDismiss = { showImportSheet = false }
        )
    }
}

@Composable
private fun PlayShuffleActionBar(
    onPlayAll: () -> Unit,
    onShuffleAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ext = LocalAuralisColors.current
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SpringPressable(onClick = onPlayAll, shape = RoundedCornerShape(50), modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ext.chipSelectedBg)
                    .padding(vertical = 11.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.PlayArrow, null, tint = ext.chipSelectedFg, modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(6.dp))
                Text("Phát tất cả", color = ext.chipSelectedFg, style = MaterialTheme.typography.labelLarge)
            }
        }
        SpringPressable(onClick = onShuffleAll, shape = RoundedCornerShape(50), modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ext.chipFill)
                    .padding(vertical = 11.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Shuffle, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Trộn bài", color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun EmptyLibraryCard(title: String, subtitle: String) {
    val ext = LocalAuralisColors.current
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 22.dp, vertical = 14.dp)
            .clip(shape)
            .background(ext.cardSurface)
            .border(0.65.dp, ext.chromeHairline, shape)
            .padding(22.dp)
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(6.dp))
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = ext.subtleText)
    }
}
