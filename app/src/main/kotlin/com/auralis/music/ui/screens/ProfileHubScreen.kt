package com.auralis.music.ui.screens

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoGraph
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auralis.music.BuildConfig
import com.auralis.music.R
import com.auralis.music.data.local.UserPreferences
import com.auralis.music.data.model.Track
import com.auralis.music.ui.components.AuralisMemberCard
import com.auralis.music.ui.components.auralisDotMatrix
import com.auralis.music.ui.effects.HapticCue
import com.auralis.music.ui.effects.LocalAuralisHaptics
import com.auralis.music.ui.effects.SpringPressable
import com.auralis.music.ui.theme.LocalAuralisColors
import kotlinx.coroutines.launch

/**
 * 4th Tab — Auralis Personal Hub modeled after Emochy's flagship Profile tab:
 * - Dot-matrix studio header with your interactive 3D Auralis Member Pass Ticket Card
 *   (tap to toggle Matte / Brushed Silver metallic, drag to tilt in 3D, tap avatar to change photo)
 * - "Bạn muốn làm gì?" Bento Grid: Mở cài đặt | Thống kê nghe | Tiện ích cục bộ (with Auralis Chibi!)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileHubScreen(
    prefs: UserPreferences,
    favoritesCount: Int,
    downloadsCount: Int,
    playlistsCount: Int,
    localCount: Int,
    history: List<Track>,
    bottomContentPadding: Dp,
    onOpenSettings: () -> Unit,
    onPickProfilePhoto: (Uri) -> Unit,
    onSetUserName: (String) -> Unit,
    onToggleTheme: () -> Unit,
    onRescanLocal: () -> Unit,
    onReopenGuide: () -> Unit,
    onOpenConnectRemote: () -> Unit = {},
    onExportJsonBackup: () -> Unit = {},
    onImportJsonBackup: () -> Unit = {},
    isCheckingUpdate: Boolean = false,
    onCheckForUpdate: () -> Unit = {}
) {
    val ext = LocalAuralisColors.current
    val haptics = LocalAuralisHaptics.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var silverMode by remember { mutableStateOf(false) }
    var showStatsSheet by remember { mutableStateOf(false) }
    var showToolsSheet by remember { mutableStateOf(false) }
    var showEditNameDialog by remember { mutableStateOf(false) }

    val tiltX = remember { Animatable(0f) }
    val tiltY = remember { Animatable(0f) }
    var gyroTiltX by remember { mutableFloatStateOf(0f) }
    var gyroTiltY by remember { mutableFloatStateOf(0f) }

    // Live 3D hardware gyroscope / gravity sensor driving natural hand-tilt reflection on the Member Pass
    DisposableEffect(context) {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = sm?.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val listener = object : SensorEventListener {
            private var smoothX = 0f
            private var smoothY = 0f
            override fun onSensorChanged(event: SensorEvent) {
                val gx = (event.values.getOrNull(0) ?: 0f) / 9.81f
                val gy = ((event.values.getOrNull(1) ?: 5.5f) - 5.5f) / 9.81f
                val targetY = (-gx * 16f).coerceIn(-14f, 14f)
                val targetX = (gy * 14f).coerceIn(-12f, 12f)
                smoothX += (targetX - smoothX) * 0.14f
                smoothY += (targetY - smoothY) * 0.14f
                gyroTiltX = smoothX
                gyroTiltY = smoothY
            }
            override fun onAccuracyChanged(s: Sensor?, accuracy: Int) = Unit
        }
        if (sm != null && sensor != null) {
            runCatching { sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI) }
        }
        onDispose {
            if (sm != null) runCatching { sm.unregisterListener(listener) }
        }
    }

    val combinedTiltX = (tiltX.value + gyroTiltX).coerceIn(-22f, 22f)
    val combinedTiltY = (tiltY.value + gyroTiltY).coerceIn(-24f, 24f)
    val cardFlipScale by animateFloatAsState(
        targetValue = if (silverMode) 1.02f else 1.0f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = 420f),
        label = "hubCardScale"
    )

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri -> if (uri != null) onPickProfilePhoto(uri) }

    val dotColor = if (ext.isDark) Color.White.copy(alpha = 0.055f) else Color.Black.copy(alpha = 0.055f)
    val headerBg = if (ext.isDark) Color(0xFF09090B) else Color(0xFFEFEFF5)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = bottomContentPadding)
    ) {
        // 1. Dot-Matrix Studio Showcase Header with Interactive 3D Member Pass Card
        item(key = "hub_card_header") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(headerBg)
                    .auralisDotMatrix(dotColor, spacingDp = 18f)
                    .statusBarsPadding()
                    .padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragEnd = {
                                    scope.launch { tiltX.animateTo(0f, spring(dampingRatio = 0.50f, stiffness = Spring.StiffnessLow)) }
                                    scope.launch { tiltY.animateTo(0f, spring(dampingRatio = 0.50f, stiffness = Spring.StiffnessLow)) }
                                }
                            ) { change, drag ->
                                change.consume()
                                scope.launch { tiltY.snapTo((tiltY.value + drag.x * 0.12f).coerceIn(-22f, 22f)) }
                                scope.launch { tiltX.snapTo((tiltX.value - drag.y * 0.12f).coerceIn(-18f, 18f)) }
                            }
                        }
                        .graphicsLayer {
                            scaleX = cardFlipScale
                            scaleY = cardFlipScale
                            rotationY = combinedTiltY
                            rotationX = combinedTiltX
                            cameraDistance = 14f * density
                        }
                        .clickable {
                            haptics.trigger(HapticCue.TOGGLE)
                            silverMode = !silverMode
                        }
                ) {
                    AuralisMemberCard(
                        username = prefs.userName.ifBlank { "Auralis User" },
                        profilePicPath = prefs.profilePicPath,
                        memberNumber = prefs.memberNumber,
                        joinedDateText = prefs.joinedDateText,
                        silver = silverMode,
                        showCardOfLabel = silverMode,
                        sheen = { 0.5f + combinedTiltY / 32f },
                        onAvatarClick = {
                            haptics.trigger(HapticCue.TAP)
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        }
                    )
                }

                Spacer(Modifier.height(12.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable {
                            haptics.trigger(HapticCue.TAP)
                            showEditNameDialog = true
                        }
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.Rounded.KeyboardArrowDown, null, tint = ext.subtleText, modifier = Modifier.size(18.dp))
                    Text(
                        text = if (silverMode) "Chạm thẻ để đổi về Obsidian • Chạm đây đổi tên" else "Chạm thẻ để đổi sang Thẻ Bạc • Chạm đây đổi tên",
                        style = MaterialTheme.typography.labelSmall,
                        color = ext.subtleText
                    )
                }
            }
        }

        // 2. "Bạn muốn làm gì?" Bento Action Deck
        item(key = "hub_bento_actions") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 22.dp)
            ) {
                Text(
                    text = "Bạn muốn làm gì?",
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontSize = 23.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    color = MaterialTheme.colorScheme.onBackground
                )

                Spacer(Modifier.height(16.dp))

                // 2-Column Bento Row (Mở cài đặt + Điều khiển PC)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    HubBentoTile(
                        icon = Icons.Rounded.Settings,
                        title = "Mở cài đặt",
                        subtitle = "EQ 6 băng & giao diện",
                        onClick = {
                            haptics.trigger(HapticCue.TAP)
                            onOpenSettings()
                        },
                        modifier = Modifier.weight(1f)
                    )
                    HubBentoTile(
                        icon = Icons.Rounded.Computer,
                        title = "Auralis Connect",
                        subtitle = "Điều khiển loa PC LAN",
                        onClick = {
                            haptics.trigger(HapticCue.TAP)
                            onOpenConnectRemote()
                        },
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    HubBentoTile(
                        icon = Icons.Rounded.AutoGraph,
                        title = "Thống kê nghe",
                        subtitle = "${history.size} lượt phát gần đây",
                        onClick = {
                            haptics.trigger(HapticCue.TAP)
                            showStatsSheet = true
                        },
                        modifier = Modifier.weight(1f)
                    )
                    HubBentoTile(
                        icon = Icons.Rounded.Backup,
                        title = "Đồng bộ JSON",
                        subtitle = "Xuất / Nhập với PC",
                        onClick = {
                            haptics.trigger(HapticCue.TAP)
                            showToolsSheet = true
                        },
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(Modifier.height(12.dp))

                // Full-width "Tiện ích cục bộ" card featuring original Auralis Chibi Mascot!
                SpringPressable(
                    onClick = {
                        haptics.trigger(HapticCue.TAP)
                        showToolsSheet = true
                    },
                    shape = RoundedCornerShape(22.dp),
                    pressedScale = 0.97f,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(22.dp))
                            .background(ext.cardSurface)
                            .border(0.65.dp, ext.chromeHairline, RoundedCornerShape(22.dp))
                            .padding(horizontal = 18.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.auralis_mascot_chibi),
                            contentDescription = "Auralis Chibi",
                            modifier = Modifier.size(66.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Tiện ích cục bộ",
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "Đổi Dark/Light, quét nhạc máy, đổi ảnh & mở lại hướng dẫn",
                                style = MaterialTheme.typography.bodyMedium,
                                color = ext.subtleText,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))

                // Crisp Version & Instant Update Check Pill directly on the Auralis Hub tab
                SpringPressable(
                    onClick = {
                        if (!isCheckingUpdate) {
                            haptics.trigger(HapticCue.TAP)
                            onCheckForUpdate()
                        }
                    },
                    shape = RoundedCornerShape(18.dp),
                    pressedScale = 0.98f,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(ext.cardSurface)
                            .border(0.65.dp, ext.chromeHairline, RoundedCornerShape(18.dp))
                            .padding(horizontal = 16.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(ext.chipFill),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.SystemUpdate,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                            Column {
                                Text(
                                    text = "Phiên bản v${BuildConfig.VERSION_NAME}",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = if (isCheckingUpdate) "Đang kiểm tra bản mới..." else "Build ${BuildConfig.VERSION_CODE} • Chạm để kiểm tra cập nhật",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ext.subtleText
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(ext.chipFill)
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = "v${BuildConfig.VERSION_NAME}",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }
    }

    if (showStatsSheet) {
        val topArtist = remember(history) {
            history.groupingBy { it.displayArtist }.eachCount().maxByOrNull { it.value }?.key
        }
        ModalBottomSheet(
            onDismissRequest = { showStatsSheet = false },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp)
                    .padding(bottom = 32.dp)
            ) {
                Text("Thống kê âm nhạc của bạn", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(16.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatBox("Đã nghe", "${history.size}", Modifier.weight(1f))
                    StatBox("Yêu thích", "$favoritesCount", Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatBox("Đã tải", "$downloadsCount", Modifier.weight(1f))
                    StatBox("Trên máy", "$localCount", Modifier.weight(1f))
                    StatBox("Playlist", "$playlistsCount", Modifier.weight(1f))
                }
                if (!topArtist.isNullOrBlank()) {
                    Spacer(Modifier.height(14.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(ext.chipFill)
                            .padding(16.dp)
                    ) {
                        Column {
                            Text("NGHỆ SĨ NGHE NHIỀU NHẤT", style = MaterialTheme.typography.labelSmall, color = ext.subtleText)
                            Spacer(Modifier.height(4.dp))
                            Text(topArtist, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
        }
    }

    if (showToolsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showToolsSheet = false },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 30.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Tiện ích cục bộ", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = 6.dp))
                UtilityActionRow(
                    icon = if (ext.isDark) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                    title = if (ext.isDark) "Chuyển sang Porcelain Light Mode" else "Chuyển sang Obsidian Dark Mode",
                    onClick = { onToggleTheme(); showToolsSheet = false }
                )
                UtilityActionRow(
                    icon = Icons.Rounded.FolderOpen,
                    title = "Quét lại kho nhạc trên thiết bị ($localCount bài)",
                    onClick = { onRescanLocal(); showToolsSheet = false }
                )
                UtilityActionRow(
                    icon = Icons.Rounded.Edit,
                    title = "Đổi tên hiển thị trên thẻ thành viên",
                    onClick = { showToolsSheet = false; showEditNameDialog = true }
                )
                UtilityActionRow(
                    icon = Icons.Rounded.Computer,
                    title = "Điều khiển Auralis Desktop (Auralis Connect)",
                    onClick = { showToolsSheet = false; onOpenConnectRemote() }
                )
                UtilityActionRow(
                    icon = Icons.Rounded.Backup,
                    title = "Xuất bản sao lưu (.json) đồng bộ sang PC",
                    onClick = { showToolsSheet = false; onExportJsonBackup() }
                )
                UtilityActionRow(
                    icon = Icons.Rounded.FolderOpen,
                    title = "Nhập bản sao lưu (.json) từ PC / máy khác",
                    onClick = { showToolsSheet = false; onImportJsonBackup() }
                )
                UtilityActionRow(
                    icon = Icons.Rounded.School,
                    title = "Xem lại màn hình giới thiệu & thẻ bạc 3D",
                    onClick = { showToolsSheet = false; onReopenGuide() }
                )
            }
        }
    }

    if (showEditNameDialog) {
        var tempName by remember { mutableStateOf(prefs.userName) }
        AlertDialog(
            onDismissRequest = { showEditNameDialog = false },
            title = { Text("Đổi tên trên thẻ Auralis") },
            text = {
                OutlinedTextField(
                    value = tempName,
                    onValueChange = { if (it.length <= 24) tempName = it },
                    placeholder = { Text("Nhập tên của bạn") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onSetUserName(tempName)
                    showEditNameDialog = false
                }) { Text("Lưu") }
            },
            dismissButton = {
                TextButton(onClick = { showEditNameDialog = false }) { Text("Hủy") }
            }
        )
    }
}

@Composable
private fun HubBentoTile(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ext = LocalAuralisColors.current
    val shape = RoundedCornerShape(22.dp)
    SpringPressable(onClick = onClick, shape = shape, pressedScale = 0.96f, modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(126.dp)
                .clip(shape)
                .background(ext.cardSurface)
                .border(0.65.dp, ext.chromeHairline, shape)
                .padding(18.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
                modifier = Modifier.size(26.dp)
            )
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = ext.subtleText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun StatBox(label: String, value: String, modifier: Modifier = Modifier) {
    val ext = LocalAuralisColors.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(ext.chipFill)
            .padding(14.dp)
    ) {
        Text(value, style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.ExtraBold), color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(2.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = ext.subtleText)
    }
}

@Composable
private fun UtilityActionRow(icon: ImageVector, title: String, onClick: () -> Unit) {
    val ext = LocalAuralisColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(ext.chipFill)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}
