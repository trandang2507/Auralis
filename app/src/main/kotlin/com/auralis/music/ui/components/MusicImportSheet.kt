package com.auralis.music.ui.components

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AddLink
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.auralis.music.data.model.Track
import com.auralis.music.data.remote.ImportDestination
import com.auralis.music.data.remote.ImportPlatform
import com.auralis.music.data.remote.ImportProgressState
import com.auralis.music.data.remote.MusicImporter
import com.auralis.music.ui.effects.HapticCue
import com.auralis.music.ui.effects.LocalAuralisHaptics
import com.auralis.music.ui.effects.SpringPressable
import com.auralis.music.ui.theme.LocalAuralisColors

/**
 * Emochy / Mochy-grade "Chọn nguồn" Music Importer Modal Sheet (used in Library).
 * Full Obsidian Dark & Porcelain Light parity with real cross-platform link & CSV/Text import.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MusicImportModalSheet(
    importState: ImportProgressState,
    onStartImport: (rawInput: String, customPlaylistName: String, destination: ImportDestination, platform: ImportPlatform) -> Unit,
    onResetImportState: () -> Unit,
    onPlayImported: (List<Track>) -> Unit,
    onDismiss: () -> Unit
) {
    val ext = LocalAuralisColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val sheetBg = if (ext.isDark) Color(0xFF18181A) else Color(0xFFFDFDFF)

    ModalBottomSheet(
        onDismissRequest = {
            if (!importState.isImporting) {
                onResetImportState()
                onDismiss()
            }
        },
        sheetState = sheetState,
        containerColor = sheetBg,
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 6.dp)
                    .width(46.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(if (ext.isDark) Color.White.copy(alpha = 0.28f) else Color.Black.copy(alpha = 0.18f))
            )
        }
    ) {
        MusicImportDeckContent(
            importState = importState,
            isOnboarding = false,
            onStartImport = onStartImport,
            onResetImportState = onResetImportState,
            onPlayImported = { tracks ->
                onPlayImported(tracks)
                onResetImportState()
                onDismiss()
            },
            onDismissOrSkip = {
                onResetImportState()
                onDismiss()
            },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 680.dp)
                .navigationBarsPadding()
        )
    }
}

/**
 * Reusable "Chọn nguồn" Music Import Deck (embedded inside Onboarding Step AND Library Modal Sheet).
 */
@Composable
fun MusicImportDeckContent(
    importState: ImportProgressState,
    isOnboarding: Boolean,
    onStartImport: (rawInput: String, customPlaylistName: String, destination: ImportDestination, platform: ImportPlatform) -> Unit,
    onResetImportState: () -> Unit,
    onPlayImported: ((List<Track>) -> Unit)? = null,
    onDismissOrSkip: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ext = LocalAuralisColors.current
    val haptics = LocalAuralisHaptics.current
    var selectedPlatform by remember { mutableStateOf<ImportPlatform?>(null) }

    AnimatedContent(
        targetState = selectedPlatform,
        transitionSpec = {
            val forward = targetState != null
            (slideInHorizontally(spring(dampingRatio = 0.86f, stiffness = 360f)) { if (forward) it / 2 else -it / 2 } +
                fadeIn(tween(220))) togetherWith
                (slideOutHorizontally(tween(170)) { if (forward) -it / 3 else it / 3 } + fadeOut(tween(150)))
        },
        label = "importDeckNav",
        modifier = modifier
    ) { platform ->
        if (platform == null) {
            SourcePickerView(
                isOnboarding = isOnboarding,
                alreadyImportedCount = importState.importedTracks.size,
                onPickPlatform = { picked ->
                    haptics.trigger(HapticCue.TAP)
                    onResetImportState()
                    selectedPlatform = picked
                },
                onDismissOrSkip = {
                    haptics.trigger(HapticCue.TAP)
                    onDismissOrSkip()
                }
            )
        } else {
            SourceImportInputView(
                platform = platform,
                importState = importState,
                isOnboarding = isOnboarding,
                onBack = {
                    if (!importState.isImporting) {
                        haptics.trigger(HapticCue.TAP)
                        onResetImportState()
                        selectedPlatform = null
                    }
                },
                onStartImport = { rawInput, name, dest ->
                    haptics.trigger(HapticCue.PLAY)
                    onStartImport(rawInput, name, dest, platform)
                },
                onPlayImported = onPlayImported,
                onFinishAfterImport = {
                    haptics.trigger(HapticCue.TAP)
                    if (isOnboarding) {
                        onDismissOrSkip()
                    } else {
                        onResetImportState()
                        selectedPlatform = null
                        onDismissOrSkip()
                    }
                },
                onImportAnother = {
                    haptics.trigger(HapticCue.TAP)
                    onResetImportState()
                    selectedPlatform = null
                }
            )
        }
    }
}

@Composable
private fun SourcePickerView(
    isOnboarding: Boolean,
    alreadyImportedCount: Int,
    onPickPlatform: (ImportPlatform) -> Unit,
    onDismissOrSkip: () -> Unit
) {
    val ext = LocalAuralisColors.current
    val ink = MaterialTheme.colorScheme.onBackground
    val muted = ext.subtleText
    val cardBg = if (ext.isDark) Color(0xFF232327) else Color(0xFFF1F1F7)
    val cardBorder = if (ext.isDark) Color.White.copy(alpha = 0.05f) else Color.Black.copy(alpha = 0.06f)
    val badgeBg = if (ext.isDark) Color(0xFFEAEAEF) else Color(0xFF151519)
    val badgeFg = if (ext.isDark) Color(0xFF141418) else Color.White
    val cancelBg = if (ext.isDark) Color(0xFF27272B) else Color(0xFFE9E9F1)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
            .padding(top = if (isOnboarding) 44.dp else 14.dp, bottom = 22.dp)
    ) {
        // Circular Library Music Icon Badge (matches screenshot!)
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(CircleShape)
                .background(badgeBg),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.LibraryMusic,
                contentDescription = null,
                tint = badgeFg,
                modifier = Modifier.size(23.dp)
            )
        }

        Spacer(Modifier.height(16.dp))

        Text(
            text = "Chọn nguồn",
            style = MaterialTheme.typography.displaySmall.copy(
                fontSize = 36.sp,
                lineHeight = 40.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.04).em
            ),
            color = ink
        )

        if (isOnboarding) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Bạn muốn mang danh sách phát & nhạc yêu thích từ ứng dụng cũ sang Auralis không?",
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 14.5.sp),
                color = muted
            )
        }

        Spacer(Modifier.height(18.dp))

        // 4 Main Music Platform Cards: Spotify, Apple Music, YouTube Music, Tidal
        val mainPlatforms = listOf(
            ImportPlatform.SPOTIFY,
            ImportPlatform.APPLE_MUSIC,
            ImportPlatform.YOUTUBE_MUSIC,
            ImportPlatform.TIDAL
        )
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            mainPlatforms.forEach { plat ->
                SourcePlatformCard(
                    platform = plat,
                    cardBg = cardBg,
                    cardBorder = cardBorder,
                    ink = ink,
                    muted = muted,
                    onClick = { onPickPlatform(plat) }
                )
            }
        }

        // Clean "──── hoặc ────" divider
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            HorizontalDivider(
                modifier = Modifier.weight(1f),
                color = if (ext.isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.08f)
            )
            Text(
                text = "hoặc",
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = muted
            )
            HorizontalDivider(
                modifier = Modifier.weight(1f),
                color = if (ext.isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.08f)
            )
        }

        // Universal Link Import Card ("Nhập từ liên kết danh sách phát")
        SourcePlatformCard(
            platform = ImportPlatform.LINK,
            cardBg = cardBg,
            cardBorder = cardBorder,
            ink = ink,
            muted = muted,
            onClick = { onPickPlatform(ImportPlatform.LINK) }
        )

        Spacer(Modifier.height(18.dp))

        // Bottom Dismiss / Skip Pill ("thôi, quay lại" in Library, "Bỏ qua, để sau" in Onboarding)
        SpringPressable(
            onClick = onDismissOrSkip,
            shape = RoundedCornerShape(26.dp),
            pressedScale = 0.96f,
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .background(if (isOnboarding && alreadyImportedCount > 0) ext.chipSelectedBg else cancelBg),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = when {
                        isOnboarding && alreadyImportedCount > 0 -> "Tiếp tục ($alreadyImportedCount bài đã nhập)"
                        isOnboarding -> "Bỏ qua, để sau"
                        else -> "thôi, quay lại"
                    },
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = if (isOnboarding && alreadyImportedCount > 0) ext.chipSelectedFg
                    else muted.copy(alpha = 0.92f)
                )
            }
        }
    }
}

@Composable
private fun SourcePlatformCard(
    platform: ImportPlatform,
    cardBg: Color,
    cardBorder: Color,
    ink: Color,
    muted: Color,
    onClick: () -> Unit
) {
    SpringPressable(
        onClick = onClick,
        shape = RoundedCornerShape(22.dp),
        pressedScale = 0.97f,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(cardBg)
                .border(0.75.dp, cardBorder, RoundedCornerShape(22.dp))
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            PlatformBrandBadge(platform = platform, size = 46.dp)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = platform.displayName,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    color = ink
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = platform.subtitleVi,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 13.5.sp,
                        lineHeight = 19.sp
                    ),
                    color = muted
                )
            }
        }
    }
}

@Composable
private fun SourceImportInputView(
    platform: ImportPlatform,
    importState: ImportProgressState,
    isOnboarding: Boolean,
    onBack: () -> Unit,
    onStartImport: (rawInput: String, customPlaylistName: String, destination: ImportDestination) -> Unit,
    onPlayImported: ((List<Track>) -> Unit)?,
    onFinishAfterImport: () -> Unit,
    onImportAnother: () -> Unit
) {
    val ext = LocalAuralisColors.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val ink = MaterialTheme.colorScheme.onBackground
    val muted = ext.subtleText
    val fieldBg = if (ext.isDark) Color(0xFF232327) else Color(0xFFF1F1F7)
    val fieldBorder = if (ext.isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.08f)

    var rawInput by remember(platform) { mutableStateOf("") }
    var customPlaylistName by remember(platform) { mutableStateOf("") }
    var destination by remember(platform) { mutableStateOf(ImportDestination.PLAYLIST) }
    var importedFileName by remember(platform) { mutableStateOf<String?>(null) }

    val detectedLabel = remember(rawInput) { MusicImporter.detectPlatformLabel(rawInput) }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val (name, content) = readTextDocument(context, uri)
            if (!content.isNullOrBlank()) {
                rawInput = content
                importedFileName = name
                if (customPlaylistName.isBlank() && !name.isNullOrBlank()) {
                    customPlaylistName = name.substringBeforeLast(".")
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
            .padding(top = if (isOnboarding) 40.dp else 10.dp, bottom = 24.dp)
    ) {
        // Header with Back arrow + Platform Brand Badge
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            IconButton(
                onClick = onBack,
                enabled = !importState.isImporting,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(fieldBg)
            ) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Quay lại", tint = ink)
            }
            PlatformBrandBadge(platform = platform, size = 40.dp)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = platform.displayName,
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
                    color = ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (detectedLabel != null) "Đã nhận diện: $detectedLabel" else "Không cần đăng nhập",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (detectedLabel != null) Color(0xFF2ED573) else muted
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        Text(
            text = platform.guideVi,
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.5.sp, lineHeight = 19.sp),
            color = muted
        )

        Spacer(Modifier.height(16.dp))

        if (importState.completed && importState.importedTracks.isNotEmpty()) {
            // Celebratory Success Card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(fieldBg)
                    .border(1.dp, Color(0xFF2ED573).copy(alpha = 0.40f), RoundedCornerShape(22.dp))
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = Color(0xFF2ED573),
                    modifier = Modifier.size(44.dp)
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "Đã nhập ${importState.importedTracks.size} bài hát!",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
                    color = ink,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (importState.savedDestination == ImportDestination.PLAYLIST) {
                        "Đã lưu vào playlist \"${importState.playlistName}\" trong Thư viện."
                    } else {
                        "Đã thêm vào mục Yêu thích trong Thư viện."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = muted,
                    textAlign = TextAlign.Center
                )

                // Preview first 4 imported tracks cleanly
                Spacer(Modifier.height(14.dp))
                importState.importedTracks.take(4).forEach { tr ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        TrackArtwork(artworkUrl = tr.artworkUrl, contentDescription = tr.title, size = 38.dp, cornerRadius = 8.dp)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(tr.title, style = MaterialTheme.typography.labelLarge, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(tr.displayArtist, style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                if (importState.importedTracks.size > 4) {
                    Text(
                        text = "+ ${importState.importedTracks.size - 4} bài hát khác",
                        style = MaterialTheme.typography.labelMedium,
                        color = muted,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            if (onPlayImported != null && !isOnboarding) {
                SpringPressable(
                    onClick = { onPlayImported(importState.importedTracks) },
                    shape = RoundedCornerShape(26.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .background(ext.chipSelectedBg),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = ext.chipSelectedFg, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Phát ngay danh sách vừa nhập", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = ext.chipSelectedFg)
                    }
                }
                Spacer(Modifier.height(10.dp))
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SpringPressable(
                    onClick = onImportAnother,
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .background(fieldBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("Nhập thêm", style = MaterialTheme.typography.labelLarge, color = ink)
                    }
                }
                SpringPressable(
                    onClick = onFinishAfterImport,
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .background(if (isOnboarding) ext.chipSelectedBg else fieldBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (isOnboarding) "Tiếp tục" else "Xong",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = if (isOnboarding) ext.chipSelectedFg else ink
                        )
                    }
                }
            }
            return
        }

        // URL / Tracklist Multi-line Input Box
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 84.dp, max = 148.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(fieldBg)
                .border(0.8.dp, fieldBorder, RoundedCornerShape(18.dp))
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            if (rawInput.isEmpty()) {
                Text(
                    text = "${platform.hintUrl}\n(Hoặc dán danh sách mỗi dòng: Tên bài - Ca sĩ)",
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                    color = muted.copy(alpha = 0.70f)
                )
            }
            BasicTextField(
                value = rawInput,
                onValueChange = {
                    rawInput = it
                    importedFileName = null
                },
                enabled = !importState.isImporting,
                textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 14.5.sp, color = ink),
                cursorBrush = SolidColor(ink),
                modifier = Modifier.fillMaxWidth()
            )
        }

        Spacer(Modifier.height(10.dp))

        // Quick Action Row: Paste Clipboard + Pick .CSV/.TXT/.M3U file
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SpringPressable(
                onClick = {
                    val clip = clipboard.getText()?.text?.trim().orEmpty()
                    if (clip.isNotBlank()) rawInput = clip
                },
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.weight(1f)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(42.dp)
                        .background(fieldBg)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(Icons.Rounded.ContentPaste, contentDescription = null, tint = ink, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Dán liên kết", style = MaterialTheme.typography.labelLarge, color = ink, maxLines = 1)
                }
            }

            SpringPressable(
                onClick = {
                    filePicker.launch(arrayOf("text/*", "application/vnd.ms-excel", "*/*"))
                },
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.weight(1f)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(42.dp)
                        .background(fieldBg)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(Icons.Rounded.UploadFile, contentDescription = null, tint = ink, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = importedFileName ?: "Chọn CSV / M3U",
                        style = MaterialTheme.typography.labelLarge,
                        color = ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        // Destination Selector: New Playlist vs Favorites
        Text(
            text = "Lưu bài hát vào",
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            color = muted
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ImportDestination.entries.forEach { dest ->
                val active = destination == dest
                SpringPressable(
                    onClick = { if (!importState.isImporting) destination = dest },
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(40.dp)
                            .background(if (active) ext.chipSelectedBg else fieldBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = dest.labelVi,
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = if (active) ext.chipSelectedFg else ink
                        )
                    }
                }
            }
        }

        if (destination == ImportDestination.PLAYLIST) {
            Spacer(Modifier.height(12.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(fieldBg)
                    .border(0.8.dp, fieldBorder, RoundedCornerShape(16.dp))
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (customPlaylistName.isEmpty()) {
                    Text(
                        text = "Tên playlist (để trống để tự lấy theo nguồn)",
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                        color = muted.copy(alpha = 0.70f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = customPlaylistName,
                    onValueChange = { customPlaylistName = it },
                    enabled = !importState.isImporting,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 14.5.sp, color = ink),
                    cursorBrush = SolidColor(ink),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // Live Progress Bar during Import
        if (importState.isImporting) {
            Spacer(Modifier.height(16.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(fieldBg)
                    .padding(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = importState.stageMessage.ifBlank { "Đang phân tích nguồn nhạc..." },
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (importState.totalCount > 0) {
                        Text(
                            text = "${importState.matchedCount}/${importState.totalCount}",
                            style = MaterialTheme.typography.labelMedium,
                            color = muted
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                if (importState.totalCount > 0) {
                    val progress = (importState.matchedCount.toFloat() / importState.totalCount.toFloat()).coerceIn(0f, 1f)
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape),
                        color = ink,
                        trackColor = ink.copy(alpha = 0.14f)
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape),
                        color = ink,
                        trackColor = ink.copy(alpha = 0.14f)
                    )
                }
                if (importState.currentTrackLabel.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = importState.currentTrackLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Error Banner if parsing failed
        if (!importState.errorMessage.isNullOrBlank() && !importState.isImporting) {
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.error.copy(alpha = 0.12f))
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp))
                Text(
                    text = importState.errorMessage,
                    style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp),
                    color = ink
                )
            }
        }

        Spacer(Modifier.height(18.dp))

        // Start Import Primary CTA Pill
        val canStart = rawInput.isNotBlank() && !importState.isImporting
        SpringPressable(
            onClick = {
                if (canStart) {
                    onStartImport(rawInput.trim(), customPlaylistName.trim(), destination)
                }
            },
            shape = RoundedCornerShape(26.dp),
            pressedScale = 0.96f,
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .background(if (canStart) ext.chipSelectedBg else fieldBg),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (importState.isImporting) "Đang nhập danh sách..." else "Bắt đầu nhập nhạc",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    color = if (canStart) ext.chipSelectedFg else muted.copy(alpha = 0.6f)
                )
            }
        }
    }
}

/**
 * Razor-sharp Canvas vector brand badges matching Spotify, Apple Music, YouTube Music, Tidal & Link.
 */
@Composable
fun PlatformBrandBadge(
    platform: ImportPlatform,
    size: Dp = 46.dp,
    modifier: Modifier = Modifier
) {
    val ext = LocalAuralisColors.current
    val shape = RoundedCornerShape(13.dp)
    when (platform) {
        ImportPlatform.SPOTIFY -> {
            Box(
                modifier = modifier
                    .size(size)
                    .clip(shape)
                    .background(Color(0xFF101912)),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize().padding(6.dp)) {
                    val r = this.size.minDimension / 2f
                    val cx = this.size.width / 2f
                    val cy = this.size.height / 2f
                    drawCircle(color = Color(0xFF1ED760), radius = r, center = Offset(cx, cy))
                    val dark = Color(0xFF101912)
                    // 3 iconic Spotify curved waves
                    val w1 = Path().apply {
                        moveTo(cx - r * 0.56f, cy - r * 0.16f)
                        quadraticTo(cx, cy - r * 0.36f, cx + r * 0.58f, cy - r * 0.08f)
                    }
                    val w2 = Path().apply {
                        moveTo(cx - r * 0.48f, cy + r * 0.09f)
                        quadraticTo(cx, cy - r * 0.08f, cx + r * 0.48f, cy + r * 0.15f)
                    }
                    val w3 = Path().apply {
                        moveTo(cx - r * 0.38f, cy + r * 0.32f)
                        quadraticTo(cx, cy + r * 0.18f, cx + r * 0.38f, cy + r * 0.37f)
                    }
                    drawPath(w1, dark, style = Stroke(width = r * 0.17f, cap = StrokeCap.Round))
                    drawPath(w2, dark, style = Stroke(width = r * 0.145f, cap = StrokeCap.Round))
                    drawPath(w3, dark, style = Stroke(width = r * 0.12f, cap = StrokeCap.Round))
                }
            }
        }

        ImportPlatform.APPLE_MUSIC -> {
            Box(
                modifier = modifier
                    .size(size)
                    .clip(shape)
                    .background(
                        Brush.verticalGradient(listOf(Color(0xFFFB5C74), Color(0xFFFA233B)))
                    ),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize().padding(10.dp)) {
                    val w = this.size.width
                    val h = this.size.height
                    val white = Color.White
                    // Crisp beamed double eighth-note
                    val beam = Path().apply {
                        moveTo(w * 0.34f, h * 0.22f)
                        lineTo(w * 0.84f, h * 0.10f)
                        lineTo(w * 0.84f, h * 0.27f)
                        lineTo(w * 0.34f, h * 0.39f)
                        close()
                    }
                    drawPath(beam, white)
                    val stemW = w * 0.11f
                    // Left stem + head
                    drawLine(white, Offset(w * 0.39f, h * 0.28f), Offset(w * 0.39f, h * 0.78f), strokeWidth = stemW, cap = StrokeCap.Round)
                    drawCircle(white, radius = w * 0.145f, center = Offset(w * 0.28f, h * 0.79f))
                    // Right stem + head
                    drawLine(white, Offset(w * 0.79f, h * 0.18f), Offset(w * 0.79f, h * 0.69f), strokeWidth = stemW, cap = StrokeCap.Round)
                    drawCircle(white, radius = w * 0.145f, center = Offset(w * 0.68f, h * 0.70f))
                }
            }
        }

        ImportPlatform.YOUTUBE_MUSIC -> {
            Box(
                modifier = modifier
                    .size(size)
                    .clip(shape)
                    .background(Color(0xFFFF0000)),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize().padding(7.dp)) {
                    val r = this.size.minDimension / 2f
                    val cx = this.size.width / 2f
                    val cy = this.size.height / 2f
                    drawCircle(
                        color = Color.White,
                        radius = r * 0.86f,
                        center = Offset(cx, cy),
                        style = Stroke(width = r * 0.12f)
                    )
                    val tri = Path().apply {
                        moveTo(cx - r * 0.22f, cy - r * 0.34f)
                        lineTo(cx + r * 0.42f, cy)
                        lineTo(cx - r * 0.22f, cy + r * 0.34f)
                        close()
                    }
                    drawPath(tri, Color.White)
                }
            }
        }

        ImportPlatform.TIDAL -> {
            Box(
                modifier = modifier
                    .size(size)
                    .clip(shape)
                    .background(Color(0xFF070709))
                    .border(0.7.dp, Color.White.copy(alpha = 0.10f), shape),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize().padding(9.dp)) {
                    val cx = this.size.width / 2f
                    val cy = this.size.height * 0.40f
                    val d = this.size.minDimension * 0.165f
                    fun drawDiamond(x: Float, y: Float) {
                        val p = Path().apply {
                            moveTo(x, y - d)
                            lineTo(x + d, y)
                            lineTo(x, y + d)
                            lineTo(x - d, y)
                            close()
                        }
                        drawPath(p, Color.White)
                    }
                    drawDiamond(cx - d * 2f, cy)
                    drawDiamond(cx, cy)
                    drawDiamond(cx + d * 2f, cy)
                    drawDiamond(cx, cy + d * 2f)
                }
            }
        }

        ImportPlatform.LINK -> {
            Box(
                modifier = modifier
                    .size(size)
                    .clip(CircleShape)
                    .background(if (ext.isDark) Color(0xFFEAEAEF) else Color(0xFF151519)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.AddLink,
                    contentDescription = null,
                    tint = if (ext.isDark) Color(0xFF141418) else Color.White,
                    modifier = Modifier.size(size * 0.50f)
                )
            }
        }
    }
}

private fun readTextDocument(context: Context, uri: Uri): Pair<String?, String?> = runCatching {
    val name = runCatching {
        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()
    val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
    name to text
}.getOrDefault(null to null)
