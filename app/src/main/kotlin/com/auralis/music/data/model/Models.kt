package com.auralis.music.data.model

import kotlinx.serialization.Serializable

enum class TrackSource {
    YOUTUBE,
    LOCAL,
    DOWNLOADED
}

@Serializable
data class Track(
    val id: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val durationMs: Long = 0L,
    val artworkUrl: String? = null,
    val source: TrackSource = TrackSource.YOUTUBE,
    val mediaUri: String = "",
    val isFavorite: Boolean = false,
    val localDownloadPath: String? = null,
    val playCount: Int = 0,
    val lastPlayedAt: Long = 0L,
    val totalListenMs: Long = 0L,
    val quickSkipCount: Int = 0,
    val musicVideoType: String = "",
    val playCountApprox: Long = 0L,
    val playCountLabel: String = "",
    val isTopResult: Boolean = false
) {
    val displayArtist: String
        get() = artist.ifBlank { "Nghệ sĩ chưa rõ" }

    val formattedDuration: String
        get() = formatMillis(durationMs)

    val playbackUriString: String
        get() = when {
            !localDownloadPath.isNullOrBlank() -> "file://$localDownloadPath"
            source == TrackSource.LOCAL && mediaUri.isNotBlank() -> mediaUri
            else -> "auralis://yt/$id"
        }
}

@Serializable
data class HomeSection(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val tracks: List<Track>
)

data class PlaylistSummary(
    val id: Long,
    val name: String,
    val coverUrl: String?,
    val trackCount: Int,
    val createdAt: Long
)

data class LyricLine(
    val timeMs: Long,
    val text: String
)

data class LyricsResult(
    val syncedLines: List<LyricLine> = emptyList(),
    val plainLyrics: String? = null,
    val source: String = "LRCLib"
) {
    val hasSynced: Boolean get() = syncedLines.isNotEmpty()
    val hasAny: Boolean get() = syncedLines.isNotEmpty() || !plainLyrics.isNullOrBlank()
}

data class ResolvedStream(
    val url: String,
    val mimeType: String,
    val bitrate: Int,
    val userAgent: String,
    val clientName: String,
    val contentLength: Long? = null,
    val requireBoundedRange: Boolean = false,
    val resolvedAtMs: Long = System.currentTimeMillis()
)

enum class ThemeMode(val labelVi: String) {
    SYSTEM("Theo hệ thống"),
    DARK("Tối (Dark)"),
    LIGHT("Sáng (Light)")
}

enum class BlurStyle(val labelVi: String) {
    LIQUID_MESH("Liquid Mesh Blur"),
    ALBUM_BLUR("Bìa Album Mờ Sâu"),
    AURORA_GLOW("Quầng Sáng Cực Quang")
}

enum class LyricStyle(val labelVi: String) {
    LUMINOUS("Hào quang sâu"),
    KINETIC_TILT("Folia 3D động"),
    MINIMAL_FUME("Tối giản giữa"),
    GLASS_MV_CARD("Kính nổi MV")
}

enum class RepeatModeState {
    OFF,
    ALL,
    ONE
}

enum class AudioQualityPref(val labelVi: String, val targetBitrateKbps: Int) {
    HIGH("Cao nhất (Hi-Fi)", 256),
    MEDIUM("Cân bằng (128kbps)", 128),
    LOW("Tiết kiệm dữ liệu (64kbps)", 64)
}

enum class EqPreset(val labelVi: String, val bandOffsetsMb: List<Short>) {
    FLAT("Cân bằng (Flat)", listOf(0, 0, 0, 0, 0)),
    AURORA_WIDE("Auralis Signature", listOf(350, 150, -50, 250, 400)),
    BASS_BOOST("Tăng Bass sâu", listOf(550, 350, 0, -50, 100)),
    VOCAL_CLARITY("Giọng hát nổi bật", listOf(-150, 100, 450, 350, 100)),
    LO_FI_WARM("Lo-Fi ấm áp", listOf(300, 250, 50, -200, -350)),
    ELECTRONIC("EDM / Dance", listOf(450, 250, -100, 250, 450))
}

val PARAMETRIC_EQ_FREQS_HZ: List<Float> = listOf(60f, 170f, 400f, 1000f, 3500f, 10000f)
val PARAMETRIC_EQ_LABELS: List<String> = listOf("60Hz", "170Hz", "400Hz", "1kHz", "3.5kHz", "10kHz")

val PARAMETRIC_EQ_PRESETS: LinkedHashMap<String, List<Float>> = linkedMapOf(
    "Phẳng" to listOf(0f, 0f, 0f, 0f, 0f, 0f),
    "Trầm sâu" to listOf(6.0f, 4.2f, 1.5f, 0f, 1.2f, 2.0f),
    "Giọng hát" to listOf(-1.5f, 0f, 2.5f, 4.2f, 3.2f, 1.0f),
    "Rạp chiếu" to listOf(4.5f, 2.5f, -1.0f, 1.5f, 3.8f, 5.0f),
    "Acoustic" to listOf(2.0f, 1.5f, 2.2f, 1.8f, 3.0f, 2.5f),
    "Đêm khuya" to listOf(-2.0f, 1.5f, 2.5f, 1.0f, -1.5f, -3.0f)
)

fun formatMillis(ms: Long): String {
    if (ms <= 0L) return "0:00"
    val totalSeconds = ms / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}
