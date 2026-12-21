package com.auralis.music.data.local

import com.auralis.music.BuildConfig
import com.auralis.music.data.model.ThemeMode
import com.auralis.music.data.model.Track
import com.auralis.music.data.model.TrackSource
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Cross-platform JSON Backup & Sync Manager (100% compatible with Auralis Desktop `.json` backups!).
 * Allows seamless one-file transfer of Favorites, Playlists, History, Profile, 6-Band EQ,
 * Crossfade, Skip Silence, and Lyric Tuning between PC and Android without any cloud account.
 */
@Serializable
data class AuralisBackupEnvelope(
    val app: String = "Auralis",
    val exportedAt: String = "",
    val version: String = BuildConfig.VERSION_NAME,
    val data: AuralisBackupPayload = AuralisBackupPayload()
)

@Serializable
data class AuralisBackupPayload(
    val profile: BackupProfile = BackupProfile(),
    val settings: BackupSettings = BackupSettings(),
    val favorites: List<BackupTrack> = emptyList(),
    val playlists: List<BackupPlaylist> = emptyList(),
    val history: List<BackupTrack> = emptyList()
)

@Serializable
data class BackupProfile(
    val userName: String = "",
    val memberNumber: String = "",
    val joinedDate: String = ""
)

@Serializable
data class BackupSettings(
    val themeMode: String = "dark",
    val eqEnabled: Boolean = false,
    val eqPreset: String = "Phẳng",
    val eqBands: List<Float> = listOf(0f, 0f, 0f, 0f, 0f, 0f),
    val loudnessNorm: Boolean = true,
    val skipSilence: Boolean = false,
    val crossfadeMode: String = "gapless",
    val crossfadeSec: Int = 5,
    val playbackRate: Float = 1.0f,
    val lyricScale: Int = 100,
    val lyricOffsetMs: Int = 0,
    val lyricDistanceBlur: Boolean = true,
    val lyricGlow: Boolean = true,
    val dataSaver: Boolean = false,
    val restoreLastSession: Boolean = true
)

@Serializable
data class BackupTrack(
    val id: String,
    val title: String,
    val artist: String = "",
    val album: String = "",
    val durationMs: Long = 0L,
    val artworkUrl: String? = null,
    val source: String = "YOUTUBE"
)

@Serializable
data class BackupPlaylist(
    val id: String = "",
    val name: String,
    val tracks: List<BackupTrack> = emptyList()
)

data class BackupRestoreSummary(
    val favoritesRestored: Int,
    val playlistsRestored: Int,
    val historyRestored: Int
)

class AuralisBackupManager(
    private val dao: AuralisDao,
    private val preferences: PreferencesRepository
) {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }

    suspend fun exportToJson(): String {
        val prefs = preferences.preferencesFlow.first()
        val favs = dao.getFavoritesSnapshot().map { it.toModel().toBackupTrack() }
        val hist = dao.getHistorySnapshot().map { it.toModel().toBackupTrack() }
        val playlists = dao.getAllPlaylistsSnapshot().map { pl ->
            val tracks = dao.getPlaylistTracksSnapshot(pl.id).map { it.toModel().toBackupTrack() }
            BackupPlaylist(
                id = "pl_${pl.id}",
                name = pl.name,
                tracks = tracks
            )
        }

        val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }

        val envelope = AuralisBackupEnvelope(
            app = "Auralis",
            exportedAt = isoFmt.format(Date()),
            version = BuildConfig.VERSION_NAME,
            data = AuralisBackupPayload(
                profile = BackupProfile(
                    userName = prefs.userName,
                    memberNumber = prefs.memberNumber,
                    joinedDate = prefs.joinedDateText
                ),
                settings = BackupSettings(
                    themeMode = when (prefs.themeMode) {
                        ThemeMode.LIGHT -> "light"
                        ThemeMode.SYSTEM -> "system"
                        ThemeMode.DARK -> "dark"
                    },
                    eqEnabled = prefs.eqEnabled,
                    eqPreset = prefs.eqPresetName,
                    eqBands = PreferencesRepository.normalizeBands(prefs.eqBandsDb),
                    loudnessNorm = prefs.loudnessNormEnabled,
                    skipSilence = prefs.skipSilenceEnabled,
                    crossfadeMode = if (prefs.crossfadeEnabled) "crossfade" else "gapless",
                    crossfadeSec = prefs.crossfadeDurationSec,
                    playbackRate = prefs.playbackSpeed,
                    lyricScale = (prefs.lyricScale * 100f).toInt().coerceIn(80, 145),
                    lyricOffsetMs = prefs.lyricOffsetMs,
                    lyricDistanceBlur = prefs.lyricDistanceBlur,
                    lyricGlow = prefs.lyricGlow,
                    dataSaver = prefs.dataSaverEnabled,
                    restoreLastSession = prefs.restoreLastSession
                ),
                favorites = favs,
                playlists = playlists,
                history = hist
            )
        )
        return json.encodeToString(envelope)
    }

    suspend fun importFromJson(rawJson: String): BackupRestoreSummary {
        val payload = parsePayload(rawJson)

        val theme = when (payload.settings.themeMode.lowercase(Locale.ROOT)) {
            "light" -> ThemeMode.LIGHT
            "system" -> ThemeMode.SYSTEM
            "dark" -> ThemeMode.DARK
            else -> null
        }

        preferences.applyImportedPreferences(
            userName = payload.profile.userName,
            themeMode = theme,
            eqEnabled = payload.settings.eqEnabled,
            eqPresetName = payload.settings.eqPreset,
            eqBandsDb = payload.settings.eqBands.takeIf { it.size == 6 },
            loudnessNorm = payload.settings.loudnessNorm,
            skipSilence = payload.settings.skipSilence,
            crossfadeEnabled = payload.settings.crossfadeMode.equals("crossfade", ignoreCase = true),
            crossfadeSec = payload.settings.crossfadeSec,
            playbackSpeed = payload.settings.playbackRate,
            lyricScale = (payload.settings.lyricScale.toFloat() / 100f).coerceIn(0.80f, 1.45f),
            lyricOffsetMs = payload.settings.lyricOffsetMs,
            lyricDistanceBlur = payload.settings.lyricDistanceBlur,
            lyricGlow = payload.settings.lyricGlow,
            dataSaver = payload.settings.dataSaver,
            restoreLastSession = payload.settings.restoreLastSession
        )

        var favCount = 0
        payload.favorites.forEach { bt ->
            if (bt.id.isNotBlank() && bt.source.uppercase(Locale.ROOT) != "LOCAL") {
                val existing = dao.getTrackById(bt.id)
                if (existing == null) {
                    dao.upsertTrack(TrackEntity.fromModel(bt.toTrack(isFavorite = true)))
                } else {
                    dao.setFavorite(bt.id, true)
                }
                favCount++
            }
        }

        var histCount = 0
        val baseTime = System.currentTimeMillis()
        payload.history.forEachIndexed { idx, bt ->
            if (bt.id.isNotBlank() && bt.source.uppercase(Locale.ROOT) != "LOCAL") {
                val existing = dao.getTrackById(bt.id)
                if (existing == null) {
                    dao.upsertTrack(
                        TrackEntity.fromModel(
                            bt.toTrack(isFavorite = false).copy(lastPlayedAt = baseTime - idx * 1000L)
                        )
                    )
                }
                histCount++
            }
        }

        val existingPlaylistsByName = dao.getAllPlaylistsSnapshot().associateBy { it.name.trim().lowercase(Locale.ROOT) }
        var plCount = 0
        payload.playlists.forEach { bp ->
            val cleanName = bp.name.trim()
            if (cleanName.isBlank()) return@forEach
            val playable = bp.tracks.filter { it.id.isNotBlank() && it.source.uppercase(Locale.ROOT) != "LOCAL" }
            val existingPl = existingPlaylistsByName[cleanName.lowercase(Locale.ROOT)]
            val plId = existingPl?.id ?: dao.insertPlaylist(
                PlaylistEntity(
                    name = cleanName,
                    coverUrl = playable.firstOrNull()?.artworkUrl
                )
            )
            playable.forEach { bt ->
                if (dao.getTrackById(bt.id) == null) {
                    dao.upsertTrack(TrackEntity.fromModel(bt.toTrack(isFavorite = false)))
                }
                dao.addTrackToPlaylist(PlaylistTrackEntity(playlistId = plId, trackId = bt.id))
            }
            plCount++
        }

        return BackupRestoreSummary(
            favoritesRestored = favCount,
            playlistsRestored = plCount,
            historyRestored = histCount
        )
    }

    fun parsePayload(rawJson: String): AuralisBackupPayload {
        val trimmed = rawJson.trim()
        require(trimmed.startsWith("{")) { "Tệp sao lưu không phải định dạng JSON hợp lệ." }
        return runCatching {
            val env = json.decodeFromString<AuralisBackupEnvelope>(trimmed)
            if (env.data.favorites.isNotEmpty() || env.data.playlists.isNotEmpty() ||
                env.data.profile.userName.isNotBlank() || trimmed.contains("\"data\"")
            ) {
                env.data
            } else {
                json.decodeFromString<AuralisBackupPayload>(trimmed)
            }
        }.getOrElse {
            json.decodeFromString<AuralisBackupPayload>(trimmed)
        }
    }

    private fun Track.toBackupTrack(): BackupTrack = BackupTrack(
        id = id,
        title = title,
        artist = artist,
        album = album,
        durationMs = durationMs,
        artworkUrl = artworkUrl,
        source = if (source == TrackSource.LOCAL) "LOCAL" else "YOUTUBE"
    )

    private fun BackupTrack.toTrack(isFavorite: Boolean): Track = Track(
        id = id,
        title = title.ifBlank { "Bài hát" },
        artist = artist,
        album = album,
        durationMs = durationMs,
        artworkUrl = artworkUrl,
        source = TrackSource.YOUTUBE,
        isFavorite = isFavorite
    )
}
