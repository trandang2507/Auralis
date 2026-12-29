package com.auralis.music.data.remote

import com.auralis.music.data.model.LyricLine
import com.auralis.music.data.model.LyricsResult
import com.auralis.music.playback.SmartRecommendationEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToLong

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

    private val sponsorClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .connectTimeout(2500, TimeUnit.MILLISECONDS)
            .readTimeout(2500, TimeUnit.MILLISECONDS)
            .callTimeout(3000, TimeUnit.MILLISECONDS)
            .build()
    }

    companion object {
        private val TIMESTAMP_REGEX = Regex("""\[(\d{1,2}):(\d{2})(?:\.(\d{1,3}))?]""")
        private val NON_ALNUM_REGEX = Regex("[^a-z0-9\\s]")
        private val MULTI_SPACE_REGEX = Regex("\\s+")
        private val DERIVATIVE_LRC_REGEX = Regex(
            "\\b(paused|slowed|sped up|nightcore|acoustic|live|remix|karaoke)\\b",
            RegexOption.IGNORE_CASE
        )

        private fun normalizeForLrc(raw: String?): String {
            val folded = SmartRecommendationEngine.stripDiacritics(raw)
            return MULTI_SPACE_REGEX.replace(NON_ALNUM_REGEX.replace(folded, " "), " ").trim()
        }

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

        fun shiftSyncedLines(lines: List<LyricLine>, offsetMs: Long): List<LyricLine> {
            if (lines.isEmpty() || offsetMs == 0L) return lines
            return lines.map { line ->
                line.copy(timeMs = (line.timeMs + offsetMs).coerceAtLeast(0L))
            }
        }

        fun cleanTrackTitle(title: String): String =
            title
                .replace(Regex("""\((?:official|lyric|lyrics|audio|music|mv|m/v|hd|4k|prod\.|feat\.|ft\.)[^)]*\)""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""\[(?:official|lyric|lyrics|audio|music|mv|m/v|hd|4k)[^\]]*]""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""\s*\|\s*.*$"""), "")
                .trim()

        data class LrcCandidateMeta(
            val trackName: String,
            val artistName: String,
            val durationSec: Double?,
            val hasSynced: Boolean,
            val hasPlain: Boolean
        )

        /**
         * Duration-aware LRCLib candidate ranker (1:1 parity with Auralis Desktop):
         * Strongly prefers synced lyrics with closest duration match to the playing track so a 302s Studio song
         * never grabs a 209s cut or an 890s short-film MV LRC.
         */
        fun selectBestCandidateIndex(
            candidates: List<LrcCandidateMeta>,
            targetTitle: String,
            targetArtist: String,
            targetDurationMs: Long
        ): Int {
            if (candidates.isEmpty()) return -1
            val normTitle = normalizeForLrc(targetTitle)
            val normArtist = normalizeForLrc(targetArtist)
            val targetSec = targetDurationMs.coerceAtLeast(0L) / 1000.0

            var bestIdx = -1
            var bestScore = Double.NEGATIVE_INFINITY

            candidates.forEachIndexed { idx, c ->
                if (!c.hasSynced && !c.hasPlain) return@forEachIndexed
                var score = if (c.hasSynced) 100.0 else 20.0

                val cTitle = normalizeForLrc(c.trackName)
                val cArtist = normalizeForLrc(c.artistName)
                if (normTitle.isNotBlank()) {
                    if (cTitle == normTitle) score += 24.0
                    else if (cTitle.contains(normTitle) || normTitle.contains(cTitle)) score += 12.0
                }
                if (normArtist.isNotBlank() && (cArtist.contains(normArtist) || normArtist.contains(cArtist))) {
                    score += 18.0
                }
                if (DERIVATIVE_LRC_REGEX.containsMatchIn(cTitle) && !DERIVATIVE_LRC_REGEX.containsMatchIn(normTitle)) {
                    score -= 28.0
                }

                val cDur = c.durationSec
                if (targetSec >= 20.0 && cDur != null && cDur > 10.0) {
                    val diff = abs(cDur - targetSec)
                    score += when {
                        diff <= 2.5 -> 45.0
                        diff <= 5.5 -> 28.0
                        diff <= 12.0 -> 10.0
                        diff <= 30.0 -> -18.0
                        else -> -min(80.0, 32.0 + diff * 0.25)
                    }
                }

                if (score > bestScore) {
                    bestScore = score
                    bestIdx = idx
                }
            }
            return bestIdx
        }
    }

    suspend fun fetchLyrics(
        title: String,
        artist: String,
        durationMs: Long,
        videoId: String? = null
    ): LyricsResult = withContext(Dispatchers.IO) {
        val cleanTitle = cleanTrackTitle(title)
        val cleanArtist = artist
            .replace(Regex("""\s*-\s*Topic$""", RegexOption.IGNORE_CASE), "")
            .split(Regex(",|&|\\bvà\\b|\\bcùng với\\b", RegexOption.IGNORE_CASE))
            .firstOrNull().orEmpty()
            .trim()
        val durSec = if (durationMs > 5_000L) (durationMs / 1000.0).roundToLong() else 0L
        val durBucket = if (durSec > 0L) ((durSec + 1L) / 2L) * 2L else 0L
        val key = "${videoId.orEmpty()}|${cleanTitle.lowercase(Locale.ROOT)}|${cleanArtist.lowercase(Locale.ROOT)}|$durBucket"
        cache[key]?.let { return@withContext it }

        var chosenObj: JsonObject? = null

        // 1. Exact /api/get when duration is known
        if (cleanTitle.isNotBlank() && cleanArtist.isNotBlank()) {
            val exactUrl = "https://lrclib.net/api/get".toHttpUrl().newBuilder()
                .addQueryParameter("track_name", cleanTitle)
                .addQueryParameter("artist_name", cleanArtist)
                .apply {
                    if (durSec > 0L) addQueryParameter("duration", durSec.toString())
                }
                .build()
            val exact = fetchJsonObject(exactUrl.toString())
            if (exact != null) {
                val synced = exact["syncedLyrics"]?.jsonPrimitive?.contentOrNull
                val plain = exact["plainLyrics"]?.jsonPrimitive?.contentOrNull
                if (!synced.isNullOrBlank() || !plain.isNullOrBlank()) {
                    chosenObj = exact
                }
            }
        }

        // 2. Duration-aware /api/search fallback
        if (chosenObj == null || chosenObj["syncedLyrics"]?.jsonPrimitive?.contentOrNull.isNullOrBlank()) {
            val q = "$cleanTitle $cleanArtist".trim()
            if (q.isNotBlank()) {
                val searchUrl = "https://lrclib.net/api/search".toHttpUrl().newBuilder()
                    .addQueryParameter("q", q)
                    .build()
                val bestObj = runCatching {
                    val req = Request.Builder()
                        .url(searchUrl)
                        .header("User-Agent", "AuralisMusic/2.5.17 (Android)")
                        .build()
                    okHttpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@use null
                        val raw = resp.body?.string() ?: return@use null
                        val objects = json.parseToJsonElement(raw).jsonArray.map { it.jsonObject }
                        val metas = objects.map { o ->
                            LrcCandidateMeta(
                                trackName = o["trackName"]?.jsonPrimitive?.contentOrNull
                                    ?: o["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                                artistName = o["artistName"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                                durationSec = o["duration"]?.jsonPrimitive?.doubleOrNull,
                                hasSynced = !o["syncedLyrics"]?.jsonPrimitive?.contentOrNull.isNullOrBlank(),
                                hasPlain = !o["plainLyrics"]?.jsonPrimitive?.contentOrNull.isNullOrBlank()
                            )
                        }
                        val bestIdx = selectBestCandidateIndex(metas, cleanTitle, cleanArtist, durationMs)
                        if (bestIdx in objects.indices) objects[bestIdx] else null
                    }
                }.getOrNull()
                if (bestObj != null && (chosenObj == null || !bestObj["syncedLyrics"]?.jsonPrimitive?.contentOrNull.isNullOrBlank())) {
                    chosenObj = bestObj
                }
            }
        }

        val finalResult = if (chosenObj != null) {
            var parsed = parseLyricsObject(chosenObj)
            val lrcDurSec = chosenObj["duration"]?.jsonPrimitive?.doubleOrNull ?: 0.0

            // 3. Direct-MV Auto Alignment: when playing an Official MV directly that is >=5s longer than the Studio LRC,
            // shift LRC timestamps by SponsorBlock's opening non-music intro segment so lyrics align right on the vocal!
            if (parsed.hasSynced &&
                !videoId.isNullOrBlank() &&
                videoId.length == 11 &&
                durSec >= 30L &&
                lrcDurSec >= 30.0 &&
                (durSec - lrcDurSec) >= 5.0
            ) {
                val extraSec = durSec - lrcDurSec
                val sbIntroSec = fetchSponsorBlockIntroEndSec(videoId, durSec.toDouble())
                if (sbIntroSec != null && sbIntroSec >= 2.0 && sbIntroSec <= extraSec + 8.0) {
                    parsed = parsed.copy(
                        syncedLines = shiftSyncedLines(parsed.syncedLines, (sbIntroSec * 1000.0).roundToLong())
                    )
                }
            }
            parsed
        } else {
            LyricsResult()
        }

        cache[key] = finalResult
        finalResult
    }

    private fun fetchSponsorBlockIntroEndSec(videoId: String, videoDurSec: Double): Double? = runCatching {
        val url = "https://sponsor.ajay.app/api/skipSegments?videoID=$videoId&categories=%5B%22music_offtopic%22%2C%22intro%22%5D"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "AuralisMusic/2.5.17 (Android)")
            .build()
        sponsorClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val raw = resp.body?.string() ?: return@use null
            val arr = json.parseToJsonElement(raw).jsonArray
            val bestEnd = arr.mapNotNull { elem ->
                val seg = elem.jsonObject["segment"]?.jsonArray ?: return@mapNotNull null
                if (seg.size != 2) return@mapNotNull null
                val start = seg[0].jsonPrimitive.doubleOrNull ?: return@mapNotNull null
                val end = seg[1].jsonPrimitive.doubleOrNull ?: return@mapNotNull null
                if (start <= 6.0 && end > 2.0) end else null
            }.maxOrNull() ?: return@use null
            if (videoDurSec > 0.0 && bestEnd >= videoDurSec * 0.45) null else bestEnd
        }
    }.getOrNull()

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
            .header("User-Agent", "AuralisMusic/2.5.17 (Android)")
            .build()
        okHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val raw = resp.body?.string() ?: return@use null
            json.parseToJsonElement(raw).jsonObject
        }
    }.getOrNull()
}
