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
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.NorthWest
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.auralis.music.data.model.Track
import com.auralis.music.data.remote.MoodGenreGroup
import com.auralis.music.data.remote.MoodGenreItem
import com.auralis.music.data.remote.SearchSuggestionsResult
import com.auralis.music.ui.components.ShimmerTrackRow
import com.auralis.music.ui.components.TrackArtwork
import com.auralis.music.ui.components.TrackRowItem
import com.auralis.music.ui.effects.HapticCue
import com.auralis.music.ui.effects.LocalAuralisHaptics
import com.auralis.music.ui.effects.SpringPressable
import com.auralis.music.ui.theme.LocalAuralisColors
import java.io.File

private data class MoodTileSpec(val title: String, val query: String, val tint: Color)

private val MoodMomentsTiles = listOf(
    MoodTileSpec("Chill", "Lofi chill relax beats", Color(0xFF5A6B88)),
    MoodTileSpec("Di chuyển", "Nhạc lái xe chill upbeat", Color(0xFF7D6B2A)),
    MoodTileSpec("Năng lượng", "Energize workout pop hits", Color(0xFF756544)),
    MoodTileSpec("Vui vẻ", "Feel good indie sunshine", Color(0xFF476953)),
    MoodTileSpec("Tập trung", "Focus study lofi piano", Color(0xFF565B63)),
    MoodTileSpec("Gaming", "Gaming EDM phonk bass", Color(0xFF5B5568)),
    MoodTileSpec("Tiệc tùng", "Party dance remix club", Color(0xFF6B5085)),
    MoodTileSpec("Lãng mạn", "Nhạc tình yêu ballad acoustic", Color(0xFF833A3E))
)

private val GenreTiles = listOf(
    MoodTileSpec("V-Pop", "V-Pop bảng xếp hạng hot", Color(0xFF3E6152)),
    MoodTileSpec("Rap Việt", "Rap Việt hip hop trending", Color(0xFF885337)),
    MoodTileSpec("Ballad", "Nhạc ballad Việt buồn hay nhất", Color(0xFF4B4978)),
    MoodTileSpec("US-UK", "Top US UK pop billboard", Color(0xFF7B3E5A)),
    MoodTileSpec("K-Pop", "K-Pop top trending 2026", Color(0xFF2D657A)),
    MoodTileSpec("Acoustic", "Acoustic guitar mộc chill", Color(0xFF6A6238))
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
    query: String,
    onlineResults: List<Track>,
    suggestions: SearchSuggestionsResult = SearchSuggestionsResult(),
    isSearchSubmitted: Boolean = false,
    moodGenreGroups: List<MoodGenreGroup> = emptyList(),
    localTracks: List<Track>,
    recentSearches: List<String>,
    coverPool: List<String>,
    profilePicPath: String,
    isSearching: Boolean,
    activeTrackId: String?,
    isPlaying: Boolean,
    activeDownloads: Map<String, Float>,
    bottomContentPadding: Dp,
    onOpenProfile: () -> Unit,
    onQueryChange: (String) -> Unit,
    onSubmitSearch: (String) -> Unit,
    onSelectCategory: (MoodGenreItem) -> Unit = { onSubmitSearch(it.label) },
    onClearRecent: () -> Unit,
    onPlayTracks: (List<Track>, Int) -> Unit,
    onPlayTrackRadio: (Track) -> Unit = { onPlayTracks(listOf(it), 0) },
    onTrackMore: (Track) -> Unit
) {
    val ext = LocalAuralisColors.current
    val haptics = LocalAuralisHaptics.current
    val focusManager = LocalFocusManager.current
    var scopeTab by remember { mutableIntStateOf(0) }

    val listState = rememberLazyListState()
    val isScrolled by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 36
        }
    }
    val headerBgAlpha by animateFloatAsState(
        targetValue = if (isScrolled) 0.94f else 0f,
        animationSpec = spring(stiffness = 420f),
        label = "stickySearchScrim"
    )

    val filteredLocal = remember(query, localTracks) {
        if (query.isBlank()) localTracks
        else localTracks.filter {
            it.title.contains(query, ignoreCase = true) ||
                it.artist.contains(query, ignoreCase = true) ||
                it.album.contains(query, ignoreCase = true)
        }
    }

    val showSuggestionsMode = query.isNotBlank() && !isSearchSubmitted
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val topListPadding = statusBarTop + if (query.isNotBlank() && isSearchSubmitted) 174.dp else 128.dp

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = topListPadding, bottom = bottomContentPadding)
        ) {
        if (query.isBlank()) {
            if (recentSearches.isNotEmpty()) {
                item(key = "recent_searches") {
                    Column(modifier = Modifier.padding(horizontal = 22.dp, vertical = 4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Gần đây",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            TextButton(onClick = onClearRecent) {
                                Text("Xóa hết", color = ext.subtleText, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            recentSearches.forEach { term ->
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(ext.chipFill)
                                        .clickable {
                                            haptics.trigger(HapticCue.TAP)
                                            onSubmitSearch(term)
                                        }
                                        .padding(horizontal = 14.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(Icons.Rounded.History, null, tint = ext.subtleText, modifier = Modifier.size(15.dp))
                                    Text(term, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
                                }
                            }
                        }
                    }
                }
            }

            if (moodGenreGroups.isNotEmpty()) {
                moodGenreGroups.forEachIndexed { gIdx, group ->
                    item(key = "ytm_group_${group.id}") {
                        val tiles = remember(group.items) {
                            group.items.map { item ->
                                val raw = item.colorArgb
                                val r = ((raw shr 16) and 0xFF).toInt()
                                val g = ((raw shr 8) and 0xFF).toInt()
                                val b = (raw and 0xFF).toInt()
                                val safeTint = if (r + g + b < 72) Color(0xFF5A7AC2) else Color(r, g, b)
                                MoodTileSpec(title = item.label, query = item.label, tint = safeTint) to item
                            }
                        }
                        MoodGridSection(
                            sectionTitle = group.title,
                            tiles = tiles.map { it.first },
                            coverPool = coverPool,
                            coverSeedOffset = gIdx * 11,
                            onSelect = { spec ->
                                haptics.trigger(HapticCue.TAP)
                                val matched = tiles.firstOrNull { it.first.title == spec.title }?.second
                                if (matched != null) onSelectCategory(matched) else onSubmitSearch(spec.query)
                            }
                        )
                    }
                }
            } else {
                // Offline / initial fallback Moods & Genres Grid
                item(key = "moods_and_moments") {
                    MoodGridSection(
                        sectionTitle = "Tâm trạng & khoảnh khắc",
                        tiles = MoodMomentsTiles,
                        coverPool = coverPool,
                        coverSeedOffset = 0,
                        onSelect = { spec ->
                            haptics.trigger(HapticCue.TAP)
                            onSubmitSearch(spec.query)
                        }
                    )
                }

                item(key = "genres_section") {
                    MoodGridSection(
                        sectionTitle = "Thể loại",
                        tiles = GenreTiles,
                        coverPool = coverPool,
                        coverSeedOffset = 7,
                        onSelect = { spec ->
                            haptics.trigger(HapticCue.TAP)
                            onSubmitSearch(spec.query)
                        }
                    )
                }
            }
        } else if (showSuggestionsMode) {
            // Real-time Autocomplete Suggestions + Instant Top Track Cards while typing!
            val suggestedTracks = (filteredLocal.take(2) + suggestions.tracks).distinctBy { it.id }.take(4)
            val matchingRecents = recentSearches
                .filter { it.contains(query.trim(), ignoreCase = true) && !it.equals(query.trim(), ignoreCase = true) }
                .take(3)
            val queryCompletions = (suggestions.queries + matchingRecents)
                .distinctBy { it.lowercase() }
                .take(8)

            if (suggestedTracks.isNotEmpty()) {
                item(key = "sug_tracks_head") {
                    Text(
                        text = "Bài hát gợi ý",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = ext.subtleText,
                        modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 4.dp, bottom = 6.dp)
                    )
                }
                itemsIndexed(suggestedTracks, key = { _, t -> "sug_t_${t.id}" }) { _, track ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 3.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(ext.cardSurface)
                            .border(0.6.dp, ext.chromeHairline, RoundedCornerShape(16.dp))
                            .clickable {
                                haptics.trigger(HapticCue.PLAY)
                                focusManager.clearFocus()
                                onPlayTrackRadio(track)
                            }
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        TrackArtwork(
                            artworkUrl = track.artworkUrl,
                            contentDescription = track.title,
                            size = 46.dp,
                            cornerRadius = 11.dp
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = track.title,
                                style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = track.displayArtist,
                                style = MaterialTheme.typography.bodySmall,
                                color = ext.subtleText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(ext.chipSelectedBg),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = "Phát ngay",
                                tint = ext.chipSelectedFg,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            if (queryCompletions.isNotEmpty()) {
                item(key = "sug_queries_head") {
                    Text(
                        text = "Gợi ý từ khóa",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = ext.subtleText,
                        modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 12.dp, bottom = 4.dp)
                    )
                }
                itemsIndexed(queryCompletions, key = { idx, q -> "sug_q_${idx}_$q" }) { _, term ->
                    val annotated = remember(term, query) {
                        val trimmed = query.trim()
                        val start = term.indexOf(trimmed, ignoreCase = true)
                        buildAnnotatedString {
                            if (start >= 0 && trimmed.isNotEmpty()) {
                                append(term.substring(0, start))
                                withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold)) {
                                    append(term.substring(start, start + trimmed.length))
                                }
                                append(term.substring(start + trimmed.length))
                            } else {
                                append(term)
                            }
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                haptics.trigger(HapticCue.TAP)
                                focusManager.clearFocus()
                                onSubmitSearch(term)
                            }
                            .padding(start = 22.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            tint = ext.subtleText,
                            modifier = Modifier.size(19.dp)
                        )
                        Text(
                            text = annotated,
                            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = {
                                haptics.trigger(HapticCue.TAP)
                                onQueryChange(term)
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.NorthWest,
                                contentDescription = "Điền từ khóa",
                                tint = ext.subtleText,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }
            }

            item(key = "sug_submit_all") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 10.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(ext.chipFill)
                        .clickable {
                            haptics.trigger(HapticCue.TAP)
                            focusManager.clearFocus()
                            onSubmitSearch(query)
                        }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Rounded.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(18.dp))
                    Text(
                        text = "Tìm tất cả kết quả cho \"${query.trim()}\"",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        } else if (scopeTab == 0) {
            if (isSearching && onlineResults.isEmpty()) {
                items(6) { ShimmerTrackRow() }
            } else if (onlineResults.isEmpty()) {
                item(key = "no_online_results") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(36.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Không tìm thấy bài hát phù hợp với \"$query\"",
                            style = MaterialTheme.typography.bodyLarge,
                            color = ext.subtleText
                        )
                    }
                }
            } else {
                val topResult = onlineResults.first()
                val remaining = onlineResults.drop(1)
                item(key = "sr_top_card_${topResult.id}") {
                    SearchTopResultCard(
                        track = topResult,
                        isActive = topResult.id == activeTrackId,
                        isPlaying = isPlaying,
                        onPlay = {
                            haptics.trigger(HapticCue.PLAY)
                            onPlayTrackRadio(topResult)
                        },
                        onMoreClick = { onTrackMore(topResult) },
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp)
                    )
                }
                if (remaining.isNotEmpty()) {
                    item(key = "sr_more_header") {
                        Text(
                            text = "Bài hát & Kết quả liên quan",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = ext.subtleText,
                            modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 10.dp, bottom = 4.dp)
                        )
                    }
                    itemsIndexed(remaining, key = { _, t -> "sr_${t.id}" }) { _, track ->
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
        } else {
            if (filteredLocal.isEmpty()) {
                item(key = "no_local_results") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(36.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Không có tệp nhạc trên máy khớp với \"$query\"",
                            style = MaterialTheme.typography.bodyLarge,
                            color = ext.subtleText
                        )
                    }
                }
            } else {
                itemsIndexed(filteredLocal, key = { _, t -> "sl_${t.id}" }) { idx, track ->
                    TrackRowItem(
                        track = track,
                        isActive = track.id == activeTrackId,
                        isPlaying = isPlaying,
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

        // Pinned Sticky Glass Search Header (Emochy-style collapsing title + pinned search pill & avatar!)
        val pageBg = MaterialTheme.colorScheme.background
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        0.0f to pageBg.copy(alpha = if (isScrolled) 0.96f else 0.0f),
                        0.78f to pageBg.copy(alpha = headerBgAlpha * 0.92f),
                        1.0f to Color.Transparent
                    )
                )
                .statusBarsPadding()
                .padding(horizontal = 22.dp, vertical = 10.dp)
        ) {
            AnimatedVisibility(
                visible = !isScrolled,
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
                        text = "Tìm kiếm",
                        style = MaterialTheme.typography.displaySmall.copy(
                            fontSize = 36.sp,
                            fontWeight = FontWeight.ExtraBold
                        ),
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    CompactAvatarButton(
                        profilePicPath = profilePicPath,
                        onClick = {
                            haptics.trigger(HapticCue.TAP)
                            onOpenProfile()
                        }
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Pinned frosted Search Pill
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(RoundedCornerShape(50))
                        .background(
                            if (isScrolled) ext.chromeFill
                            else if (ext.isDark) Color(0xFF161619) else Color(0xFFEBEBF2)
                        )
                        .border(0.65.dp, if (isScrolled) ext.chromeHairline else Color.Transparent, RoundedCornerShape(50))
                        .padding(horizontal = 18.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        if (query.isEmpty()) {
                            Text(
                                text = "Tìm bài hát, album, lời bài hát...",
                                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp),
                                color = ext.subtleText.copy(alpha = 0.78f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = onQueryChange,
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(
                                fontSize = 15.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = {
                                focusManager.clearFocus()
                                onSubmitSearch(query)
                            }),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { onQueryChange("") }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = "Xóa", tint = ext.subtleText, modifier = Modifier.size(18.dp))
                        }
                    } else {
                        Icon(Icons.Rounded.Search, contentDescription = null, tint = ext.subtleText.copy(alpha = 0.7f), modifier = Modifier.size(19.dp))
                    }
                }

                // When scrolled, avatar slides neatly beside the pinned search pill (just like Emochy Screenshot 15!)
                AnimatedVisibility(visible = isScrolled) {
                    CompactAvatarButton(
                        profilePicPath = profilePicPath,
                        onClick = {
                            haptics.trigger(HapticCue.TAP)
                            onOpenProfile()
                        }
                    )
                }
            }

            if (query.isNotBlank() && isSearchSubmitted) {
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("YouTube Music", "Trên máy (${filteredLocal.size})").forEachIndexed { i, title ->
                        val selected = scopeTab == i
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (selected) ext.chipSelectedBg else ext.chipFill)
                                .clickable {
                                    haptics.trigger(HapticCue.TAP)
                                    scopeTab = i
                                }
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (selected) ext.chipSelectedFg else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MoodGridSection(
    sectionTitle: String,
    tiles: List<MoodTileSpec>,
    coverPool: List<String>,
    coverSeedOffset: Int,
    onSelect: (MoodTileSpec) -> Unit
) {
    val ext = LocalAuralisColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 22.dp, vertical = 14.dp)
    ) {
        Text(
            text = sectionTitle,
            style = MaterialTheme.typography.titleLarge.copy(
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold
            ),
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(Modifier.height(10.dp))
        HorizontalDivider(color = ext.chromeHairline)
        Spacer(Modifier.height(14.dp))

        tiles.chunked(2).forEachIndexed { rowIdx, pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                pair.forEachIndexed { colIdx, spec ->
                    val baseIdx = coverSeedOffset + rowIdx * 2 + colIdx
                    val c1 = coverPool.getOrNull(baseIdx % coverPool.size.coerceAtLeast(1))
                    val c2 = coverPool.getOrNull((baseIdx + 3) % coverPool.size.coerceAtLeast(1))
                    EmochyMoodTile(
                        title = spec.title,
                        tint = spec.tint,
                        backCoverUrl = c2,
                        frontCoverUrl = c1,
                        onClick = { onSelect(spec) },
                        modifier = Modifier.weight(1f)
                    )
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}

/**
 * Emochy / Mochy signature 76dp Mood Tile with two overlapping tilted mini-album covers.
 */
@Composable
private fun EmochyMoodTile(
    title: String,
    tint: Color,
    backCoverUrl: String?,
    frontCoverUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ext = LocalAuralisColors.current
    val baseTile = if (ext.isDark) Color(0xFF151518) else Color(0xFF23232A)
    val startColor = Color(
        red = tint.red * 0.62f + baseTile.red * 0.38f,
        green = tint.green * 0.62f + baseTile.green * 0.38f,
        blue = tint.blue * 0.62f + baseTile.blue * 0.38f,
        alpha = 1f
    )
    val endColor = Color(
        red = tint.red * 0.25f + baseTile.red * 0.75f,
        green = tint.green * 0.25f + baseTile.green * 0.75f,
        blue = tint.blue * 0.25f + baseTile.blue * 0.75f,
        alpha = 1f
    )

    SpringPressable(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        pressedScale = 0.95f,
        modifier = modifier.height(76.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.horizontalGradient(listOf(startColor, endColor)))
        ) {
            // Two overlapping tilted mini covers on the right
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 2.dp)
                    .size(width = 82.dp, height = 76.dp)
            ) {
                TiltedMiniCover(url = backCoverUrl, rotation = -22f, offsetX = (-2).dp, offsetY = 4.dp, size = 44.dp)
                TiltedMiniCover(url = frontCoverUrl, rotation = -5f, offsetX = 28.dp, offsetY = 14.dp, size = 48.dp)
            }

            // Soft left-to-right readability veil so title stays crystal clear
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.horizontalGradient(
                            0.0f to startColor.copy(alpha = 0.86f),
                            0.48f to startColor.copy(alpha = 0.45f),
                            0.74f to Color.Transparent
                        )
                    )
            )

            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.02).em
                ),
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 13.dp, end = 64.dp)
            )
        }
    }
}

@Composable
private fun BoxScope.TiltedMiniCover(
    url: String?,
    rotation: Float,
    offsetX: Dp,
    offsetY: Dp,
    size: Dp
) {
    val density = LocalDensity.current
    Box(
        modifier = Modifier
            .align(Alignment.CenterStart)
            .size(size)
            .graphicsLayer {
                rotationZ = rotation
                translationX = with(density) { offsetX.toPx() }
                translationY = with(density) { offsetY.toPx() }
                shape = RoundedCornerShape(9.dp)
                clip = true
            }
            .background(Color(0xFF282830)),
        contentAlignment = Alignment.Center
    ) {
        if (!url.isNullOrBlank()) {
            TrackArtwork(artworkUrl = url, contentDescription = null, size = size, cornerRadius = 9.dp)
        } else {
            Icon(Icons.Rounded.MusicNote, null, tint = Color.White.copy(alpha = 0.25f), modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun SearchTopResultCard(
    track: Track,
    isActive: Boolean,
    isPlaying: Boolean,
    onPlay: () -> Unit,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ext = LocalAuralisColors.current
    val typeLabel = when {
        track.musicVideoType.equals("MUSIC_VIDEO_TYPE_ATV", ignoreCase = true) -> "Bài hát"
        track.musicVideoType.equals("MUSIC_VIDEO_TYPE_OMV", ignoreCase = true) -> "MV chính thức"
        else -> "Video"
    }
    val metaLine = buildList {
        add(typeLabel)
        if (track.album.isNotBlank()) add(track.album)
        if (track.playCountLabel.isNotBlank()) add(track.playCountLabel)
        if (track.durationMs > 0L) add(track.formattedDuration)
    }.joinToString(" • ")

    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = "KẾT QUẢ HÀNG ĐẦU",
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.08.em
            ),
            color = ext.subtleText,
            modifier = Modifier.padding(start = 4.dp, bottom = 8.dp)
        )
        SpringPressable(
            onClick = onPlay,
            shape = RoundedCornerShape(22.dp),
            pressedScale = 0.98f,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            MaterialTheme.colorScheme.primary.copy(alpha = if (ext.isDark) 0.16f else 0.10f),
                            ext.cardSurface
                        )
                    )
                )
                .border(
                    width = if (isActive) 1.2.dp else 0.7.dp,
                    color = if (isActive) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f) else ext.chromeHairline,
                    shape = RoundedCornerShape(22.dp)
                )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                TrackArtwork(
                    artworkUrl = track.artworkUrl,
                    contentDescription = track.title,
                    size = 76.dp,
                    cornerRadius = 15.dp
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = metaLine,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 17.sp,
                            fontWeight = FontWeight.ExtraBold
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = track.displayArtist,
                        style = MaterialTheme.typography.bodyMedium,
                        color = ext.subtleText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(ext.chipSelectedBg)
                                .clickable(onClick = onPlay)
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = "Phát",
                                tint = ext.chipSelectedFg,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = if (isActive && isPlaying) "Đang phát" else "Phát ngay",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = ext.chipSelectedFg
                            )
                        }
                        IconButton(onClick = onMoreClick, modifier = Modifier.size(30.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.MoreHoriz,
                                contentDescription = "Tùy chọn",
                                tint = ext.subtleText,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CompactAvatarButton(
    profilePicPath: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ext = LocalAuralisColors.current
    val model: Any? = remember(profilePicPath) {
        if (profilePicPath.isBlank()) null
        else File(profilePicPath).takeIf { it.exists() }
    }
    Box(
        modifier = modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(ext.chipFill)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (model != null) {
            AsyncImage(
                model = model,
                contentDescription = "Hồ sơ",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.Person,
                contentDescription = "Hồ sơ",
                tint = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.82f),
                modifier = Modifier.size(20.dp)
            )
        }
    }
}
