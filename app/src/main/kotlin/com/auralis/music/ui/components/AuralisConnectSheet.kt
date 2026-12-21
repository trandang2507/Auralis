package com.auralis.music.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.auralis.music.data.remote.RemoteDesktopState
import com.auralis.music.ui.effects.HapticCue
import com.auralis.music.ui.effects.LocalAuralisHaptics
import com.auralis.music.ui.theme.LocalAuralisColors

data class ConnectRemoteUiState(
    val activeUrl: String = "",
    val isConnecting: Boolean = false,
    val isConnected: Boolean = false,
    val remoteState: RemoteDesktopState? = null,
    val errorMessage: String? = null
)

/**
 * Native Auralis Connect LAN Remote Control Bottom Sheet:
 * Connects directly to Auralis Desktop (`http://<PC-IP>:47921`) over local Wi-Fi
 * to control Play/Pause, Next, Previous, and PC Volume right from the phone app.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuralisConnectBottomSheet(
    savedUrl: String,
    uiState: ConnectRemoteUiState,
    onConnect: (String) -> Unit,
    onDisconnect: () -> Unit,
    onCommand: (type: String, value: Float?) -> Unit,
    onDismiss: () -> Unit
) {
    val ext = LocalAuralisColors.current
    val haptics = LocalAuralisHaptics.current
    var addressInput by remember(savedUrl) { mutableStateOf(uiState.activeUrl.ifBlank { savedUrl }) }

    DisposableEffect(Unit) {
        onDispose { onDisconnect() }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp)
                .padding(bottom = 32.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(ext.chipFill),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Computer, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Auralis Connect",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Điều khiển Auralis Desktop cùng mạng Wi-Fi",
                        style = MaterialTheme.typography.bodySmall,
                        color = ext.subtleText
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(
                            if (uiState.isConnected) Color(0xFF2ED573).copy(alpha = 0.18f)
                            else ext.chipFill
                        )
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = if (uiState.isConnected) "Đã kết nối" else "Chưa kết nối",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = if (uiState.isConnected) Color(0xFF2ED573) else ext.subtleText
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = addressInput,
                    onValueChange = { addressInput = it },
                    placeholder = { Text("192.168.1.x:47921") },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Rounded.Wifi, null, modifier = Modifier.size(18.dp)) },
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = {
                        haptics.trigger(HapticCue.TAP)
                        if (uiState.isConnected) onDisconnect() else onConnect(addressInput)
                    },
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ext.chipSelectedBg,
                        contentColor = ext.chipSelectedFg
                    ),
                    modifier = Modifier.height(54.dp)
                ) {
                    if (uiState.isConnecting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = ext.chipSelectedFg
                        )
                    } else {
                        Text(if (uiState.isConnected) "Ngắt" else "Kết nối", fontWeight = FontWeight.Bold)
                    }
                }
            }

            if (!uiState.errorMessage.isNullOrBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = uiState.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Spacer(Modifier.height(16.dp))

            val remote = uiState.remoteState
            if (uiState.isConnected && remote != null) {
                var localVol by remember(remote.volume) { mutableFloatStateOf(remote.volume.coerceIn(0f, 1f)) }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(ext.cardSurface)
                        .border(0.75.dp, ext.chromeHairline, RoundedCornerShape(22.dp))
                        .padding(16.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(62.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(ext.chipFill),
                            contentAlignment = Alignment.Center
                        ) {
                            if (remote.artworkUrl.isNotBlank()) {
                                AsyncImage(
                                    model = remote.artworkUrl,
                                    contentDescription = remote.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.matchParentSize()
                                )
                            } else {
                                Icon(Icons.Rounded.Computer, null, tint = ext.subtleText)
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = remote.title,
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = remote.artist,
                                style = MaterialTheme.typography.bodyMedium,
                                color = ext.subtleText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Spacer(Modifier.height(18.dp))

                    // Big Tactile Remote Transport Row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .clip(CircleShape)
                                .background(ext.chipFill)
                                .clickable {
                                    haptics.trigger(HapticCue.SKIP)
                                    onCommand("prev", null)
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.SkipPrevious, "Bài trước", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(28.dp))
                        }

                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(CircleShape)
                                .background(ext.chipSelectedBg)
                                .clickable {
                                    haptics.trigger(HapticCue.PLAY)
                                    onCommand("toggle", null)
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (remote.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (remote.isPlaying) "Tạm dừng" else "Phát",
                                tint = ext.chipSelectedFg,
                                modifier = Modifier.size(34.dp)
                            )
                        }

                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .clip(CircleShape)
                                .background(ext.chipFill)
                                .clickable {
                                    haptics.trigger(HapticCue.SKIP)
                                    onCommand("next", null)
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.SkipNext, "Bài tiếp theo", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(28.dp))
                        }
                    }

                    Spacer(Modifier.height(14.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.VolumeUp, null, tint = ext.subtleText, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(10.dp))
                        Slider(
                            value = localVol,
                            onValueChange = {
                                localVol = it
                                onCommand("volume", it)
                            },
                            valueRange = 0f..1f,
                            colors = SliderDefaults.colors(
                                thumbColor = ext.chipSelectedBg,
                                activeTrackColor = ext.chipSelectedBg,
                                inactiveTrackColor = ext.chipFill
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "${(localVol * 100).toInt()}%",
                            style = MaterialTheme.typography.labelMedium,
                            color = ext.subtleText
                        )
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(ext.chipFill)
                        .padding(16.dp)
                ) {
                    Text(
                        text = "Mở Auralis Desktop trên máy tính → Cài đặt → Kết nối điện thoại → bật Auralis Connect, rồi nhập địa chỉ IP hiển thị vào ô trên.",
                        style = MaterialTheme.typography.bodySmall,
                        color = ext.subtleText
                    )
                }
            }
        }
    }
}
