package com.auralis.music.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import com.auralis.music.data.model.PlaylistSummary
import com.auralis.music.data.model.Track
import com.auralis.music.data.model.TrackSource
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "tracks")
data class TrackEntity(
    @PrimaryKey val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val artworkUrl: String?,
    val source: String,
    val mediaUri: String,
    val isFavorite: Boolean,
    val localDownloadPath: String?,
    val playCount: Int,
    val lastPlayedAt: Long
) {
    fun toModel(): Track = Track(
        id = id,
        title = title,
        artist = artist,
        album = album,
        durationMs = durationMs,
        artworkUrl = artworkUrl,
        source = runCatching { TrackSource.valueOf(source) }.getOrDefault(TrackSource.YOUTUBE),
        mediaUri = mediaUri,
        isFavorite = isFavorite,
        localDownloadPath = localDownloadPath,
        playCount = playCount,
        lastPlayedAt = lastPlayedAt
    )

    companion object {
        fun fromModel(t: Track): TrackEntity = TrackEntity(
            id = t.id,
            title = t.title,
            artist = t.artist,
            album = t.album,
            durationMs = t.durationMs,
            artworkUrl = t.artworkUrl,
            source = t.source.name,
            mediaUri = t.mediaUri,
            isFavorite = t.isFavorite,
            localDownloadPath = t.localDownloadPath,
            playCount = t.playCount,
            lastPlayedAt = t.lastPlayedAt
        )
    }
}

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val coverUrl: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "playlist_tracks",
    primaryKeys = ["playlistId", "trackId"]
)
data class PlaylistTrackEntity(
    val playlistId: Long,
    val trackId: String,
    val addedAt: Long = System.currentTimeMillis()
)

@Dao
interface AuralisDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTrack(track: TrackEntity)

    @Query("SELECT * FROM tracks WHERE id = :id LIMIT 1")
    suspend fun getTrackById(id: String): TrackEntity?

    @Query("SELECT * FROM tracks WHERE isFavorite = 1 ORDER BY lastPlayedAt DESC, title ASC")
    fun observeFavorites(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE isFavorite = 1 ORDER BY lastPlayedAt DESC LIMIT 50")
    suspend fun getFavoritesSnapshot(): List<TrackEntity>

    @Query("SELECT * FROM tracks WHERE lastPlayedAt > 0 ORDER BY lastPlayedAt DESC LIMIT 40")
    fun observeHistory(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE lastPlayedAt > 0 ORDER BY lastPlayedAt DESC LIMIT 30")
    suspend fun getHistorySnapshot(): List<TrackEntity>

    @Query("SELECT * FROM tracks WHERE localDownloadPath IS NOT NULL AND localDownloadPath != '' ORDER BY lastPlayedAt DESC")
    fun observeDownloads(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE localDownloadPath IS NOT NULL AND localDownloadPath != ''")
    suspend fun getDownloadsSnapshot(): List<TrackEntity>

    @Query("UPDATE tracks SET isFavorite = :favorite WHERE id = :id")
    suspend fun setFavorite(id: String, favorite: Boolean)

    @Query("UPDATE tracks SET localDownloadPath = :path, source = :source WHERE id = :id")
    suspend fun setDownloadPath(id: String, path: String?, source: String)

    @Query("UPDATE tracks SET playCount = playCount + 1, lastPlayedAt = :now WHERE id = :id")
    suspend fun recordPlay(id: String, now: Long = System.currentTimeMillis())

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylist(playlist: PlaylistEntity): Long

    @Query("DELETE FROM playlists WHERE id = :playlistId")
    suspend fun deletePlaylist(playlistId: Long)

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :playlistId")
    suspend fun clearPlaylistTracks(playlistId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addTrackToPlaylist(ref: PlaylistTrackEntity)

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :playlistId AND trackId = :trackId")
    suspend fun removeTrackFromPlaylist(playlistId: Long, trackId: String)

    @Query(
        """
        SELECT p.id, p.name,
               COALESCE(p.coverUrl, (SELECT t.artworkUrl FROM tracks t INNER JOIN playlist_tracks pt2 ON t.id = pt2.trackId WHERE pt2.playlistId = p.id ORDER BY pt2.addedAt DESC LIMIT 1)) AS coverUrl,
               (SELECT COUNT(*) FROM playlist_tracks pt WHERE pt.playlistId = p.id) AS trackCount,
               p.createdAt
        FROM playlists p
        ORDER BY p.createdAt DESC
        """
    )
    fun observePlaylistSummaries(): Flow<List<PlaylistSummary>>

    @Query(
        """
        SELECT t.* FROM tracks t
        INNER JOIN playlist_tracks pt ON t.id = pt.trackId
        WHERE pt.playlistId = :playlistId
        ORDER BY pt.addedAt DESC
        """
    )
    fun observePlaylistTracks(playlistId: Long): Flow<List<TrackEntity>>

    @Query("SELECT * FROM playlists ORDER BY createdAt DESC")
    suspend fun getAllPlaylistsSnapshot(): List<PlaylistEntity>

    @Query(
        """
        SELECT t.* FROM tracks t
        INNER JOIN playlist_tracks pt ON t.id = pt.trackId
        WHERE pt.playlistId = :playlistId
        ORDER BY pt.addedAt ASC
        """
    )
    suspend fun getPlaylistTracksSnapshot(playlistId: Long): List<TrackEntity>
}

@Database(
    entities = [TrackEntity::class, PlaylistEntity::class, PlaylistTrackEntity::class],
    version = 1,
    exportSchema = false
)
abstract class AuralisDatabase : RoomDatabase() {
    abstract fun dao(): AuralisDao

    companion object {
        @Volatile
        private var instance: AuralisDatabase? = null

        fun getInstance(context: Context): AuralisDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AuralisDatabase::class.java,
                    "auralis_music.db"
                ).fallbackToDestructiveMigration().build().also { instance = it }
            }
    }
}
