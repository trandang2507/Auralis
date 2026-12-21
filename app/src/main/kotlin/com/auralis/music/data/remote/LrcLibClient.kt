package com.auralis.music.data.remote

import com.auralis.music.data.model.LyricLine
import com.auralis.music.data.model.LyricsResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class LrcLibClient(
    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val cache = ConcurrentHashMap<String, LyricsResult>()

    companion object {
        private val TIMESTAMP_REGEX = Regex("""\[(\d{1,2}):(\d{2})(?:\.(\d{1,3}))?]""")

        fun parseLrc(syncedLrc: String): List<LyricLine> {
            val lines = mutableListOf<LyricLine>()
            syncedLrc.lineSequence().forEach { raw ->
                val matches = TIMESTAMP_REGEX.findAll(raw).toList()
                if (matches.isEmpty()) return@forEach
                val text = raw.replace(TIMESTAMP_REGEX, "").trim()
                if (text.isBlank()) return@forEach
                matches.forEach { m ->
                    val min = m.groupValues[1].toLongOrNull() ?: 0L
                    val sec = m.groupValues[2].toLongOrNull() ?: 0L
                    val fracRaw = m.groupValues[3]
                    val ms = when (fracRaw.length) {
                        1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
                        2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
                        3 -> fracRaw.toLongOrNull() ?: 0L
                        else -> 0L
                    }
                    lines.add(LyricLine(timeMs = (min * 60L + sec) * 1000L + ms, text = text))
                }
            }
            return lines.sortedBy { it.timeMs }
        }

        fun cleanTrackTitle(title: String): String =
            title
                .replace(Regex("""\((?:official|lyric|audio|music|mv|hd|4k|prod\.|feat\.|ft\.)[^)]*\)""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""\[(?:official|lyric|audio|music|mv|hd|4k)[^\]]*]""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""\s*\|\s*.*$"""), "")
                .trim()
    }

    suspend fun fetchLyrics(
        title: String,
        artist: String,
        durationMs: Long
    ): LyricsResult = withContext(Dispatchers.IO) {
        val cleanTitle = cleanTrackTitle(title)
        val cleanArtist = artist.substringBefore(",").substringBefore("&").trim()
        val key = "${cleanTitle.lowercase()}|${cleanArtist.lowercase()}"
        cache[key]?.let { return@withContext it }

        // 1. Exact get endpoint
        val exactUrl = "https://lrclib.net/api/get".toHttpUrl().newBuilder()
            .addQueryParameter("track_name", cleanTitle)
            .addQueryParameter("artist_name", cleanArtist)
            .apply {
                if (durationMs > 0L) addQueryParameter("duration", (durationMs / 1000L).toString())
            }
            .build()

        val exact = fetchJsonObject(exactUrl.toString())
        if (exact != null) {
            val res = parseLyricsObject(exact)
            if (res.hasAny) {
                cache[key] = res
                return@withContext res
            }
        }

        // 2. Search fallback
        val searchUrl = "https://lrclib.net/api/search".toHttpUrl().newBuilder()
            .addQueryParameter("q", "$cleanTitle $cleanArtist".trim())
            .build()

        val searchResult = runCatching {
            val req = Request.Builder()
                .url(searchUrl)
                .header("User-Agent", "AuralisMusic/1.0.0 (Android)")
                .build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val raw = resp.body?.string() ?: return@use null
                val arr = json.parseToJsonElement(raw).jsonArray
                val preferred = arr.map { it.jsonObject }
                    .sortedByDescending { !it["syncedLyrics"]?.jsonPrimitive?.contentOrNull.isNullOrBlank() }
                    .firstOrNull()
                preferred?.let { parseLyricsObject(it) }
            }
        }.getOrNull() ?: LyricsResult()

        cache[key] = searchResult
        searchResult
    }

    private fun parseLyricsObject(obj: JsonObject): LyricsResult {
        val syncedRaw = obj["syncedLyrics"]?.jsonPrimitive?.contentOrNull
        val plainRaw = obj["plainLyrics"]?.jsonPrimitive?.contentOrNull
        val parsedLines = if (!syncedRaw.isNullOrBlank()) parseLrc(syncedRaw) else emptyList()
        return LyricsResult(
            syncedLines = parsedLines,
            plainLyrics = plainRaw?.takeIf { it.isNotBlank() },
            source = "LRCLib"
        )
    }

    private fun fetchJsonObject(url: String): JsonObject? = runCatching {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "AuralisMusic/1.0.0 (Android)")
            .build()
        okHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val raw = resp.body?.string() ?: return@use null
            json.parseToJsonElement(raw).jsonObject
        }
    }.getOrNull()
}
