package com.auralis.music.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

@Serializable
data class RemoteDesktopState(
    val title: String = "Chưa phát bài hát",
    val artist: String = "Auralis Desktop",
    val artworkUrl: String = "",
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val volume: Float = 0.85f
)

/**
 * Native LAN Remote Control client for Auralis Desktop's built-in Connect Server (port 47921).
 * Lets the phone act as a wireless remote control for the PC over the same Wi-Fi network.
 */
class AuralisConnectClient(baseClient: OkHttpClient) {
    private val client: OkHttpClient = baseClient.newBuilder()
        .connectTimeout(2500, TimeUnit.MILLISECONDS)
        .readTimeout(2500, TimeUnit.MILLISECONDS)
        .writeTimeout(2500, TimeUnit.MILLISECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    companion object {
        const val DEFAULT_PORT = 47921

        fun normalizeBaseUrl(rawInput: String): String {
            var s = rawInput.trim().trimEnd('/')
            if (s.isBlank()) return ""
            if (!s.startsWith("http://", ignoreCase = true) && !s.startsWith("https://", ignoreCase = true)) {
                s = "http://$s"
            }
            val afterScheme = s.substringAfter("://")
            if (!afterScheme.contains(":")) {
                s = "$s:$DEFAULT_PORT"
            }
            return s
        }
    }

    suspend fun fetchState(rawBaseUrl: String): Result<RemoteDesktopState> = withContext(Dispatchers.IO) {
        runCatching {
            val base = normalizeBaseUrl(rawBaseUrl)
            require(base.isNotBlank()) { "Hãy nhập địa chỉ IP hoặc link Auralis Connect từ máy tính." }
            val req = Request.Builder()
                .url("$base/api/state")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Máy tính không phản hồi (HTTP ${resp.code})")
                val body = resp.body?.string().orEmpty()
                json.decodeFromString<RemoteDesktopState>(body)
            }
        }
    }

    suspend fun sendCommand(rawBaseUrl: String, type: String, value: Float? = null): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val base = normalizeBaseUrl(rawBaseUrl)
                require(base.isNotBlank()) { "Chưa kết nối tới máy tính." }
                val payload = if (value != null) {
                    """{"type":"$type","value":${value.coerceIn(0f, 1f)}}"""
                } else {
                    """{"type":"$type"}"""
                }
                val req = Request.Builder()
                    .url("$base/api/command")
                    .post(payload.toRequestBody(jsonMediaType))
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("Gửi lệnh thất bại (HTTP ${resp.code})")
                }
            }
        }
}
