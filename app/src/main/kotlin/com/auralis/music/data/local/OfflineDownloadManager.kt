package com.auralis.music.data.local

import android.content.Context
import com.auralis.music.data.model.Track
import com.auralis.music.data.model.TrackSource
import com.auralis.music.data.remote.YouTubeMusicClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream

class OfflineDownloadManager(
    private val context: Context,
    private val ytClient: YouTubeMusicClient,
    private val dao: AuralisDao,
    private val okHttpClient: OkHttpClient
) {
    private val _activeDownloads = MutableStateFlow<Map<String, Float>>(emptyMap())
    val activeDownloads: StateFlow<Map<String, Float>> = _activeDownloads.asStateFlow()

    private val downloadsDir: File
        get() = File(context.filesDir, "downloads").apply { mkdirs() }

    suspend fun downloadTrack(track: Track): Result<File> = withContext(Dispatchers.IO) {
        if (track.source == TrackSource.LOCAL) {
            return@withContext Result.failure(IllegalArgumentException("Nhạc đã có sẵn trên máy"))
        }
        _activeDownloads.update { it + (track.id to 0.05f) }
        val result = runCatching {
            val resolved = ytClient.resolveAudioStream(track.id, targetBitrateKbps = 256)
                ?: error("Không thể lấy luồng âm thanh để tải về")
            val ext = if (resolved.mimeType.contains("webm")) "webm" else "m4a"
            val outFile = File(downloadsDir, "${track.id}.$ext")
            val tmpFile = File(downloadsDir, "${track.id}.$ext.part")

            if (resolved.requireBoundedRange && (resolved.contentLength ?: 0L) > 0L) {
                val total = resolved.contentLength!!
                val chunkSize = 512L * 1024L
                FileOutputStream(tmpFile).use { output ->
                    var pos = 0L
                    while (pos < total) {
                        val end = minOf(pos + chunkSize - 1L, total - 1L)
                        val chunkReq = Request.Builder()
                            .url(resolved.url)
                            .header("User-Agent", resolved.userAgent)
                            .header("Range", "bytes=$pos-$end")
                            .build()
                        okHttpClient.newCall(chunkReq).execute().use { resp ->
                            if (!resp.isSuccessful) error("Tải phân đoạn thất bại (HTTP ${resp.code})")
                            val bytes = resp.body?.bytes() ?: error("Nội dung phân đoạn trống")
                            output.write(bytes)
                            pos += bytes.size
                            _activeDownloads.update { it + (track.id to (pos.toFloat() / total.toFloat()).coerceIn(0.05f, 0.99f)) }
                        }
                    }
                }
            } else {
                val req = Request.Builder()
                    .url(resolved.url)
                    .header("User-Agent", resolved.userAgent)
                    .build()

                okHttpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("Tải xuống thất bại (HTTP ${resp.code})")
                    val body = resp.body ?: error("Nội dung tải xuống trống")
                    val total = body.contentLength().coerceAtLeast(1L)
                    body.byteStream().use { input ->
                        FileOutputStream(tmpFile).use { output ->
                            val buffer = ByteArray(16 * 1024)
                            var copied = 0L
                            while (true) {
                                val read = input.read(buffer)
                                if (read <= 0) break
                                output.write(buffer, 0, read)
                                copied += read
                                val progress = (copied.toFloat() / total.toFloat()).coerceIn(0.05f, 0.99f)
                                _activeDownloads.update { it + (track.id to progress) }
                            }
                        }
                    }
                }
            }
            if (outFile.exists()) outFile.delete()
            tmpFile.renameTo(outFile)

            val existing = dao.getTrackById(track.id)
            val entity = TrackEntity.fromModel(
                track.copy(
                    isFavorite = existing?.isFavorite ?: track.isFavorite,
                    playCount = existing?.playCount ?: track.playCount,
                    lastPlayedAt = existing?.lastPlayedAt ?: System.currentTimeMillis(),
                    localDownloadPath = outFile.absolutePath,
                    source = TrackSource.DOWNLOADED
                )
            )
            dao.upsertTrack(entity)
            outFile
        }
        _activeDownloads.update { it - track.id }
        result
    }

    suspend fun deleteDownload(trackId: String) = withContext(Dispatchers.IO) {
        val existing = dao.getTrackById(trackId) ?: return@withContext
        existing.localDownloadPath?.let { path ->
            runCatching { File(path).delete() }
        }
        dao.setDownloadPath(trackId, null, TrackSource.YOUTUBE.name)
    }
}
