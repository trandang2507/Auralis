package com.auralis.music.ui.screens

import android.content.Context
import android.content.Intent
import android.media.audiofx.AudioEffect
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CompareArrows
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.auralis.music.BuildConfig
import com.auralis.music.R
import com.auralis.music.data.local.UserPreferences
import com.auralis.music.data.model.AudioQualityPref
import com.auralis.music.data.model.BlurStyle
import com.auralis.music.data.model.EqPreset
import com.auralis.music.data.model.LyricStyle
import com.auralis.music.data.model.ThemeMode
import com.auralis.music.playback.AuralisMediaService
import com.auralis.music.ui.effects.HapticCue
import com.auralis.music.ui.effects.LocalAuralisHaptics
import com.auralis.music.ui.theme.LocalAuralisColors

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    prefs: UserPreferences,
    bottomContentPadding: Dp,
    onBack: (() -> Unit)? = null,
    onSetUserName: (String) -> Unit,
    onReopenGuide: () -> Unit,
    onSetThemeMode: (ThemeMode) -> Unit,
    onSetBlurStyle: (BlurStyle) -> Unit,
    onSetLyricStyle: (LyricStyle) -> Unit,
    onSetDynamicAlbumColors: (Boolean) -> Unit,
    onSetAnimatedBannerEnabled: (Boolean) -> Unit = {},
    onSetHapticsEnabled: (Boolean) -> Unit,
    onSetSquigglySeekBar: (Boolean) -> Unit,
    onSetAudioQuality: (AudioQualityPref) -> Unit,
    onSetEqPreset: (EqPreset) -> Unit,
    onSetBassBoost: (Int) -> Unit,
    onSetPlaybackSpeed: (Float) -> Unit,
    onSetCrossfadeEnabled: (Boolean) -> Unit = {},
    onSetCrossfadeDurationSec: (Int) -> Unit = {},
    isCheckingUpdate: Boolean = false,
    onCheckForUpdate: () -> Unit = {}
) {
    val ext = LocalAuralisColors.current
    val haptics = LocalAuralisHaptics.current
    var showEditNameDialog by remember { mutableStateOf(false) }
    var showCrossfadeDurationSheet by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 18.dp,
            end = 18.dp,
            bottom = bottomContentPadding
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(key = "settings_header") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(top = 14.dp, bottom = 4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (onBack != null) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(androidx.compose.foundation.shape.CircleShape)
                                .background(ext.chipFill)
                                .clickable(onClick = onBack),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Quay lại",
                                tint = MaterialTheme.colorScheme.onBackground,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Text(
                        text = "Cài đặt",
                        style = MaterialTheme.typography.displaySmall,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.weight(1f)
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(ext.chipFill)
                            .border(0.65.dp, ext.chromeHairline, RoundedCornerShape(50))
                            .clickable(enabled = !isCheckingUpdate) {
                                haptics.trigger(HapticCue.TAP)
                                onCheckForUpdate()
                            }
                            .padding(horizontal = 11.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = "v${BuildConfig.VERSION_NAME}",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Giao diện Dark / Light, nền Blur & tinh chỉnh âm thanh Hi-Fi",
                    style = MaterialTheme.typography.bodyMedium,
                    color = ext.subtleText
                )
            }
        }

        // Profile & Interactive Guide
        item(key = "profile_and_guide") {
            SettingsGroupCard(icon = Icons.Rounded.Person, title = "Cá nhân hóa & Hướng dẫn") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { showEditNameDialog = true }
                        .padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Tên hiển thị", style = MaterialTheme.typography.titleMedium)
                        Text(
                            prefs.userName.ifBlank { "Chưa đặt tên (chạm để nhập)" },
                            style = MaterialTheme.typography.bodyMedium,
                            color = ext.subtleText
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Đổi tên", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
                        Icon(Icons.Rounded.ChevronRight, null, tint = ext.subtleText, modifier = Modifier.size(18.dp))
                    }
                }

                HorizontalDivider(color = ext.chromeHairline, modifier = Modifier.padding(vertical = 10.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(ext.chipFill)
                        .clickable(onClick = onReopenGuide)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Rounded.School, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(19.dp))
                    Text(
                        "Mở lại giới thiệu & hướng dẫn sử dụng",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(Icons.Rounded.ChevronRight, null, tint = ext.subtleText, modifier = Modifier.size(18.dp))
                }
            }
        }

        // Section 1: Appearance (Obsidian Dark / Porcelain Light / System + Blur Style)
        item(key = "appearance") {
            SettingsGroupCard(icon = Icons.Rounded.Palette, title = "Giao diện & Chế độ hiển thị") {
                Text("Chế độ màu (Dark / Light Mode)", style = MaterialTheme.typography.labelLarge, color = ext.subtleText)
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ThemeMode.entries.forEach { mode ->
                        SelectablePill(
                            text = mode.labelVi,
                            selected = prefs.themeMode == mode,
                            onClick = {
                                haptics.trigger(HapticCue.TAP)
                                onSetThemeMode(mode)
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                Spacer(Modifier.height(18.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Rounded.BlurOn, null, tint = ext.subtleText, modifier = Modifier.size(17.dp))
                    Text("Phong cách Blur màn hình phát nhạc", style = MaterialTheme.typography.labelLarge, color = ext.subtleText)
                }
                Spacer(Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    BlurStyle.entries.forEach { style ->
                        SelectablePill(
                            text = style.labelVi,
                            selected = prefs.blurStyle == style,
                            onClick = {
                                haptics.trigger(HapticCue.TAP)
                                onSetBlurStyle(style)
                            }
                        )
                    }
                }

                HorizontalDivider(color = ext.chromeHairline, modifier = Modifier.padding(vertical = 14.dp))

                SettingsSwitchRow(
                    title = "Đổi màu chủ đạo theo bìa album",
                    subtitle = "Trích xuất tông màu dịu từ ảnh bài hát đang phát",
                    checked = prefs.dynamicAlbumColors,
                    onCheckedChange = {
                        haptics.trigger(HapticCue.TOGGLE)
                        onSetDynamicAlbumColors(it)
                    }
                )

                HorizontalDivider(color = ext.chromeHairline, modifier = Modifier.padding(vertical = 12.dp))

                SettingsSwitchRow(
                    title = "Ưu tiên banner động & MV",
                    subtitle = "Tự hiển thị bìa động Apple Motion hoặc MV tắt tiếng thay ảnh tĩnh (tự dừng khi tắt màn hình)",
                    checked = prefs.animatedBannerEnabled,
                    onCheckedChange = {
                        haptics.trigger(HapticCue.TOGGLE)
                        onSetAnimatedBannerEnabled(it)
                    }
                )
            }
        }

        // Section 1.5: Motion, Tactile Haptics & Lyrics Stage
        item(key = "motion_haptics") {
            SettingsGroupCard(icon = Icons.Rounded.Vibration, title = "Chuyển động, Xúc giác & Lời") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Rounded.Lyrics, null, tint = ext.subtleText, modifier = Modifier.size(17.dp))
                    Text("Phong cách sân khấu Lời bài hát", style = MaterialTheme.typography.labelLarge, color = ext.subtleText)
                }
                Spacer(Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LyricStyle.entries.forEach { style ->
                        SelectablePill(
                            text = style.labelVi,
                            selected = prefs.lyricStyle == style,
                            onClick = {
                                haptics.trigger(HapticCue.TAP)
                                onSetLyricStyle(style)
                            }
                        )
                    }
                }

                HorizontalDivider(color = ext.chromeHairline, modifier = Modifier.padding(vertical = 14.dp))

                SettingsSwitchRow(
                    title = "Thanh tua nhạc gợn sóng",
                    subtitle = "Gợn sóng mượt khi phát và duỗi phẳng khi tạm dừng",
                    checked = prefs.squigglySeekBar,
                    onCheckedChange = {
                        haptics.trigger(HapticCue.TOGGLE)
                        onSetSquigglySeekBar(it)
                    }
                )

                HorizontalDivider(color = ext.chromeHairline, modifier = Modifier.padding(vertical = 12.dp))

                SettingsSwitchRow(
                    title = "Phản hồi rung xúc giác (LRA Haptics)",
                    subtitle = "Rung nhẹ tinh chỉnh khi chuyển tab, thả tim và tua nhạc",
                    checked = prefs.hapticsEnabled,
                    onCheckedChange = {
                        onSetHapticsEnabled(it)
                        if (it) haptics.trigger(HapticCue.TOGGLE)
                    }
                )
            }
        }

        // Section 2: Audio Engine & Equalizer
        item(key = "audio") {
            SettingsGroupCard(icon = Icons.Rounded.GraphicEq, title = "Âm thanh & Equalizer Hi-Fi") {
                Text("Chất lượng phát trực tuyến", style = MaterialTheme.typography.labelLarge, color = ext.subtleText)
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AudioQualityPref.entries.forEach { q ->
                        SelectablePill(
                            text = q.labelVi,
                            selected = prefs.audioQuality == q,
                            onClick = {
                                haptics.trigger(HapticCue.TAP)
                                onSetAudioQuality(q)
                            }
                        )
                    }
                }

                Spacer(Modifier.height(18.dp))
                Text("Chế độ Equalizer tích hợp", style = MaterialTheme.typography.labelLarge, color = ext.subtleText)
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    EqPreset.entries.forEach { eq ->
                        SelectablePill(
                            text = eq.labelVi,
                            selected = prefs.eqPreset == eq,
                            onClick = {
                                haptics.trigger(HapticCue.TAP)
                                onSetEqPreset(eq)
                            }
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Tăng cường âm trầm (Bass Boost)", style = MaterialTheme.typography.labelLarge)
                    Text("${prefs.bassBoostStrength / 10}%", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
                }
                Slider(
                    value = prefs.bassBoostStrength.toFloat(),
                    onValueChange = { onSetBassBoost(it.toInt()) },
                    valueRange = 0f..1000f,
                    colors = SliderDefaults.colors(
                        thumbColor = ext.chipSelectedBg,
                        activeTrackColor = ext.chipSelectedBg,
                        inactiveTrackColor = ext.chipFill
                    )
                )

                Spacer(Modifier.height(6.dp))
                Text("Tốc độ phát (${"%.2f".format(prefs.playbackSpeed)}x)", style = MaterialTheme.typography.labelLarge, color = ext.subtleText)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0.75f, 1.0f, 1.25f, 1.5f).forEach { spd ->
                        SelectablePill(
                            text = "${spd}x",
                            selected = kotlin.math.abs(prefs.playbackSpeed - spd) < 0.01f,
                            onClick = {
                                haptics.trigger(HapticCue.TAP)
                                onSetPlaybackSpeed(spd)
                            }
                        )
                    }
                }

                HorizontalDivider(color = ext.chromeHairline, modifier = Modifier.padding(vertical = 14.dp))

                // True Dual-Deck Equal-Power Crossfade ("Chuyển bài mượt mà (BETA)")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CompareArrows,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.86f),
                        modifier = Modifier.size(22.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Chuyển bài mượt mà (BETA)",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Chuyển tiếp mượt mà giữa các bài hát bằng cách làm mờ dần bài hát hiện tại trong khi hòa dần bài hát tiếp theo.",
                            style = MaterialTheme.typography.bodySmall,
                            color = ext.subtleText
                        )
                    }
                    Switch(
                        checked = prefs.crossfadeEnabled,
                        onCheckedChange = {
                            haptics.trigger(HapticCue.TOGGLE)
                            onSetCrossfadeEnabled(it)
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ext.chipSelectedFg,
                            checkedTrackColor = ext.chipSelectedBg,
                            uncheckedThumbColor = ext.subtleText,
                            uncheckedTrackColor = ext.chipFill,
                            uncheckedBorderColor = ext.chromeHairline
                        )
                    )
                }

                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(ext.chipFill)
                        .clickable {
                            haptics.trigger(HapticCue.TAP)
                            showCrossfadeDurationSheet = true
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Timer,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface.copy(
                            alpha = if (prefs.crossfadeEnabled) 0.90f else 0.50f
                        ),
                        modifier = Modifier.size(21.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Thời gian chuyển bài",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface.copy(
                                alpha = if (prefs.crossfadeEnabled) 1f else 0.60f
                            )
                        )
                        Text(
                            text = "${prefs.crossfadeDurationSec}s",
                            style = MaterialTheme.typography.bodyMedium,
                            color = ext.subtleText
                        )
                    }
                    Icon(Icons.Rounded.ChevronRight, null, tint = ext.subtleText)
                }
            }
        }

        // Section 3: OriginOS Island ("Đảo Origin") & Spotify-grade System Music Integration
        item(key = "system_recognition") {
            val ctx = LocalContext.current
            val isVivoOrIqoo = remember {
                val m = Build.MANUFACTURER.lowercase()
                val b = Build.BRAND.lowercase()
                m.contains("vivo") || m.contains("iqoo") || b.contains("vivo") || b.contains("iqoo")
            }
            val pm = remember(ctx) { ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager }
            val batteryUnrestricted = remember(pm) {
                runCatching { pm?.isIgnoringBatteryOptimizations(ctx.packageName) == true }.getOrDefault(false)
            }

            SettingsGroupCard(
                icon = Icons.Rounded.Headphones,
                title = if (isVivoOrIqoo) "Đảo Origin & Tích hợp hệ thống" else "Đảo Origin & Nhận diện nghe nhạc"
            ) {
                val badges = listOf(
                    "Media3 MediaLibraryService + Ảnh bìa HD 640px tức thì (Đảo Origin, Màn hình khóa, Bluetooth)",
                    "Nút Yêu thích ♥ & Trộn bài trực tiếp trên thẻ Media / Đảo Origin chuẩn Spotify",
                    "Phiên AudioEffect hệ thống (vivo Hi-Fi, Super Audio, Dolby, Equalizer hệ thống)",
                    "Phát tín hiệu AVRCP / Origin Player (metachanged), Android Auto & giọng nói"
                )
                badges.forEach { text ->
                    Row(
                        modifier = Modifier.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = Color(0xFF2ED573),
                            modifier = Modifier.size(16.dp)
                        )
                        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.90f))
                    }
                }

                HorizontalDivider(color = ext.chromeHairline, modifier = Modifier.padding(vertical = 12.dp))

                // 1-tap: Unrestricted Background (Prevents OriginOS from killing Origin Island capsule)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(ext.chipFill)
                        .clickable {
                            haptics.trigger(HapticCue.TAP)
                            runCatching {
                                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                    data = Uri.parse("package:${ctx.packageName}")
                                }
                                ctx.startActivity(intent)
                            }.onFailure {
                                runCatching {
                                    ctx.startActivity(
                                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                            data = Uri.parse("package:${ctx.packageName}")
                                        }
                                    )
                                }
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (batteryUnrestricted) "Chạy nền không giới hạn · Đã bật" else "Cho phép chạy nền không giới hạn",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Giữ Đảo Origin & nhạc nền luôn mượt, không bị hệ thống đóng ngầm",
                            style = MaterialTheme.typography.bodySmall,
                            color = ext.subtleText
                        )
                    }
                    Icon(Icons.Rounded.ChevronRight, null, tint = ext.subtleText)
                }

                Spacer(Modifier.height(8.dp))

                // 1-tap: Notification & Origin Island Settings
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(ext.chipFill)
                        .clickable {
                            haptics.trigger(HapticCue.TAP)
                            runCatching {
                                ctx.startActivity(
                                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                        putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                                    }
                                )
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Thông báo & Trung tâm thông báo",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Tắt thông báo thường để chỉ hiện gọn trên Đảo Origin (không lặp thẻ ở Trung tâm thông báo)",
                            style = MaterialTheme.typography.bodySmall,
                            color = ext.subtleText
                        )
                    }
                    Icon(Icons.Rounded.ChevronRight, null, tint = ext.subtleText)
                }

                Spacer(Modifier.height(8.dp))

                // 1-tap: System Audio Effect Panel (vivo Super Audio / Hi-Fi / Dolby)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(ext.chipFill)
                        .clickable {
                            haptics.trigger(HapticCue.TAP)
                            runCatching {
                                val eqIntent = Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL).apply {
                                    putExtra(AudioEffect.EXTRA_PACKAGE_NAME, ctx.packageName)
                                    putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
                                    if (AuralisMediaService.activeAudioSessionId > 0) {
                                        putExtra(AudioEffect.EXTRA_AUDIO_SESSION, AuralisMediaService.activeAudioSessionId)
                                    }
                                }
                                ctx.startActivity(eqIntent)
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Hiệu ứng âm thanh hệ thống (vivo Hi-Fi / EQ)",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Kết nối trực tiếp bộ xử lý âm thanh của điện thoại như Spotify",
                            style = MaterialTheme.typography.bodySmall,
                            color = ext.subtleText
                        )
                    }
                    Icon(Icons.Rounded.ChevronRight, null, tint = ext.subtleText)
                }
            }
        }

        // Brand About & Auto-Update Card
        item(key = "brand_about") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(ext.cardSurface)
                    .border(0.65.dp, ext.chromeHairline, RoundedCornerShape(22.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.auralis_brand_logo),
                        contentDescription = "Auralis",
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(13.dp))
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Auralis Music", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
                            Icon(Icons.Rounded.AutoAwesome, null, tint = ext.subtleText, modifier = Modifier.size(15.dp))
                        }
                        Text(
                            "Phiên bản v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE}) • Auto-Update",
                            style = MaterialTheme.typography.bodyMedium,
                            color = ext.subtleText
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(ext.chipFill)
                        .clickable(enabled = !isCheckingUpdate) {
                            haptics.trigger(HapticCue.TAP)
                            onCheckForUpdate()
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (isCheckingUpdate) "Đang kiểm tra bản mới..." else "Kiểm tra cập nhật ngay",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Icon(Icons.Rounded.ChevronRight, null, tint = ext.subtleText, modifier = Modifier.size(18.dp))
                }
            }
        }
    }

    if (showEditNameDialog) {
        var tempName by remember { mutableStateOf(prefs.userName) }
        AlertDialog(
            onDismissRequest = { showEditNameDialog = false },
            title = { Text("Đổi tên hiển thị") },
            text = {
                OutlinedTextField(
                    value = tempName,
                    onValueChange = { if (it.length <= 28) tempName = it },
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

    if (showCrossfadeDurationSheet) {
        ModalBottomSheet(
            onDismissRequest = { showCrossfadeDurationSheet = false },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp)
                    .padding(bottom = 32.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Thời gian chuyển bài",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(ext.chipSelectedBg)
                            .padding(horizontal = 12.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = "${prefs.crossfadeDurationSec}s",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = ext.chipSelectedFg
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Thời lượng hòa âm Equal-Power giữa cuối bài hiện tại và đầu bài tiếp theo (1s – 12s).",
                    style = MaterialTheme.typography.bodySmall,
                    color = ext.subtleText
                )
                Spacer(Modifier.height(16.dp))
                Slider(
                    value = prefs.crossfadeDurationSec.toFloat(),
                    onValueChange = { value ->
                        val sec = kotlin.math.round(value).toInt().coerceIn(1, 12)
                        if (sec != prefs.crossfadeDurationSec) {
                            haptics.trigger(HapticCue.TICK)
                            onSetCrossfadeDurationSec(sec)
                        }
                    },
                    valueRange = 1f..12f,
                    steps = 10,
                    colors = SliderDefaults.colors(
                        thumbColor = ext.chipSelectedBg,
                        activeTrackColor = ext.chipSelectedBg,
                        inactiveTrackColor = ext.chipFill
                    )
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("1s", style = MaterialTheme.typography.labelSmall, color = ext.subtleText)
                    Text("5s", style = MaterialTheme.typography.labelSmall, color = ext.subtleText)
                    Text("12s", style = MaterialTheme.typography.labelSmall, color = ext.subtleText)
                }
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(2, 3, 5, 8, 12).forEach { sec ->
                        SelectablePill(
                            text = "${sec}s",
                            selected = prefs.crossfadeDurationSec == sec,
                            onClick = {
                                haptics.trigger(HapticCue.TAP)
                                onSetCrossfadeDurationSec(sec)
                                if (!prefs.crossfadeEnabled) onSetCrossfadeEnabled(true)
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsGroupCard(
    icon: ImageVector,
    title: String,
    content: @Composable () -> Unit
) {
    val ext = LocalAuralisColors.current
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(ext.cardSurface)
            .border(0.65.dp, ext.chromeHairline, shape)
            .padding(18.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.86f),
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        Spacer(Modifier.height(14.dp))
        content()
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val ext = LocalAuralisColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = ext.subtleText)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = ext.chipSelectedFg,
                checkedTrackColor = ext.chipSelectedBg,
                uncheckedThumbColor = ext.subtleText,
                uncheckedTrackColor = ext.chipFill,
                uncheckedBorderColor = ext.chromeHairline
            )
        )
    }
}

@Composable
private fun SelectablePill(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ext = LocalAuralisColors.current
    val bg = if (selected) ext.chipSelectedBg else ext.chipFill
    val fg = if (selected) ext.chipSelectedFg else MaterialTheme.colorScheme.onSurface
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text = text, style = MaterialTheme.typography.labelLarge, color = fg, maxLines = 1)
    }
}
