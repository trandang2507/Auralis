package com.auralis.music.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auralis.music.BuildConfig
import com.auralis.music.R
import com.auralis.music.ui.theme.LocalAuralisColors
import com.auralis.music.update.AppUpdateUiState
import com.auralis.music.update.UpdateDownloadPhase
import kotlin.math.roundToInt

/**
 * Full-screen Liquid Glass Force Update / Optional Update gate.
 * When [state.isMandatory] is true, consumes all touches & blocks Back navigation so users on
 * outdated builds must update once online (while offline playback remains allowed when disconnected).
 */
@Composable
fun AppUpdateGateOverlay(
    state: AppUpdateUiState,
    onStartUpdate: () -> Unit,
    onDismissOptional: () -> Unit,
    onOpenBrowserFallback: () -> Unit,
    modifier: Modifier = Modifier
) {
    val visible = state.isDialogVisible && state.release != null
    val release = state.release

    BackHandler(enabled = visible) {
        if (!state.isMandatory) {
            onDismissOptional()
        }
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(240)) + scaleIn(initialScale = 0.94f, animationSpec = spring(dampingRatio = 0.82f, stiffness = 360f)),
        exit = fadeOut(tween(180)) + scaleOut(targetScale = 0.96f, animationSpec = tween(160)),
        modifier = modifier.fillMaxSize()
    ) {
        val ext = LocalAuralisColors.current
        val scrim = if (ext.isDark) Color(0xE8060609) else Color(0xD8F2F3F7)
        val cardBg = if (ext.isDark) Color(0xFF14151B) else Color(0xFFFFFFFF)
        val cardBorder = if (ext.isDark) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.10f)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(scrim)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {
                        if (!state.isMandatory && state.phase != UpdateDownloadPhase.DOWNLOADING) {
                            onDismissOptional()
                        }
                    }
                )
                .padding(horizontal = 24.dp),
            contentAlignment = Alignment.Center
        ) {
            if (release != null) {
                val animatedProgress by animateFloatAsState(
                    targetValue = state.downloadProgress.coerceIn(0f, 1f),
                    animationSpec = tween(140),
                    label = "updateDownloadProgress"
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(28.dp))
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    cardBg,
                                    if (ext.isDark) Color(0xFF0E0F14) else Color(0xFFF6F7FB)
                                )
                            )
                        )
                        .border(1.dp, cardBorder, RoundedCornerShape(28.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {}
                        )
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Brand emblem + update halo
                    Box(contentAlignment = Alignment.BottomEnd) {
                        Image(
                            painter = painterResource(id = R.drawable.auralis_brand_logo),
                            contentDescription = "Auralis",
                            modifier = Modifier
                                .size(68.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .border(1.dp, cardBorder, RoundedCornerShape(18.dp))
                        )
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(ext.chipSelectedBg)
                                .border(2.dp, cardBg, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SystemUpdate,
                                contentDescription = null,
                                tint = ext.chipSelectedFg,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }

                    Spacer(Modifier.height(16.dp))

                    // Status pill
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (state.isMandatory) ext.accentRose.copy(alpha = 0.16f)
                                else ext.chipFill
                            )
                            .padding(horizontal = 12.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = if (state.isMandatory) "BẮT BUỘC CẬP NHẬT" else "BẢN CẬP NHẬT MỚI",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.6.sp
                            ),
                            color = if (state.isMandatory) ext.accentRose else MaterialTheme.colorScheme.onSurface
                        )
                    }

                    Spacer(Modifier.height(12.dp))

                    Text(
                        text = "Auralis ${release.versionName}",
                        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.ExtraBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center
                    )

                    Spacer(Modifier.height(4.dp))

                    val sizeText = if (release.sizeBytes > 0L) {
                        " • ${formatMegabytes(release.sizeBytes)}"
                    } else ""
                    Text(
                        text = "Đang dùng v${BuildConfig.VERSION_NAME} → v${release.versionName}$sizeText",
                        style = MaterialTheme.typography.bodySmall,
                        color = ext.subtleText,
                        textAlign = TextAlign.Center
                    )

                    Spacer(Modifier.height(16.dp))

                    // Changelog card
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 160.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(ext.chipFill)
                            .padding(14.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        Text(
                            text = "Có gì mới:",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = release.changelog,
                            style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.86f)
                        )
                    }

                    Spacer(Modifier.height(16.dp))

                    // Live phase feedback
                    when (state.phase) {
                        UpdateDownloadPhase.DOWNLOADING -> {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Đang tải gói cài đặt...",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    val pct = (animatedProgress * 100f).roundToInt()
                                    val bytesLabel = if (state.totalBytes > 0L) {
                                        "${formatMegabytes(state.downloadedBytes)} / ${formatMegabytes(state.totalBytes)} ($pct%)"
                                    } else {
                                        formatMegabytes(state.downloadedBytes)
                                    }
                                    Text(
                                        text = bytesLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ext.subtleText
                                    )
                                }
                                Spacer(Modifier.height(8.dp))
                                LinearProgressIndicator(
                                    progress = { animatedProgress },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(CircleShape),
                                    color = ext.chipSelectedBg,
                                    trackColor = ext.chipFill
                                )
                            }
                            Spacer(Modifier.height(14.dp))
                        }

                        UpdateDownloadPhase.VERIFYING -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(vertical = 6.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = ext.chipSelectedBg
                                )
                                Text(
                                    text = "Đang xác thực toàn vẹn SHA-256...",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Spacer(Modifier.height(10.dp))
                        }

                        UpdateDownloadPhase.NEED_INSTALL_PERMISSION -> {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(ext.chipFill)
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Security,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Hãy bật \"Cho phép từ nguồn này\" để cài đè giữ nguyên toàn bộ nhạc & playlist.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Spacer(Modifier.height(12.dp))
                        }

                        UpdateDownloadPhase.READY_TO_INSTALL -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(vertical = 4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = Color(0xFF2ED573),
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Đã tải xong & xác thực sạch — chạm nút dưới để cài đè.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Spacer(Modifier.height(12.dp))
                        }

                        UpdateDownloadPhase.ERROR -> {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(ext.accentRose.copy(alpha = 0.14f))
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ErrorOutline,
                                    contentDescription = null,
                                    tint = ext.accentRose,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = state.errorMessage ?: "Tải bản cập nhật thất bại.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ext.accentRose
                                )
                            }
                            Spacer(Modifier.height(12.dp))
                        }

                        else -> Unit
                    }

                    // Primary CTA
                    val isBusy = state.phase == UpdateDownloadPhase.DOWNLOADING || state.phase == UpdateDownloadPhase.VERIFYING
                    val primaryLabel = when (state.phase) {
                        UpdateDownloadPhase.DOWNLOADING -> "Đang tải xuống..."
                        UpdateDownloadPhase.VERIFYING -> "Đang xác thực..."
                        UpdateDownloadPhase.NEED_INSTALL_PERMISSION -> "Mở quyền cài đặt ứng dụng"
                        UpdateDownloadPhase.READY_TO_INSTALL -> "Cài đặt ngay"
                        UpdateDownloadPhase.ERROR -> "Thử tải lại"
                        else -> "Cập nhật ngay"
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (isBusy) ext.chipFill else ext.chipSelectedBg)
                            .clickable(enabled = !isBusy, onClick = onStartUpdate),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        if (!isBusy) {
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = null,
                                tint = ext.chipSelectedFg,
                                modifier = Modifier.size(19.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(
                            text = primaryLabel,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = if (isBusy) ext.subtleText else ext.chipSelectedFg
                        )
                    }

                    if (!state.isMandatory && !isBusy) {
                        Spacer(Modifier.height(10.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(42.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(ext.chipFill)
                                .clickable(onClick = onDismissOptional),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Để sau",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    // Browser fallback link
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = onOpenBrowserFallback)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.OpenInBrowser,
                            contentDescription = null,
                            tint = ext.subtleText,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "Tải trực tiếp qua trình duyệt (GitHub)",
                            style = MaterialTheme.typography.labelSmall,
                            color = ext.subtleText
                        )
                    }
                }
            }
        }
    }
}

private fun formatMegabytes(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes / (1024.0 * 1024.0)
    return String.format("%.1f MB", mb)
}
