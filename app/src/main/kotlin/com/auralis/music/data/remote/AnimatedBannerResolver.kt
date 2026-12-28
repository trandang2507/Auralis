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
 * Zero-Hallucination 3-Tier Animated Cover / Official MV Resolver:
 *  1) Direct YouTube Official MV (lip-synced 720p/480p H.264) when playing an Official MV directly
 *  2) Apple Music Animated Motion Cover (3:4 portrait / 1:1 HLS looping studio artwork)
 *  3) Strictly verified Paired Official YouTube MV (must carry Official MV cue, belong to the real
 *     credited artist's channel, match title/duration, and contain zero cover/rock/remix/lyric noise)
 *  4) Clean null fallback -> Now Playing displays crisp 1200px HD album art without inventing fake MVs.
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
        private const val NEGATIVE_CACHE_TTL_MS = 3L * 60L * 1000L
        private const val SAFARI_UA =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.4 Safari/605.1.15"

        private val json = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

        private val APPLE_M3U8_REGEX =
            Regex("""https://mvod\.itunes\.apple\.com/[^\s"'\\<>]+\.m3u8""", RegexOption.IGNORE_CASE)
        private val OFFICIAL_MV_CUE_REGEX =
            Regex("""\b(official\s*(music\s*)?video|official\s*mv|mv\s*official|m/v|\bmv\b|official\s*visuali[sz]er|visuali[sz]er|performance\s*video)\b""", RegexOption.IGNORE_CASE)
        private val STATIC_AUDIO_CUE_REGEX =
            Regex("""\b(official\s*audio|audio\s*only|lyric\s*video|lyrics\s*video|official\s*lyrics?|\blyrics?\b|color\s*coded|vietsub|engsub)\b""", RegexOption.IGNORE_CASE)
        private val STRICT_NOISE_REGEX = Regex(
            """\b(karaoke|cover|rock|metal|remix|mashup|sped\s*up|slowed|reverb|nightcore|8d|lofi|lo-fi|acoustic|piano|guitar|violin|drum|live|fancam|stage|concert|reaction|tutorial|trailer|teaser|preview|behind\s*the\s*scenes|making\s*of|dance\s*cover|choreography|non-official|unofficial|fanmade|fan\s*made|fan\s*video|amv|vietsub|engsub|lyric|lyrics|1\s*hour|loop|edit|tiktok|shorts|parody|tribute|beat|instrumental|ai\s*(cover|rock|version|music)|version|ver\.)\b""",
            RegexOption.IGNORE_CASE
        )
        private val FAN_CHANNEL_REGEX = Regex(
            """\b(karaoke|cover|slowed|reverb|nightcore|remix|lyrics|vietsub|engsub|fanmade|edits|radio|beats|instrumental|ai\s*music)\b""",
            RegexOption.IGNORE_CASE
        )
        private val ARTIST_SPLIT_REGEX = Regex(
            """(,|&|/|•|\s+x\s+|\s+feat\.?\s+|\s+ft\.?\s+|\s+và\s+|\s+cùng với\s+|\s+với\s+)""",
            RegexOption.IGNORE_CASE
        )
        private val PAREN_CLEAN_REGEX =
            Regex("""[\(\[\{][^)\]\}]*(official|audio|lyric|lyrics|mv|m/v|video|hd|4k|prod\.|feat\.|ft\.)[^)\]\}]*[\)\]\}]""", RegexOption.IGNORE_CASE)

        fun normalizeForMatch(raw: String): String {
            val decomposed = Normalizer.normalize(raw.lowercase(), Normalizer.Form.NFD)
            return decomposed
                .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
                .replace('đ', 'd')
                .replace(Regex("[^a-z0-9\\s]"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
        }

        fun cleanTitleForSearch(title: String): String {
            return title
                .replace(PAREN_CLEAN_REGEX, " ")
                .replace(Regex("""\s*[-|]\s*(official|mv|music video|lyric video|lyrics).*$""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("\\s+"), " ")
                .trim()
                .ifBlank { title.trim() }
        }

        fun splitCreditedArtists(artist: String): List<String> {
            return artist
                .replace(Regex(" - Topic$", RegexOption.IGNORE_CASE), "")
                .split(ARTIST_SPLIT_REGEX)
                .map {
                    it.replace(Regex("\\s+official$", RegexOption.IGNORE_CASE), "")
                        .replace(Regex("vevo$", RegexOption.IGNORE_CASE), "")
                        .trim()
                }
                .filter { seg ->
                    val norm = normalizeForMatch(seg)
                    norm.length >= 2 && norm != "auralis" && norm != "unknown artist" && norm != "various artists"
                }
        }

        fun cleanArtistForSearch(artist: String): String =
            splitCreditedArtists(artist).firstOrNull().orEmpty()

        private fun channelMatchesAnyCreditedArtist(creditedArtists: List<String>, candidateChannel: String): Boolean {
            if (creditedArtists.isEmpty()) return false
            val normChan = normalizeForMatch(candidateChannel)
            if (normChan.isBlank()) return false
            val compactChan = normChan.replace(" ", "")

            return creditedArtists.any { artist ->
                val normArt = normalizeForMatch(artist)
                if (normArt.length < 2) return@any false
                val compactArt = normArt.replace(" ", "")
                if (normChan.contains(normArt) || compactChan.contains(compactArt)) return@any true
                val artTokens = normArt.split(" ").filter { it.length >= 2 }
                artTokens.size >= 2 && artTokens.all { normChan.contains(it) }
            }
        }

        private fun titleMatchesStrict(targetTitle: String, candidateTitle: String): Boolean {
            val normTarget = normalizeForMatch(cleanTitleForSearch(targetTitle))
            val normCand = normalizeForMatch(candidateTitle)
            if (normTarget.isBlank() || normCand.isBlank()) return false

            val tokens = normTarget.split(" ").filter { it.length >= 2 }
            if (tokens.isEmpty()) return normCand.contains(normTarget)

            val matched = tokens.count { normCand.contains(it) }
            val requiredRatio = if (tokens.size <= 3) 1.0f else 0.85f
            return matched.toFloat() / tokens.size.toFloat() >= requiredRatio
        }

        private fun hasDisallowedNoise(targetTitle: String, candidateTitle: String, candidateChannel: String = ""): Boolean {
            val normTarget = normalizeForMatch(targetTitle)
            val combined = "$candidateTitle $candidateChannel"
            for (m in STRICT_NOISE_REGEX.findAll(combined)) {
                val normNoise = normalizeForMatch(m.value)
                if (normNoise.isNotBlank() && !normTarget.contains(normNoise)) {
                    return true
                }
            }
            if (candidateChannel.isNotBlank() &&
                FAN_CHANNEL_REGEX.containsMatchIn(candidateChannel) &&
                !FAN_CHANNEL_REGEX.containsMatchIn(targetTitle)
            ) {
                return true
            }
            return false
        }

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
         * Strict matcher for Apple Music catalog songs & exact artist verification.
         */
        fun isStrongTrackMatch(
            targetTitle: String,
            targetArtist: String,
            candidateTitle: String,
            candidateArtist: String
        ): Boolean {
            if (!titleMatchesStrict(targetTitle, candidateTitle)) return false
            if (hasDisallowedNoise(targetTitle, candidateTitle, candidateArtist)) return false
            val credited = splitCreditedArtists(targetArtist)
            if (credited.isEmpty()) return false
            return channelMatchesAnyCreditedArtist(credited, candidateArtist)
        }

        fun isDirectMotionVideoEligible(
            track: Track,
            directBackdrop: ResolvedVideoBackdrop?
        ): Boolean {
            if (directBackdrop == null || !directBackdrop.isLikelyMotionVideo || directBackdrop.url.isBlank()) {
                return false
            }
            val videoTitle = directBackdrop.videoTitle.ifBlank { track.title }
            val author = directBackdrop.author.ifBlank { track.displayArtist }
            if (STATIC_AUDIO_CUE_REGEX.containsMatchIn(videoTitle) && !STATIC_AUDIO_CUE_REGEX.containsMatchIn(track.title)) {
                return false
            }
            if (hasDisallowedNoise(track.title, videoTitle, author)) return false

            if (directBackdrop.musicVideoType.equals("MUSIC_VIDEO_TYPE_OMV", ignoreCase = true)) return true
            if (OFFICIAL_MV_CUE_REGEX.containsMatchIn(videoTitle) || OFFICIAL_MV_CUE_REGEX.containsMatchIn(track.title)) return true
            if (author.contains("vevo", ignoreCase = true) || videoTitle.contains("vevo", ignoreCase = true)) return true
            return false
        }

        /**
         * Zero-hallucination verifier for paired YouTube Official MVs:
         * requires explicit Official MV cue (or YouTube MUSIC_VIDEO_TYPE_OMV), real artist channel
         * ownership, zero cover/rock/remix/lyric/trailer noise, and realistic duration match.
         */
        fun isStrictOfficialMvMatch(
            targetTitle: String,
            targetArtist: String,
            candidateTitle: String,
            candidateChannel: String,
            targetDurationMs: Long = 0L,
            candidateDurationSec: Long = 0L,
            musicVideoType: String = ""
        ): Boolean {
            if (!titleMatchesStrict(targetTitle, candidateTitle)) return false
            if (STATIC_AUDIO_CUE_REGEX.containsMatchIn(candidateTitle) && !STATIC_AUDIO_CUE_REGEX.containsMatchIn(targetTitle)) {
                return false
            }
            if (hasDisallowedNoise(targetTitle, candidateTitle, candidateChannel)) return false
            val isAuthoritativeOmv = musicVideoType.equals("MUSIC_VIDEO_TYPE_OMV", ignoreCase = true)
            if (!isAuthoritativeOmv && !OFFICIAL_MV_CUE_REGEX.containsMatchIn(candidateTitle)) return false

            val credited = splitCreditedArtists(targetArtist)
            if (credited.isEmpty()) return false
            if (!channelMatchesAnyCreditedArtist(credited, candidateChannel)) return false

            if (candidateDurationSec > 0L) {
                if (candidateDurationSec < 60L || candidateDurationSec > 900L) return false
                if (targetDurationMs >= 30_000L) {
                    val targetSec = targetDurationMs / 1000.0
                    if (candidateDurationSec < targetSec * 0.65 || candidateDurationSec > targetSec * 1.85) {
                        return false
                    }
                }
            }
            return true
        }

        /**
         * Computes the intro offset (seconds) for a paired Official MV so lip-sync stays locked
         * to the studio audio & synced lyrics (matches Desktop `estimatePairedMvIntroOffsetSec`).
         */
        fun estimatePairedMvIntroOffsetSec(
            mvDurationSec: Long,
            audioDurationMs: Long,
            sponsorIntroSec: Double? = null
        ): Double {
            if (sponsorIntroSec != null && sponsorIntroSec in 0.5..120.0) {
                return sponsorIntroSec
            }
            val audioSec = if (audioDurationMs > 10_000L) audioDurationMs / 1000.0 else 0.0
            if (mvDurationSec > 0L && audioSec > 30.0) {
                val delta = mvDurationSec.toDouble() - audioSec
                if (delta >= 6.0 && delta <= 95.0) {
                    return (delta * 0.72).coerceIn(0.0, 90.0)
                }
            }
            return 0.0
        }
    }

    suspend fun resolveForTrack(track: Track): AnimatedBannerMedia? = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        cache[track.id]?.let { entry ->
            val ttl = if (entry.media != null) CACHE_TTL_MS else NEGATIVE_CACHE_TTL_MS
            if (now - entry.cachedAtMs < ttl) return@withContext entry.media
        }

        val resolved = withTimeoutOrNull(10_000L) {
            resolveInternal(track)
        }
        cache[track.id] = CacheEntry(resolved, System.currentTimeMillis())
        resolved
    }

    private suspend fun resolveInternal(track: Track): AnimatedBannerMedia? = coroutineScope {
        val isYtTrack = track.source == TrackSource.YOUTUBE && track.id.length == 11

        val directBackdropDeferred = async {
            if (!isYtTrack) null
            else ytClient.getCachedVideoBackdrop(track.id) ?: ytClient.resolveVideoBackdrop(track.id)
        }

        val appleMotionDeferred = async {
            runCatching { resolveAppleMusicMotionCover(track.title, track.displayArtist) }.getOrNull()
        }

        val directBackdrop = directBackdropDeferred.await()

        // 1) Playing a real Official MV / VEVO / Visualizer directly -> always prefer lip-synced MV!
        if (directBackdrop != null && isDirectMotionVideoEligible(track, directBackdrop)) {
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

        // 2) Apple Music studio Animated Motion Cover (3:4 tall portrait / 1:1 looping artwork)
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

        // 3) Strict Paired Official MV lookup across YouTube Web (Official Music Video + Official MV) & YTM Videos
        val cleanTitle = cleanTitleForSearch(track.title)
        val primaryArtist = cleanArtistForSearch(track.displayArtist)
        if (cleanTitle.isBlank() || primaryArtist.isBlank()) return@coroutineScope null

        val webOmvDef = async {
            runCatching { ytClient.searchYoutubeWeb("$cleanTitle $primaryArtist Official Music Video", 6) }
                .getOrDefault(emptyList())
        }
        val webMvDef = async {
            runCatching { ytClient.searchYoutubeWeb("$cleanTitle $primaryArtist Official MV", 6) }
                .getOrDefault(emptyList())
        }
        val ytmVidDef = async {
            runCatching { ytClient.searchMusicVideos("$cleanTitle $primaryArtist", 6) }
                .getOrDefault(emptyList())
        }

        val seenIds = HashSet<String>().apply { add(track.id) }
        val rawCandidates = ArrayList<Track>()
        for (c in webOmvDef.await() + webMvDef.await() + ytmVidDef.await()) {
            if (c.id.length == 11 && seenIds.add(c.id)) {
                rawCandidates.add(c)
            }
        }

        val credited = splitCreditedArtists(track.displayArtist)
        val rankedCandidates = rawCandidates
            .filter { cand ->
                if (STATIC_AUDIO_CUE_REGEX.containsMatchIn(cand.title) && !STATIC_AUDIO_CUE_REGEX.containsMatchIn(track.title)) {
                    return@filter false
                }
                if (hasDisallowedNoise(track.title, cand.title, cand.displayArtist)) return@filter false
                titleMatchesStrict(track.title, cand.title)
            }
            .sortedByDescending { cand ->
                var score = 0
                if (channelMatchesAnyCreditedArtist(credited, cand.displayArtist)) score += 6
                if (OFFICIAL_MV_CUE_REGEX.containsMatchIn(cand.title)) score += 4
                if (Regex("""official\s*(music\s*)?video|official\s*mv""", RegexOption.IGNORE_CASE).containsMatchIn(cand.title)) {
                    score += 2
                }
                score
            }
            .take(6)

        for (cand in rankedCandidates) {
            val pairedBackdrop = ytClient.resolveVideoBackdrop(cand.id) ?: continue
            if (!pairedBackdrop.isLikelyMotionVideo) continue

            val verified = isStrictOfficialMvMatch(
                targetTitle = track.title,
                targetArtist = track.displayArtist,
                candidateTitle = pairedBackdrop.videoTitle.ifBlank { cand.title },
                candidateChannel = pairedBackdrop.author.ifBlank { cand.displayArtist },
                targetDurationMs = track.durationMs,
                candidateDurationSec = pairedBackdrop.durationSec,
                musicVideoType = pairedBackdrop.musicVideoType
            )
            if (!verified) continue

            val sponsorIntroSec = fetchSponsorBlockIntroOffsetSec(cand.id)
            val introSec = estimatePairedMvIntroOffsetSec(
                mvDurationSec = pairedBackdrop.durationSec,
                audioDurationMs = track.durationMs,
                sponsorIntroSec = sponsorIntroSec
            )
            return@coroutineScope AnimatedBannerMedia(
                trackId = track.id,
                videoUrl = pairedBackdrop.url,
                userAgent = pairedBackdrop.userAgent,
                isHls = false,
                syncToAudio = true,
                startOffsetMs = (introSec * 1000.0).toLong().coerceAtLeast(0L),
                kind = AnimatedBannerKind.YOUTUBE_PAIRED_MV
            )
        }
        null
    }

    private fun fetchSponsorBlockIntroOffsetSec(videoId: String): Double? {
        if (videoId.length != 11) return null
        return runCatching {
            val sbClient = httpClient.newBuilder()
                .connectTimeout(2, TimeUnit.SECONDS)
                .readTimeout(2, TimeUnit.SECONDS)
                .build()
            val req = Request.Builder()
                .url("https://sponsor.ajay.app/api/skipSegments?videoID=$videoId&category=music_offtopic")
                .header("User-Agent", SAFARI_UA)
                .build()
            sbClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val raw = resp.body?.string() ?: return@use null
                val arr = json.parseToJsonElement(raw).jsonArray
                var bestEnd: Double? = null
                for (elem in arr) {
                    val seg = elem.jsonObject["segment"]?.jsonArray ?: continue
                    val start = seg.getOrNull(0)?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: continue
                    val end = seg.getOrNull(1)?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: continue
                    if (start <= 2.5 && end > start && end <= 120.0) {
                        if (bestEnd == null || end > bestEnd) bestEnd = end
                    }
                }
                bestEnd
            }
        }.getOrNull()
    }

    private fun resolveAppleMusicMotionCover(title: String, artist: String): String? {
        val cleanTitle = cleanTitleForSearch(title)
        val cleanArtist = cleanArtistForSearch(artist)
        val query = listOf(cleanTitle, cleanArtist).filter { it.isNotBlank() }.joinToString(" ").trim()
        if (query.length < 2) return null

        val encoded = URLEncoder.encode(query, "UTF-8")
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
