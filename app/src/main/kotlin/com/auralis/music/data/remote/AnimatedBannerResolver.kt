package com.auralis.music.data.remote

import com.auralis.music.data.model.Track
import com.auralis.music.data.model.TrackSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

enum class AnimatedBannerKind(val badgeLabel: String) {
    APPLE_MOTION("MOTION"),
    YOUTUBE_DIRECT_MV("MV"),
    YOUTUBE_PAIRED_MV("MV")
}

data class AnimatedBannerMedia(
    val trackId: String,
    val videoUrl: String,
    val userAgent: String,
    val isHls: Boolean,
    val syncToAudio: Boolean,
    val startOffsetMs: Long,
    val kind: AnimatedBannerKind,
    val resolvedAtMs: Long = System.currentTimeMillis()
)

/**
 * 3-Tier Flagship Animated Cover / MV Banner Resolver:
 *  1) Direct YouTube Official MV (lip-synced 720p/480p H.264) when playing an MV directly
 *  2) Apple Music Animated Motion Cover (bespoke 3:4 portrait / 1:1 HLS looping studio artwork)
 *  3) Paired Official YouTube MV (looping canvas highlight past dark intro logos) for "- Topic" audio tracks
 *  4) Graceful null fallback -> Now Playing displays crisp 1200px HD cover with subtle cinema breathing drift
 */
class AnimatedBannerResolver(
    baseHttpClient: OkHttpClient,
    private val ytClient: YouTubeMusicClient
) {
    private val httpClient: OkHttpClient = baseHttpClient.newBuilder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private data class CacheEntry(val media: AnimatedBannerMedia?, val cachedAtMs: Long)
    private val cache = ConcurrentHashMap<String, CacheEntry>()

    companion object {
        private const val CACHE_TTL_MS = 35L * 60L * 1000L
        private const val NEGATIVE_CACHE_TTL_MS = 10L * 60L * 1000L
        private const val SAFARI_UA =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.4 Safari/605.1.15"

        private val json = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

        private val APPLE_M3U8_REGEX =
            Regex("""https://mvod\.itunes\.apple\.com/[^\s"'\\<>]+\.m3u8""", RegexOption.IGNORE_CASE)
        private val MV_TITLE_HINT_REGEX =
            Regex("""\b(official\s*(music\s*)?video|official\s*mv|mv\s*official|m/v|\bmv\b|visualizer)\b""", RegexOption.IGNORE_CASE)
        private val NOISE_TITLE_REGEX =
            Regex("""\b(karaoke|cover|sped\s*up|slowed|reverb|nightcore|8d|1\s*hour|reaction|guitar\s*tutorial|piano\s*tutorial)\b""", RegexOption.IGNORE_CASE)
        private val PAREN_CLEAN_REGEX =
            Regex("""[\(\[\{][^)\]\}]*(official|audio|lyric|lyrics|mv|m/v|video|hd|4k|prod\.|feat\.|ft\.)[^)\]\}]*[\)\]\}]""", RegexOption.IGNORE_CASE)

        fun normalizeForMatch(raw: String): String {
            val decomposed = Normalizer.normalize(raw.lowercase(), Normalizer.Form.NFD)
            val stripped = decomposed
                .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
                .replace('đ', 'd')
                .replace(Regex("[^a-z0-9\\s]"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            return stripped
        }

        fun cleanTitleForSearch(title: String): String {
            return title
                .replace(PAREN_CLEAN_REGEX, " ")
                .replace(Regex("""\s*-\s*(official|mv|music video|lyric video).*$""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("\\s+"), " ")
                .trim()
                .ifBlank { title.trim() }
        }

        fun cleanArtistForSearch(artist: String): String {
            return artist
                .removeSuffix(" - Topic")
                .removeSuffix(" Official")
                .split(",", "&", " x ", " X ", " feat.", " ft.")
                .firstOrNull()
                ?.trim()
                .orEmpty()
        }

        /**
         * Extracts Apple Music animated cover HLS `.m3u8` URLs from an Apple Music album HTML page.
         * Prioritizes the 3:4 tall portrait motion artwork (`motionDetailTall` / `width":2048`)
         * crafted specifically for full-bleed mobile Now Playing screens over the 1:1 square loop.
         */
        fun extractPreferredAppleMotionUrl(html: String): String? {
            val matches = APPLE_M3U8_REGEX.findAll(html).toList()
            if (matches.isEmpty()) return null

            var tallUrl: String? = null
            var fallbackUrl: String? = null

            for (m in matches) {
                val url = m.value
                if (fallbackUrl == null) fallbackUrl = url
                val ctxStart = (m.range.first - 140).coerceAtLeast(0)
                val before = html.substring(ctxStart, m.range.first)
                val looksTall = before.contains("motionDetailTall", ignoreCase = true) ||
                    before.contains("editorial-video--tall", ignoreCase = true) ||
                    before.contains("\"width\":2048", ignoreCase = true) ||
                    before.contains("\"height\":2732", ignoreCase = true) ||
                    before.contains("3x4", ignoreCase = true)
                if (looksTall) {
                    tallUrl = url
                    break
                }
            }
            return tallUrl ?: fallbackUrl
        }

        /**
         * Verifies that a candidate MV / iTunes track actually matches the playing song
         * (prevents showing unrelated videos, karaoke tracks, or random covers).
         */
        fun isStrongTrackMatch(
            targetTitle: String,
            targetArtist: String,
            candidateTitle: String,
            candidateArtist: String
        ): Boolean {
            val normTargetTitle = normalizeForMatch(cleanTitleForSearch(targetTitle))
            val normCandTitle = normalizeForMatch(candidateTitle)
            if (normTargetTitle.isBlank() || normCandTitle.isBlank()) return false

            // Reject karaoke / cover / sped-up / tutorial unless the user's own track asks for it
            if (NOISE_TITLE_REGEX.containsMatchIn(candidateTitle) &&
                !NOISE_TITLE_REGEX.containsMatchIn(targetTitle)
            ) {
                return false
            }

            val titleTokens = normTargetTitle.split(" ").filter { it.length >= 2 }
            val titleHit = if (titleTokens.isEmpty()) {
                normCandTitle.contains(normTargetTitle)
            } else {
                val matched = titleTokens.count { normCandTitle.contains(it) }
                matched.toFloat() / titleTokens.size.toFloat() >= 0.65f
            }
            if (!titleHit) return false

            val normTargetArtist = normalizeForMatch(cleanArtistForSearch(targetArtist))
            if (normTargetArtist.isBlank() || normTargetArtist == "auralis" || normTargetArtist == "unknown artist") {
                return true
            }
            val combinedCand = normalizeForMatch("$candidateTitle $candidateArtist")
            val artistTokens = normTargetArtist.split(" ").filter { it.length >= 2 }
            if (artistTokens.isEmpty()) return true
            return artistTokens.any { combinedCand.contains(it) }
        }
    }

    suspend fun resolveForTrack(track: Track): AnimatedBannerMedia? = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        cache[track.id]?.let { entry ->
            val ttl = if (entry.media != null) CACHE_TTL_MS else NEGATIVE_CACHE_TTL_MS
            if (now - entry.cachedAtMs < ttl) return@withContext entry.media
        }

        val resolved = withTimeoutOrNull(7_500L) {
            resolveInternal(track)
        }
        cache[track.id] = CacheEntry(resolved, System.currentTimeMillis())
        resolved
    }

    private suspend fun resolveInternal(track: Track): AnimatedBannerMedia? = coroutineScope {
        val isYtTrack = track.source == TrackSource.YOUTUBE && track.id.length == 11
        val titleExplicitlyMv = MV_TITLE_HINT_REGEX.containsMatchIn(track.title)

        // Check direct YouTube video stream (already cached during audio playback = 0ms!)
        val directBackdropDeferred = async {
            if (!isYtTrack) null
            else ytClient.getCachedVideoBackdrop(track.id) ?: ytClient.resolveVideoBackdrop(track.id)
        }

        // Check Apple Music Animated Motion Cover in parallel
        val appleMotionDeferred = async {
            runCatching { resolveAppleMusicMotionCover(track.title, track.displayArtist) }.getOrNull()
        }

        val directBackdrop = directBackdropDeferred.await()

        // 1) If playing a direct Official MV whose title explicitly marks MV/Video -> prioritize real lip-synced MV!
        if (directBackdrop != null && directBackdrop.isLikelyMotionVideo && titleExplicitlyMv) {
            appleMotionDeferred.cancel()
            return@coroutineScope AnimatedBannerMedia(
                trackId = track.id,
                videoUrl = directBackdrop.url,
                userAgent = directBackdrop.userAgent,
                isHls = false,
                syncToAudio = true,
                startOffsetMs = 0L,
                kind = AnimatedBannerKind.YOUTUBE_DIRECT_MV
            )
        }

        // 2) Apple Music bespoke studio Animated Motion Cover (3:4 tall portrait / 1:1 looping artwork)
        val appleUrl = appleMotionDeferred.await()
        if (!appleUrl.isNullOrBlank()) {
            return@coroutineScope AnimatedBannerMedia(
                trackId = track.id,
                videoUrl = appleUrl,
                userAgent = SAFARI_UA,
                isHls = true,
                syncToAudio = false,
                startOffsetMs = 0L,
                kind = AnimatedBannerKind.APPLE_MOTION
            )
        }

        // 3) Direct YouTube motion video / visualizer / live performance (not a static "- Topic" Art Track!)
        if (directBackdrop != null && directBackdrop.isLikelyMotionVideo) {
            return@coroutineScope AnimatedBannerMedia(
                trackId = track.id,
                videoUrl = directBackdrop.url,
                userAgent = directBackdrop.userAgent,
                isHls = false,
                syncToAudio = true,
                startOffsetMs = 0L,
                kind = AnimatedBannerKind.YOUTUBE_DIRECT_MV
            )
        }

        // 4) Static "- Topic" Audio Track or Local Track -> find paired Official Music Video on YouTube Music!
        val cleanTitle = cleanTitleForSearch(track.title)
        val cleanArtist = cleanArtistForSearch(track.displayArtist)
        val searchQuery = listOf(cleanTitle, cleanArtist).filter { it.isNotBlank() }.joinToString(" ")
        if (searchQuery.isBlank()) return@coroutineScope null

        val mvCandidates = runCatching { ytClient.searchMusicVideos(searchQuery, limit = 6) }.getOrDefault(emptyList())
        val bestMv = mvCandidates.firstOrNull { cand ->
            cand.id != track.id &&
                cand.id.length == 11 &&
                isStrongTrackMatch(track.title, track.displayArtist, cand.title, cand.displayArtist)
        } ?: return@coroutineScope null

        val pairedBackdrop = ytClient.resolveVideoBackdrop(bestMv.id) ?: return@coroutineScope null
        if (!pairedBackdrop.isLikelyMotionVideo) return@coroutineScope null

        // Skip dark studio intro logos on paired MVs so dynamic motion appears immediately
        val startOffset = if (pairedBackdrop.durationSec >= 90L) 14_000L else 0L
        AnimatedBannerMedia(
            trackId = track.id,
            videoUrl = pairedBackdrop.url,
            userAgent = pairedBackdrop.userAgent,
            isHls = false,
            syncToAudio = false,
            startOffsetMs = startOffset,
            kind = AnimatedBannerKind.YOUTUBE_PAIRED_MV
        )
    }

    private fun resolveAppleMusicMotionCover(title: String, artist: String): String? {
        val cleanTitle = cleanTitleForSearch(title)
        val cleanArtist = cleanArtistForSearch(artist)
        val query = listOf(cleanTitle, cleanArtist).filter { it.isNotBlank() }.joinToString(" ").trim()
        if (query.length < 2) return null

        val encoded = URLEncoder.encode(query, "UTF-8")
        // Search Vietnam catalog first (best for V-Pop), then US catalog fallback
        for (country in listOf("vn", "us")) {
            val url = "https://itunes.apple.com/search?term=$encoded&media=music&entity=song&country=$country&limit=5"
            val body = fetchText(url) ?: continue
            val results = runCatching {
                json.parseToJsonElement(body).jsonObject["results"]?.jsonArray
            }.getOrNull() ?: continue

            val matchedAlbumUrl = results.firstNotNullOfOrNull { item ->
                val obj = item.jsonObject
                val rTrack = obj["trackName"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val rArtist = obj["artistName"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val albumUrl = obj["collectionViewUrl"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (albumUrl.startsWith("https://music.apple.com/") &&
                    isStrongTrackMatch(title, artist, rTrack, rArtist)
                ) albumUrl else null
            } ?: continue

            val albumHtml = fetchText(matchedAlbumUrl) ?: continue
            val m3u8 = extractPreferredAppleMotionUrl(albumHtml)
            if (!m3u8.isNullOrBlank()) return m3u8
        }
        return null
    }

    private fun fetchText(url: String): String? {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", SAFARI_UA)
                .header("Accept-Language", "vi-VN,vi;q=0.9,en-US;q=0.8")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                resp.body?.string()?.takeIf { it.isNotBlank() }
            }
        }.getOrNull()
    }
}
