package com.auralis.music.data.remote

import com.auralis.music.data.model.HomeSection
import com.auralis.music.data.model.ResolvedStream
import com.auralis.music.data.model.Track
import com.auralis.music.data.model.TrackSource
import com.auralis.music.data.remote.yt.AuralisEjsCipherSolver
import com.auralis.music.data.remote.yt.AuralisPoTokenEngine
import com.auralis.music.playback.SmartRecommendationEngine
import com.auralis.music.playback.UserTasteVector
import java.util.Locale
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request as NpRequest
import org.schabi.newpipe.extractor.downloader.Response as NpResponse
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class ResolvedVideoBackdrop(
    val videoId: String,
    val url: String,
    val userAgent: String,
    val videoTitle: String = "",
    val author: String = "",
    val musicVideoType: String = "",
    val contentLength: Long? = null,
    val width: Int = 0,
    val height: Int = 0,
    val durationSec: Long = 0L,
    val isLikelyMotionVideo: Boolean = true,
    val resolvedAtMs: Long = System.currentTimeMillis()
)

data class SearchSuggestionsResult(
    val queries: List<String> = emptyList(),
    val tracks: List<Track> = emptyList()
)

data class MoodGenreItem(
    val id: String,
    val label: String,
    val browseId: String,
    val params: String = "",
    val colorArgb: Long = 0xFF78B0FFL
)

data class MoodGenreGroup(
    val id: String,
    val title: String,
    val items: List<MoodGenreItem> = emptyList()
)

data class NewReleasesFeed(
    val vnTracks: List<Track> = emptyList(),
    val globalTracks: List<Track> = emptyList(),
    val combinedTracks: List<Track> = emptyList(),
    val sections: List<HomeSection> = emptyList()
)

data class RadioTunerChip(
    val label: String,
    val params: String
)

data class SmartRadioBundle(
    val automixTracks: List<Track> = emptyList(),
    val relatedTabTracks: List<Track> = emptyList(),
    val tunerChips: List<RadioTunerChip> = emptyList(),
    val relatedBrowseId: String? = null
)

class YouTubeMusicClient(
    private val okHttpClient: OkHttpClient = defaultHttpClient(),
    private val poTokenEngine: AuralisPoTokenEngine? = null,
    private val ejsCipherSolver: AuralisEjsCipherSolver? = null
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val healthTracker = StreamClientHealthTracker()
    private val streamCache = ConcurrentHashMap<String, ResolvedStream>()
    private val videoBackdropCache = ConcurrentHashMap<String, ResolvedVideoBackdrop>()
    private val inFlightResolves = ConcurrentHashMap<String, CompletableDeferred<ResolvedStream?>>()
    private val lastUsedClientByVideo = ConcurrentHashMap<String, String>()
    private val suggestionsCache = ConcurrentHashMap<String, Pair<Long, SearchSuggestionsResult>>()
    @Volatile private var moodsGenresCache: Pair<Long, List<MoodGenreGroup>>? = null
    @Volatile private var newReleasesCache: Pair<Long, NewReleasesFeed>? = null
    private val newPipeInitialized = AtomicBoolean(false)
    @Volatile private var cachedVisitorData: String? = null

    private val probeClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .connectTimeout(3500, TimeUnit.MILLISECONDS)
            .readTimeout(3500, TimeUnit.MILLISECONDS)
            .callTimeout(4500, TimeUnit.MILLISECONDS)
            .build()
    }

    companion object {
        private const val YTM_ORIGIN = "https://music.youtube.com"
        private const val YT_ORIGIN = "https://www.youtube.com"
        private const val YTM_API = "$YTM_ORIGIN/youtubei/v1/"
        private const val JSON_MEDIA = "application/json; charset=utf-8"
        private const val USER_AGENT_WEB =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"
        private const val USER_AGENT_MOBILE_WEB =
            "Mozilla/5.0 (Android 14; Mobile; rv:140.0) Gecko/140.0 Firefox/140.0"
        private const val CACHE_TTL_MS = 45L * 60L * 1000L // 45 min safe stream URL TTL
        private const val APPLE_VN_SONGS_RSS =
            "https://rss.marketingtools.apple.com/api/v2/vn/music/most-played/50/songs.json"
        private const val VN_NEW_RELEASES_PLAYLIST_ID = "PLw-VjHDlEOgsT_dJQiZUQRGuR1f5fmGKm"
        private const val GLOBAL_NEW_MUSIC_FRIDAY_ID = "PL9tY0BWXOZFtwzdsm2-EL-4tiR0EqRPz1"
        private val SPAM_RELEASE_REGEX = Regex(
            "\\b(yule log|full album|nonstop|tuyển tập|tuyen tap|liên khúc|lien khuc|1 hour|1 giờ)\\b",
            RegexOption.IGNORE_CASE
        )
        private const val WARMUP_VIDEO_ID = "jNQXAC9IVRw"
        private val N_PARAM_REGEX = Regex("(?:[?&]|%26)n(?:=|%3[dD])", RegexOption.IGNORE_CASE)

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectionPool(ConnectionPool(10, 5, TimeUnit.MINUTES))
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .build()

        fun extractVideoIdFromUrl(rawUrl: String): String? {
            val trimmed = rawUrl.trim()
            val regexes = listOf(
                Regex("""(?:v=|/v/|/embed/|youtu\.be/|/shorts/)([A-Za-z0-9_-]{11})"""),
                Regex("""^([A-Za-z0-9_-]{11})$""")
            )
            for (r in regexes) {
                val match = r.find(trimmed)
                if (match != null) return match.groupValues[1]
            }
            return null
        }

        private val GOOGLE_IMG_HOST_REGEX =
            Regex("""https?://[a-z0-9-]+\.(?:googleusercontent\.com|ggpht\.com)/.*""", RegexOption.IGNORE_CASE)
        private val GOOGLE_SIZE_PARAM_REGEX = Regex("""=(?:w\d+-h\d+|s\d+)[^?&#\s]*""")

        fun upscaleArtworkUrl(url: String?): String? {
            if (url.isNullOrBlank()) return null
            if (GOOGLE_IMG_HOST_REGEX.matches(url)) {
                return when {
                    GOOGLE_SIZE_PARAM_REGEX.containsMatchIn(url) ->
                        GOOGLE_SIZE_PARAM_REGEX.replace(url, "=w1200-h1200-l90-rj")
                    !url.contains("?") ->
                        "${url.substringBefore("=")}=w1200-h1200-l90-rj"
                    else -> url
                }
            }
            return url
        }

        private const val PROBE_PAST_POTOKEN_WALL_OFFSET = 1_179_648L // 1.125 MB — strictly past YouTube's 1 MB GVS PoToken wall

        fun computeProbeOffset(contentLengthBytes: Long?): Long = when {
            contentLengthBytes != null && contentLengthBytes > PROBE_PAST_POTOKEN_WALL_OFFSET -> PROBE_PAST_POTOKEN_WALL_OFFSET
            contentLengthBytes != null && contentLengthBytes > 1024L -> contentLengthBytes - 1L
            else -> 0L
        }

        internal data class MotionVideoCandidate(
            val url: String?,
            val sigCipher: String?,
            val contentLength: Long?,
            val width: Int,
            val height: Int,
            val bitrate: Int,
            val isH264: Boolean
        )

        /**
         * Selects the sharpest hardware-friendly MV stream:
         * prioritizes Full HD 1080p (1000..1440p) H.264 with highest bitrate first, then 720p HD
         * highest bitrate, so MVs stay razor-sharp on high-DPI OLED phone displays even when cropped.
         */
        /**
         * Rejects static single-image audio uploads (e.g. TunesToTube videos stamped with
         * "uploaded in HD @ TunesToTube.com" that compress to ~25-100 kbps instead of real moving MVs).
         */
        internal fun isLikelyStaticStillVideo(desc: String, contentLength: Long?, durationSec: Long): Boolean {
            if (Regex("""tunestotube\.com|uploaded\s+in\s+hd\s*@""", RegexOption.IGNORE_CASE).containsMatchIn(desc)) {
                return true
            }
            if (durationSec >= 30L && contentLength != null && contentLength > 0L) {
                val avgBytesPerSec = contentLength.toDouble() / durationSec.toDouble()
                if (avgBytesPerSec < 20_000.0) return true
            }
            return false
        }

        internal fun pickBestMotionVideoCandidate(candidates: List<MotionVideoCandidate>): MotionVideoCandidate? {
            if (candidates.isEmpty()) return null
            val h264Pool = candidates.filter { it.isH264 }.ifEmpty { candidates }
            return h264Pool.sortedWith(
                compareByDescending<MotionVideoCandidate> { it.height in 1000..1440 }
                    .thenByDescending { it.height in 720..999 }
                    .thenByDescending { it.height }
                    .thenByDescending { it.bitrate }
            ).first()
        }

        private val SEARCH_NON_ALNUM_REGEX = Regex("[^a-z0-9\\s]")
        private val SEARCH_MULTI_SPACE_REGEX = Regex("\\s+")
        private val SEARCH_SEVERE_NOISE_REGEX = Regex(
            "\\b(karaoke|beat goc|beat chuan|nhac nen|instrumental|off vocal|sped up|speed up|nightcore|8d audio|16d audio|ringtone|nhac chuong)\\b",
            RegexOption.IGNORE_CASE
        )
        private val SEARCH_LYRICS_NOISE_REGEX = Regex(
            "\\b(lyrics?\\s*video|vietsub|engsub|kara)\\b|\\[lyrics?\\]|\\(lyrics?\\)",
            RegexOption.IGNORE_CASE
        )
        private val SEARCH_SPAM_NOISE_REGEX = Regex(
            "\\b(reaction|teaser|trailer|parody|nhac che|full tap|tap full|1 hour|1 gio|nonstop|tuyen tap|lien khuc)\\b",
            RegexOption.IGNORE_CASE
        )
        private val SEARCH_DERIVATIVE_REGEX = Regex(
            "\\b(remix|cover|mashup|slowed|reverb|vinahouse|lofi version|acoustic cover)\\b",
            RegexOption.IGNORE_CASE
        )
        private val SEARCH_STAGE_CLIP_REGEX = Regex(
            "\\b(live stage|san khau)\\b|\\[performance\\]",
            RegexOption.IGNORE_CASE
        )
        private val COUNT_META_REGEX = Regex("(?:lượt xem|lượt phát|views?|plays?)\\b", RegexOption.IGNORE_CASE)
        private val COUNT_PARSE_REGEX = Regex(
            "(\\d+(?:[.,]\\d+)?)\\s*(tỷ|ty|tr|triệu|trieu|n|ng|nghìn|nghin|b|m|k)?\\s*(?:lượt xem|lượt phát|views?|plays?)",
            RegexOption.IGNORE_CASE
        )

        fun parseApproxPlayCount(rawText: String?): Pair<Long, String> {
            val text = rawText?.replace('\u00A0', ' ')?.trim().orEmpty()
            if (text.isBlank() || !COUNT_META_REGEX.containsMatchIn(text)) return 0L to ""
            val match = COUNT_PARSE_REGEX.find(text) ?: return 0L to ""
            val num = match.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return 0L to ""
            if (num <= 0.0) return 0L to ""
            val mult = when (match.groupValues[2].lowercase(Locale.ROOT)) {
                "tỷ", "ty", "b" -> 1_000_000_000.0
                "tr", "triệu", "trieu", "m" -> 1_000_000.0
                "n", "ng", "nghìn", "nghin", "k" -> 1_000.0
                else -> 1.0
            }
            return Math.round(num * mult) to text
        }

        private fun musicVideoTypePriority(mvType: String?): Int = when (mvType?.uppercase(Locale.ROOT)) {
            "MUSIC_VIDEO_TYPE_ATV" -> 4
            "MUSIC_VIDEO_TYPE_OMV" -> 3
            "MUSIC_VIDEO_TYPE_OFFICIAL_SOURCE_MUSIC" -> 2
            "MUSIC_VIDEO_TYPE_UGC" -> 1
            else -> 0
        }

        private fun normalizeSearchText(raw: String?): String {
            val folded = SmartRecommendationEngine.stripDiacritics(raw)
            return SEARCH_MULTI_SPACE_REGEX.replace(SEARCH_NON_ALNUM_REGEX.replace(folded, " "), " ").trim()
        }

        private fun countMatchedTokens(tokens: List<String>, hayNorm: String): Int {
            if (tokens.isEmpty() || hayNorm.isBlank()) return 0
            val hayWords = hayNorm.split(" ").toHashSet()
            var hit = 0
            for (tok in tokens) {
                if (if (tok.length <= 3) tok in hayWords else tok in hayNorm) hit++
            }
            return hit
        }

        private fun queryMatchScore(query: String, track: Track): Double {
            val normQuery = normalizeSearchText(query)
            val tokens = normQuery.split(" ").filter { it.length >= 2 }
            if (tokens.isEmpty()) return 0.0
            val hay = normalizeSearchText("${track.title} ${track.artist}")
            if (hay.isBlank()) return 0.0
            val matched = countMatchedTokens(tokens, hay)
            val normTitle = normalizeSearchText(track.title)
            val exactBonus = if (normQuery.isNotBlank() && normTitle.contains(normQuery)) 0.25 else 0.0
            val noisePenalty = if (SEARCH_SEVERE_NOISE_REGEX.containsMatchIn(hay) && !SEARCH_SEVERE_NOISE_REGEX.containsMatchIn(normQuery)) -0.35 else 0.0
            return matched.toDouble() / tokens.size.toDouble() + exactBonus + noisePenalty
        }

        /**
         * YouTube-Music-grade Learning-to-Rank Search Merger (1:1 parity with Auralis Desktop):
         * Preserves cross-lingual YTM semantic hits ("one love" -> "1TINHYEU"), prioritizes Official Studio
         * Audio (ATV) over TV/Lyrics/Karaoke UGC clips, applies personal taste reranking, and keeps
         * Video-only underground releases (e.g. "EM GHÉT CÔ ĐƠN") at #1 when no ATV song matches.
         */
        fun mergeUnifiedSearchResults(
            query: String,
            generalTracks: List<Track>,
            songTracks: List<Track>,
            videoTracks: List<Track> = emptyList(),
            topResultId: String? = null,
            limit: Int = 25,
            tasteVector: UserTasteVector? = null
        ): List<Track> {
            val songIdSet = songTracks.map { it.id }.toSet()
            data class RankMeta(var songRank: Int = Int.MAX_VALUE, var broadRank: Int = Int.MAX_VALUE, var videoRank: Int = Int.MAX_VALUE)
            val byId = LinkedHashMap<String, Track>()
            val rankMeta = HashMap<String, RankMeta>()

            fun absorb(t: Track, streamKind: String, idx: Int) {
                val r = rankMeta.getOrPut(t.id) { RankMeta() }
                when (streamKind) {
                    "song" -> r.songRank = min(r.songRank, idx)
                    "broad" -> r.broadRank = min(r.broadRank, idx)
                    "video" -> r.videoRank = min(r.videoRank, idx)
                }
                val markedTop = t.isTopResult || (topResultId != null && t.id == topResultId)
                val prev = byId[t.id]
                if (prev == null) {
                    byId[t.id] = t.copy(
                        musicVideoType = t.musicVideoType.ifBlank { if (streamKind == "song") "MUSIC_VIDEO_TYPE_ATV" else "" },
                        isTopResult = markedTop
                    )
                } else {
                    val bestMvType = if (musicVideoTypePriority(t.musicVideoType) > musicVideoTypePriority(prev.musicVideoType)) {
                        t.musicVideoType
                    } else {
                        prev.musicVideoType.ifBlank { if (streamKind == "song") "MUSIC_VIDEO_TYPE_ATV" else "" }
                    }
                    val bestPlays = max(prev.playCountApprox, t.playCountApprox)
                    val bestPlaysLabel = if (t.playCountApprox > prev.playCountApprox) {
                        t.playCountLabel.ifBlank { prev.playCountLabel }
                    } else {
                        prev.playCountLabel.ifBlank { t.playCountLabel }
                    }
                    byId[t.id] = prev.copy(
                        durationMs = if (prev.durationMs > 0L) prev.durationMs else t.durationMs,
                        album = prev.album.ifBlank { t.album },
                        artworkUrl = prev.artworkUrl?.takeIf { it.isNotBlank() } ?: t.artworkUrl,
                        musicVideoType = bestMvType,
                        playCountApprox = bestPlays,
                        playCountLabel = bestPlaysLabel,
                        isTopResult = prev.isTopResult || markedTop
                    )
                }
            }

            songTracks.forEachIndexed { i, t -> absorb(t, "song", i) }
            videoTracks.forEachIndexed { i, t -> absorb(t, "video", i) }
            generalTracks.forEachIndexed { i, t -> absorb(t, "broad", i) }

            val normQuery = normalizeSearchText(query)
            val queryTokens = normQuery.split(" ").filter { it.length >= 2 }
            val queryWantsSevere = SEARCH_SEVERE_NOISE_REGEX.containsMatchIn(normQuery)
            val queryWantsLyrics = SEARCH_LYRICS_NOISE_REGEX.containsMatchIn(normQuery)
            val queryWantsSpam = SEARCH_SPAM_NOISE_REGEX.containsMatchIn(normQuery)
            val queryWantsDerivative = SEARCH_DERIVATIVE_REGEX.containsMatchIn(normQuery)
            val queryWantsStage = SEARCH_STAGE_CLIP_REGEX.containsMatchIn(normQuery)

            val titleStreamKinds = HashMap<String, HashSet<String>>()
            fun markStream(t: Track, kind: String) {
                val bt = SmartRecommendationEngine.extractNormalizedBaseTitle(t.title)
                if (bt.length >= 3) {
                    titleStreamKinds.getOrPut(bt) { HashSet() }.add(kind)
                }
            }
            songTracks.forEach { markStream(it, "song") }
            videoTracks.forEach { markStream(it, "video") }
            generalTracks.forEach { markStream(it, "broad") }

            val strongAtvBaseTitles = HashSet<String>()
            val strongAtvTrackKeys = HashSet<String>()
            var hasStrongAtvQueryMatch = false

            for (t in byId.values) {
                val r = rankMeta[t.id] ?: continue
                val isAtv = t.musicVideoType.equals("MUSIC_VIDEO_TYPE_ATV", true) || t.id in songIdSet
                if (!isAtv) continue
                val rawHay = "${t.title} ${t.artist}"
                val hayFolded = SmartRecommendationEngine.stripDiacritics(rawHay)
                val isClean = !SEARCH_SEVERE_NOISE_REGEX.containsMatchIn(hayFolded) && !SEARCH_DERIVATIVE_REGEX.containsMatchIn(hayFolded)
                val bt = SmartRecommendationEngine.extractNormalizedBaseTitle(t.title)
                val tk = SmartRecommendationEngine.normalizeTrackKey(t)
                val hayNorm = normalizeSearchText(rawHay)
                val tokMatched = if (queryTokens.isNotEmpty()) countMatchedTokens(queryTokens, hayNorm).toDouble() / queryTokens.size else 0.0
                if (isClean && (tokMatched >= 0.65 || r.songRank <= 5)) {
                    if (bt.length >= 3) strongAtvBaseTitles.add(bt)
                    if (tk.isNotBlank()) strongAtvTrackKeys.add(tk)
                    if (tokMatched >= 0.65) hasStrongAtvQueryMatch = true
                }
            }

            val scored = ArrayList<Pair<Track, Double>>(byId.size)
            for (t in byId.values) {
                val r = rankMeta[t.id] ?: continue
                val rawHay = "${t.title} ${t.artist}"
                val hayFolded = SmartRecommendationEngine.stripDiacritics(rawHay)
                val hayNorm = normalizeSearchText(rawHay)
                val titleNorm = normalizeSearchText(t.title)
                val bt = SmartRecommendationEngine.extractNormalizedBaseTitle(t.title)
                val tk = SmartRecommendationEngine.normalizeTrackKey(t)
                val mvUpper = t.musicVideoType.uppercase(Locale.ROOT)
                val isAtv = mvUpper == "MUSIC_VIDEO_TYPE_ATV" || t.id in songIdSet
                val isOmv = mvUpper == "MUSIC_VIDEO_TYPE_OMV" || mvUpper == "MUSIC_VIDEO_TYPE_OFFICIAL_SOURCE_MUSIC"
                val isUgc = !isAtv && !isOmv
                val hasAtvSibling = bt.isNotBlank() && bt in strongAtvBaseTitles
                val hasExactAtvCopy = !isAtv && tk.isNotBlank() && tk in strongAtvTrackKeys
                val crossStreamCount = if (bt.isNotBlank()) titleStreamKinds[bt]?.size ?: 1 else 1

                val tokRatio = if (queryTokens.isNotEmpty()) countMatchedTokens(queryTokens, hayNorm).toDouble() / queryTokens.size else 0.0
                val exactTitleBonus = if (normQuery.isNotBlank() && titleNorm.isNotBlank() && (titleNorm == normQuery || normQuery in titleNorm)) 0.30 else 0.0
                var lexicalScore = tokRatio * 0.75 + exactTitleBonus

                val isSemanticYtmHit =
                    tokRatio == 0.0 &&
                        isAtv &&
                        r.songRank <= 5 &&
                        (crossStreamCount >= 2 || (r.broadRank <= 2 && t.playCountApprox >= 500_000L))
                if (isSemanticYtmHit) lexicalScore += 0.80

                var ytmRankScore = 0.0
                if (r.songRank < Int.MAX_VALUE) {
                    val songWeight = if (tokRatio >= 0.5 || isSemanticYtmHit) 1.55 else 0.65
                    ytmRankScore += songWeight / (1.0 + 0.28 * r.songRank)
                }
                if (r.broadRank < Int.MAX_VALUE) {
                    ytmRankScore += 0.75 / (1.0 + 0.30 * r.broadRank)
                }
                if (r.videoRank < Int.MAX_VALUE) {
                    val videoWeight = if (hasStrongAtvQueryMatch) 0.55 else 1.25
                    ytmRankScore += videoWeight / (1.0 + 0.35 * r.videoRank)
                }
                if (t.isTopResult) {
                    val topCardBoost = when {
                        isUgc && hasAtvSibling -> 0.15
                        !hasStrongAtvQueryMatch && tokRatio >= 0.85 -> 1.75
                        else -> 1.15
                    }
                    ytmRankScore += topCardBoost
                }
                if (crossStreamCount >= 2) ytmRankScore += 0.35

                val relevantAtv = isAtv && (tokRatio >= 0.5 || isSemanticYtmHit)
                var typeScore = when {
                    relevantAtv -> 0.95
                    isAtv -> 0.25
                    isOmv -> 0.30
                    else -> -0.20
                }
                if (isUgc && hasAtvSibling) typeScore -= 0.60
                else if (hasExactAtvCopy) typeScore -= 0.55

                val popScore = if (t.playCountApprox > 0L) {
                    min(0.75, log10(max(10L, t.playCountApprox).toDouble()) * 0.085)
                } else 0.0

                var noisePenalty = 0.0
                if (!queryWantsSevere && SEARCH_SEVERE_NOISE_REGEX.containsMatchIn(hayFolded)) noisePenalty -= 2.15
                if (!queryWantsLyrics && SEARCH_LYRICS_NOISE_REGEX.containsMatchIn(hayFolded)) noisePenalty -= 1.30
                if (!queryWantsSpam && SEARCH_SPAM_NOISE_REGEX.containsMatchIn(hayFolded)) noisePenalty -= 1.45
                if (!queryWantsDerivative && SEARCH_DERIVATIVE_REGEX.containsMatchIn(hayFolded)) {
                    noisePenalty -= if (isAtv) 0.45 else 0.70
                }
                if (!queryWantsStage && SEARCH_STAGE_CLIP_REGEX.containsMatchIn(hayFolded) && hasAtvSibling) {
                    noisePenalty -= 0.55
                }

                val dur = t.durationMs
                when {
                    dur > 10L * 60_000L -> noisePenalty -= 1.30
                    dur > 450_000L && !isAtv -> noisePenalty -= 0.65
                    dur in 1L..44_999L -> noisePenalty -= 0.90
                }

                var personalScore = if (tasteVector != null) {
                    SmartRecommendationEngine.scoreTrackPersonalAffinity(t, tasteVector)
                } else 0.0
                if (isSemanticYtmHit && personalScore >= 0.85) {
                    personalScore += 0.45
                }

                val totalScore = lexicalScore + ytmRankScore + typeScore + popScore + noisePenalty + personalScore
                scored.add(t to totalScore)
            }

            return scored
                .sortedWith(compareByDescending<Pair<Track, Double>> { it.second }.thenByDescending { it.first.playCountApprox })
                .take(limit)
                .mapIndexed { idx, (track, _) -> track.copy(isTopResult = idx == 0) }
        }

        fun parseDurationToMs(text: String?): Long {
            if (text.isNullOrBlank()) return 0L
            val parts = text.trim().split(":").mapNotNull { it.trim().toLongOrNull() }
            return when (parts.size) {
                2 -> (parts[0] * 60L + parts[1]) * 1000L
                3 -> (parts[0] * 3600L + parts[1] * 60L + parts[2]) * 1000L
                else -> 0L
            }
        }
    }

    private data class PlayerClientSpec(
        val idKey: String,
        val name: String,
        val version: String,
        val clientId: String,
        val userAgent: String,
        val apiOrigin: String = YTM_ORIGIN,
        val osName: String? = null,
        val osVersion: String? = null,
        val deviceMake: String? = null,
        val deviceModel: String? = null,
        val androidSdkVersion: String? = null,
        val includeUserAgentInContext: Boolean = false,
        val sendOriginHeaders: Boolean = false,
        val useSignatureTimestamp: Boolean = false,
        val useWebPoTokens: Boolean = false,
        val sendPoTokenInPlayerRequest: Boolean = false,
        val isEmbedded: Boolean = false,
        val requireBoundedRange: Boolean = false
    )

    /**
     * Tiered client roster synthesized from vivi-music/TubeX & Mochy-Music:
     * - Tier 1 (Zero-WebView, ~200-450ms): VISIONOS, ANDROID_VR (1.43 / 1.61 / 1.65), IPADOS, IOS
     * - Tier 2 (Restricted/Age-gated/Fallback with EJS+PoToken): TVHTML5_SIMPLY_EMBEDDED_PLAYER,
     *   TVHTML5_SIMPLY, TVHTML5, MWEB, WEB_REMIX
     */
    private val streamClients = listOf(
        // === TIER 1: Zero-PoToken VISIONOS clients FIRST (verified 206 past 1MB & EOF across music.youtube.com + youtube.com!) ===
        PlayerClientSpec(
            idKey = "VISIONOS:1.02",
            name = "VISIONOS",
            version = "1.02",
            clientId = "101",
            userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15",
            apiOrigin = YTM_ORIGIN,
            osName = "visionOS",
            osVersion = "26.5.23O471",
            deviceMake = "Apple",
            deviceModel = "RealityDevice17,1",
            requireBoundedRange = true
        ),
        PlayerClientSpec(
            idKey = "VISIONOS:0.1",
            name = "VISIONOS",
            version = "0.1",
            clientId = "101",
            userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1.15",
            apiOrigin = YTM_ORIGIN,
            osName = "visionOS",
            osVersion = "1.3.21O771",
            deviceMake = "Apple",
            deviceModel = "RealityDevice14,1",
            requireBoundedRange = true
        ),
        PlayerClientSpec(
            idKey = "VISIONOS_YT:1.02",
            name = "VISIONOS",
            version = "1.02",
            clientId = "101",
            userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15",
            apiOrigin = YT_ORIGIN,
            osName = "visionOS",
            osVersion = "26.5.23O471",
            deviceMake = "Apple",
            deviceModel = "RealityDevice17,1",
            requireBoundedRange = true
        ),
        PlayerClientSpec(
            idKey = "VISIONOS_YT:0.1",
            name = "VISIONOS",
            version = "0.1",
            clientId = "101",
            userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1.15",
            apiOrigin = YT_ORIGIN,
            osName = "visionOS",
            osVersion = "1.3.21O771",
            deviceMake = "Apple",
            deviceModel = "RealityDevice14,1",
            requireBoundedRange = true
        ),
        // Secondary Tier 1 fallbacks (strictly verified past 1MB / EOF by probeStreamFast before acceptance)
        PlayerClientSpec(
            idKey = "ANDROID_VR:1.65.10",
            name = "ANDROID_VR",
            version = "1.65.10",
            clientId = "28",
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            apiOrigin = YTM_ORIGIN,
            osName = "Android",
            osVersion = "12L",
            deviceMake = "Oculus",
            deviceModel = "Quest 3",
            androidSdkVersion = "32",
            includeUserAgentInContext = true,
            requireBoundedRange = true
        ),
        PlayerClientSpec(
            idKey = "IPADOS:21.03.3",
            name = "IOS",
            version = "21.03.3",
            clientId = "5",
            userAgent = "com.google.ios.youtube/21.03.3 (iPad7,6; U; CPU iPadOS 17_7_10 like Mac OS X; en-US)",
            apiOrigin = YT_ORIGIN,
            osName = "iPadOS",
            osVersion = "17.7.10.21H450",
            deviceMake = "Apple",
            deviceModel = "iPad7,6",
            requireBoundedRange = true
        ),
        PlayerClientSpec(
            idKey = "IOS:21.03.1",
            name = "IOS",
            version = "21.03.1",
            clientId = "5",
            userAgent = "com.google.ios.youtube/21.03.1 (iPhone16,2; U; CPU iOS 18_2 like Mac OS X;)",
            apiOrigin = YT_ORIGIN,
            osName = "iOS",
            osVersion = "18.2.22C152",
            deviceMake = "Apple",
            deviceModel = "iPhone16,2",
            requireBoundedRange = true
        ),

        // === TIER 2: High-compatibility / age-restricted fallback (uses EJS / BotGuard PoToken lazily) ===
        PlayerClientSpec(
            idKey = "MWEB:2.20260828",
            name = "MWEB",
            version = "2.20260828.03.00",
            clientId = "2",
            userAgent = USER_AGENT_MOBILE_WEB,
            apiOrigin = YT_ORIGIN,
            sendOriginHeaders = true,
            useSignatureTimestamp = true,
            requireBoundedRange = true
        ),
        PlayerClientSpec(
            idKey = "TVHTML5_SIMPLY:1.0",
            name = "TVHTML5_SIMPLY",
            version = "1.0",
            clientId = "75",
            userAgent = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/25.lts.30.1034943-gold (unlike Gecko), Unknown_TV_Unknown_0/Unknown (Unknown, Unknown)",
            apiOrigin = YTM_ORIGIN,
            includeUserAgentInContext = true,
            sendOriginHeaders = true,
            useSignatureTimestamp = true,
            useWebPoTokens = true,
            sendPoTokenInPlayerRequest = true,
            requireBoundedRange = true
        ),
        PlayerClientSpec(
            idKey = "TVHTML5:7.20260707",
            name = "TVHTML5",
            version = "7.20260707.07.00",
            clientId = "7",
            userAgent = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/25.lts.30.1034943-gold (unlike Gecko), Unknown_TV_Unknown_0/Unknown (Unknown, Unknown)",
            apiOrigin = YT_ORIGIN,
            includeUserAgentInContext = true,
            sendOriginHeaders = true,
            useSignatureTimestamp = true,
            useWebPoTokens = true,
            sendPoTokenInPlayerRequest = false,
            requireBoundedRange = true
        ),
        PlayerClientSpec(
            idKey = "WEB_REMIX:1.20260707",
            name = "WEB_REMIX",
            version = "1.20260707.12.00",
            clientId = "67",
            userAgent = USER_AGENT_WEB,
            apiOrigin = YTM_ORIGIN,
            sendOriginHeaders = true,
            useSignatureTimestamp = true,
            useWebPoTokens = true,
            sendPoTokenInPlayerRequest = false,
            requireBoundedRange = true
        ),
        PlayerClientSpec(
            idKey = "TVHTML5_SIMPLY_EMBEDDED:2.0",
            name = "TVHTML5_SIMPLY_EMBEDDED_PLAYER",
            version = "2.0",
            clientId = "85",
            userAgent = "Mozilla/5.0 (PlayStation; PlayStation 4/12.02) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/15.4 Safari/605.1.15",
            apiOrigin = YT_ORIGIN,
            sendOriginHeaders = true,
            useSignatureTimestamp = true,
            isEmbedded = true,
            requireBoundedRange = true
        )
    )

    /**
     * Background warmup run at app startup:
     * 1. Fetches guest visitorData.
     * 2. Immediately benchmarks Tier 1 fast clients on a lightweight warmup video so
     *    [StreamClientHealthTracker] already locks onto the fastest sticky client before the first tap!
     * 3. Prewarms Tier 2 EJS/PoToken engines asynchronously without ever blocking Tier 1 playback.
     */
    suspend fun prewarmEngines() = withContext(Dispatchers.IO) {
        runCatching {
            val vd = ensureVisitorData()
            coroutineScope {
                launch {
                    runCatching { resolveAudioStream(WARMUP_VIDEO_ID, targetBitrateKbps = 128) }
                }
                launch { runCatching { ejsCipherSolver?.prewarm() } }
                launch {
                    if (!vd.isNullOrBlank()) {
                        runCatching { poTokenEngine?.getWebClientPoToken(WARMUP_VIDEO_ID, vd) }
                    }
                }
            }
        }
    }

    fun invalidateStreamCache(videoId: String) {
        streamCache.keys.filter { it.startsWith("${videoId}_") }.forEach { streamCache.remove(it) }
    }

    /**
     * Called by playback recovery when ExoPlayer fails to play a resolved stream URL.
     * Excludes the failing client for this video, downgrades its health score, and clears cache
     * so the next retry immediately tries a different healthy client.
     */
    fun reportPlaybackFailure(videoId: String, explicitClientKey: String? = null) {
        invalidateStreamCache(videoId)
        val failedKey = explicitClientKey ?: lastUsedClientByVideo.remove(videoId)
        if (!failedKey.isNullOrBlank()) {
            healthTracker.markFailedForVideo(videoId, failedKey)
        }
    }

    fun getCachedStream(videoId: String, targetBitrateKbps: Int = 256): ResolvedStream? {
        val cacheKey = "${videoId}_$targetBitrateKbps"
        val cached = streamCache[cacheKey] ?: return null
        return if (System.currentTimeMillis() - cached.resolvedAtMs < CACHE_TTL_MS) cached else {
            streamCache.remove(cacheKey, cached)
            null
        }
    }

    fun getCachedVideoBackdrop(videoId: String): ResolvedVideoBackdrop? {
        val cached = videoBackdropCache[videoId] ?: return null
        return if (System.currentTimeMillis() - cached.resolvedAtMs < CACHE_TTL_MS) cached else {
            videoBackdropCache.remove(videoId, cached)
            null
        }
    }

    /**
     * Resolves a lightweight hardware-decoded H.264 (480p-720p) silent video stream for a YouTube MV/visualizer.
     * Reuses the zero-cost cached entry harvested during audio resolution whenever available.
     */
    suspend fun resolveVideoBackdrop(videoId: String): ResolvedVideoBackdrop? = withContext(Dispatchers.IO) {
        if (videoId.length != 11) return@withContext null
        getCachedVideoBackdrop(videoId)?.let { return@withContext it }

        val visitorData = ensureVisitorData()
        val fastClients = streamClients.filter { !it.useWebPoTokens && !it.useSignatureTimestamp }.take(6)
        for (client in fastClients) {
            val outcome = runCatching {
                val body = buildPlayerRequestBody(videoId, client, visitorData, null, null)
                val root = postJson(
                    "${client.apiOrigin}/youtubei/v1/player?prettyPrint=false",
                    body,
                    playerHeaders(client, visitorData)
                ) ?: return@runCatching null
                val status = root["playabilityStatus"]?.jsonObject?.get("status")?.jsonPrimitive?.contentOrNull
                if (status != null && status != "OK") return@runCatching null
                extractAndCacheVideoBackdrop(videoId, root, client, null, cacheResult = false)
            }.getOrNull()
            if (outcome != null && probeStreamFast(outcome.url, outcome.userAgent, outcome.contentLength)) {
                videoBackdropCache[videoId] = outcome
                return@withContext outcome
            }
        }
        null
    }

    /**
     * Searches YouTube Music's Videos tab (`EgWKAQIQAWoKEAkQBRAKEAMQBA==`) to find the paired Official MV
     * for a static Audio Track (`- Topic`).
     */
    suspend fun searchMusicVideos(query: String, limit: Int = 8): List<Track> = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) return@withContext emptyList()
        executeYtmSearch(cleanQuery, params = "EgWKAQIQAWoKEAkQBRAKEAMQBA%3D%3D")
            .distinctBy { it.id }
            .take(limit)
    }

    /**
     * Searches regular YouTube Web (`www.youtube.com/youtubei/v1/search`) — surfaces Official Music Videos
     * reliably when YouTube Music's Videos tab omits or buries the artist's official MV upload.
     */
    suspend fun searchYoutubeWeb(query: String, limit: Int = 6): List<Track> = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) return@withContext emptyList()
        ensureVisitorData()
        runCatching { searchYoutubeWebFallback(cleanQuery, limit) }.getOrDefault(emptyList())
    }

    /**
     * Silent background prefetch (Folia-style) for upcoming queue tracks & top search hits.
     */
    suspend fun prefetchStream(videoId: String, targetBitrateKbps: Int = 256) {
        if (getCachedStream(videoId, targetBitrateKbps) != null) return
        runCatching { resolveAudioStream(videoId, targetBitrateKbps) }
    }

    private val visitorMutex = Mutex()
    private val newReleasesMutex = Mutex()

    private suspend fun rotateGuestSession(): String? {
        cachedVisitorData = null
        val fresh = ensureVisitorData()
        healthTracker.syncSession(fresh)
        return fresh
    }

    suspend fun warmSession(): String? = withContext(Dispatchers.IO) { ensureVisitorData() }

    private suspend fun ensureVisitorData(): String? {
        cachedVisitorData?.takeIf { it.isNotBlank() }?.let { return it }
        return visitorMutex.withLock {
            cachedVisitorData?.takeIf { it.isNotBlank() }?.let { return@withLock it }
            val vdBody = buildJsonObject { put("context", webRemixContext()) }.toString()
            val res = postJson("${YTM_API}visitor_id?prettyPrint=false", vdBody, ytmHeaders())
            val fromApi = res?.get("responseContext")?.jsonObject?.get("visitorData")?.jsonPrimitive?.contentOrNull
            if (!fromApi.isNullOrBlank()) {
                cachedVisitorData = fromApi
                healthTracker.syncSession(fromApi)
                return@withLock fromApi
            }
            val fromSw = runCatching {
                val req = Request.Builder()
                    .url("$YTM_ORIGIN/sw.js_data")
                    .header("User-Agent", USER_AGENT_WEB)
                    .build()
                okHttpClient.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    Regex(""""(Cg[A-Za-z0-9_%-]{18,})"""").find(raw)?.groupValues?.getOrNull(1)
                }
            }.getOrNull()
            if (!fromSw.isNullOrBlank()) {
                cachedVisitorData = fromSw
                healthTracker.syncSession(fromSw)
            }
            cachedVisitorData
        }
    }

    suspend fun getSearchSuggestions(
        input: String,
        tasteVector: UserTasteVector? = null
    ): SearchSuggestionsResult = withContext(Dispatchers.IO) {
        val clean = input.trim()
        if (clean.isBlank()) return@withContext SearchSuggestionsResult()
        val cacheKey = clean.lowercase()
        val now = System.currentTimeMillis()
        val rawResult = suggestionsCache[cacheKey]?.takeIf { now - it.first < 5L * 60L * 1000L }?.second ?: run {
            ensureVisitorData()
            val body = buildJsonObject {
                put("context", webRemixContext())
                put("input", clean)
            }.toString()
            val root = postJson("${YTM_API}music/get_search_suggestions?prettyPrint=false", body, ytmHeaders())
                ?: return@withContext SearchSuggestionsResult()

            val suggestionNodes = mutableListOf<JsonObject>()
            findObjectsByKey(root, "searchSuggestionRenderer", suggestionNodes)
            val queries = mutableListOf<String>()
            val seenQ = HashSet<String>()
            for (node in suggestionNodes) {
                val text = node["suggestion"]?.jsonObject?.let { extractRunsText(it) }?.trim().orEmpty()
                if (text.isNotBlank() && seenQ.add(text.lowercase())) {
                    queries.add(text)
                }
            }
            val tracks = mutableListOf<Track>()
            collectMusicRenderers(root, tracks)
            val fresh = SearchSuggestionsResult(
                queries = queries.take(7),
                tracks = tracks.distinctBy { it.id }.take(8)
            )
            suggestionsCache[cacheKey] = now to fresh
            fresh
        }

        val rankedTracks = rawResult.tracks.mapIndexed { idx, t ->
            val mvBonus = when (t.musicVideoType.uppercase(Locale.ROOT)) {
                "MUSIC_VIDEO_TYPE_ATV" -> 0.85
                "MUSIC_VIDEO_TYPE_OMV" -> 0.25
                else -> -0.25
            }
            val popBonus = if (t.playCountApprox > 0L) min(0.5, log10(max(10L, t.playCountApprox).toDouble()) * 0.06) else 0.0
            val tasteBonus = if (tasteVector != null) SmartRecommendationEngine.scoreTrackPersonalAffinity(t, tasteVector) * 0.85 else 0.0
            t to (1.0 / (1.0 + 0.25 * idx) + mvBonus + popBonus + tasteBonus)
        }.sortedByDescending { it.second }.take(4).map { it.first }

        SearchSuggestionsResult(queries = rawResult.queries, tracks = rankedTracks)
    }

    suspend fun getMoodsAndGenres(): List<MoodGenreGroup> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        moodsGenresCache?.let { (ts, cached) ->
            if (now - ts < 6L * 60L * 60L * 1000L && cached.isNotEmpty()) return@withContext cached
        }
        ensureVisitorData()
        val body = buildJsonObject {
            put("context", webRemixContext())
            put("browseId", "FEmusic_moods_and_genres")
        }.toString()
        val root = postJson("${YTM_API}browse?prettyPrint=false", body, ytmHeaders())
            ?: return@withContext emptyList()

        val grids = mutableListOf<JsonObject>()
        findObjectsByKey(root, "gridRenderer", grids)
        val groups = mutableListOf<MoodGenreGroup>()
        grids.forEachIndexed { gIdx, grid ->
            val title = grid["header"]?.jsonObject
                ?.get("gridHeaderRenderer")?.jsonObject
                ?.get("title")?.jsonObject
                ?.let { extractRunsText(it) }
                ?.trim()
                .orEmpty()
                .ifBlank { if (gIdx == 0) "Tâm trạng & khoảnh khắc" else "Dòng nhạc" }

            val items = mutableListOf<MoodGenreItem>()
            grid["items"]?.jsonArray.orEmpty().forEach { elem ->
                val btn = elem.jsonObject["musicNavigationButtonRenderer"]?.jsonObject ?: return@forEach
                val label = btn["buttonText"]?.jsonObject?.let { extractRunsText(it) }?.trim().orEmpty()
                val ep = btn["clickCommand"]?.jsonObject?.get("browseEndpoint")?.jsonObject ?: return@forEach
                val browseId = ep["browseId"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (label.isBlank() || browseId.isBlank()) return@forEach
                val params = ep["params"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val stripeColor = btn["solid"]?.jsonObject?.get("leftStripeColor")?.jsonPrimitive?.longOrNull
                    ?: 0xFF78B0FFL
                items.add(
                    MoodGenreItem(
                        id = "$browseId:${params.ifBlank { label }}",
                        label = label,
                        browseId = browseId,
                        params = params,
                        colorArgb = stripeColor
                    )
                )
            }
            if (items.isNotEmpty()) {
                groups.add(MoodGenreGroup(id = if (gIdx == 0) "moods" else "genres_$gIdx", title = title, items = items))
            }
        }
        if (groups.isNotEmpty()) {
            moodsGenresCache = now to groups
        }
        groups
    }

    suspend fun getCategoryTracks(
        browseId: String,
        params: String = "",
        fallbackQuery: String = ""
    ): List<Track> = withContext(Dispatchers.IO) {
        if (browseId.isNotBlank()) {
            ensureVisitorData()
            val body = buildJsonObject {
                put("context", webRemixContext())
                put("browseId", browseId)
                if (params.isNotBlank()) put("params", params)
            }.toString()
            val root = postJson("${YTM_API}browse?prettyPrint=false", body, ytmHeaders())
            if (root != null) {
                val directTracks = mutableListOf<Track>()
                collectMusicRenderers(root, directTracks)
                val cleanDirect = directTracks.distinctBy { it.id }
                if (cleanDirect.size >= 6) return@withContext cleanDirect.take(25)

                // Otherwise pick the first featured curated playlist in this category and load its tracks!
                val twoRows = mutableListOf<JsonObject>()
                findObjectsByKey(root, "musicTwoRowItemRenderer", twoRows)
                val firstPlId = twoRows.firstNotNullOfOrNull { item ->
                    item["navigationEndpoint"]?.jsonObject
                        ?.get("browseEndpoint")?.jsonObject
                        ?.get("browseId")?.jsonPrimitive?.contentOrNull
                        ?.takeIf { it.startsWith("VL") || it.startsWith("MPREb") }
                }
                if (!firstPlId.isNullOrBlank()) {
                    val (_, plTracks) = fetchPlaylistTracks(firstPlId, limit = 25)
                    if (plTracks.isNotEmpty()) return@withContext plTracks
                }
                if (cleanDirect.isNotEmpty()) return@withContext cleanDirect
            }
        }
        if (fallbackQuery.isNotBlank()) searchSongs(fallbackQuery, limit = 25) else emptyList()
    }

    private val fastSearchClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .connectTimeout(3_500, TimeUnit.MILLISECONDS)
            .readTimeout(3_800, TimeUnit.MILLISECONDS)
            .build()
    }

    private fun extractYtInitialData(html: String): JsonObject? {
        val markers = listOf("var ytInitialData = ", "window[\"ytInitialData\"] = ", "ytInitialData = ")
        for (marker in markers) {
            val idx = html.indexOf(marker)
            if (idx < 0) continue
            val start = html.indexOf('{', idx + marker.length)
            if (start < 0) continue
            var depth = 0
            var inStr = false
            var escaped = false
            for (i in start until html.length) {
                val ch = html[i]
                if (inStr) {
                    if (escaped) escaped = false
                    else if (ch == '\\') escaped = true
                    else if (ch == '"') inStr = false
                } else {
                    when (ch) {
                        '"' -> inStr = true
                        '{' -> depth++
                        '}' -> {
                            depth--
                            if (depth == 0) {
                                return runCatching {
                                    json.parseToJsonElement(html.substring(start, i + 1)).jsonObject
                                }.getOrNull()
                            }
                        }
                    }
                }
            }
        }
        return null
    }

    private fun fetchYoutubeResultsHtml(query: String): JsonObject? {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val req = Request.Builder()
            .url("$YT_ORIGIN/results?search_query=$encoded&hl=vi&gl=VN")
            .get()
            .header("User-Agent", USER_AGENT_WEB)
            .header("Accept-Language", "vi-VN,vi;q=0.9,en-US;q=0.8,en;q=0.7")
            .build()
        return runCatching {
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val html = resp.body?.string() ?: return@use null
                extractYtInitialData(html)
            }
        }.getOrNull()
    }

    private fun postJsonFastSearch(url: String, jsonBody: String, headers: Map<String, String>): JsonObject? {
        val builder = Request.Builder()
            .url(url)
            .post(jsonBody.toRequestBody("application/json; charset=utf-8".toMediaType()))
        headers.forEach { (k, v) -> builder.header(k, v) }
        return runCatching {
            fastSearchClient.newCall(builder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val raw = resp.body?.string() ?: return@use null
                json.parseToJsonElement(raw).jsonObject
            }
        }.getOrNull()
    }

    private fun searchYoutubeWebFallback(query: String, limit: Int = 10): List<Track> {
        val body = buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", "WEB")
                    put("clientVersion", "2.20260707.01.00")
                    put("hl", "vi")
                    put("gl", "VN")
                    cachedVisitorData?.takeIf { it.isNotBlank() }?.let { put("visitorData", it) }
                }
            }
            put("query", query)
        }.toString()
        val headers = mapOf(
            "User-Agent" to USER_AGENT_WEB,
            "Origin" to YT_ORIGIN,
            "Referer" to "$YT_ORIGIN/"
        )
        val root = postJsonFastSearch("$YT_ORIGIN/youtubei/v1/search?prettyPrint=false", body, headers)
            ?: fetchYoutubeResultsHtml(query)
            ?: return emptyList()
        val nodes = mutableListOf<JsonObject>()
        findObjectsByKey(root, "videoRenderer", nodes)
        val out = ArrayList<Track>(limit)
        val seen = HashSet<String>()
        for (v in nodes) {
            val id = v["videoId"]?.jsonPrimitive?.contentOrNull ?: continue
            if (id.length != 11 || !seen.add(id)) continue
            val durText = v["lengthText"]?.jsonObject?.let { extractRunsText(it) }?.trim().orEmpty()
            val durationMs = parseDurationToMs(durText)
            if (durationMs < 35_000L || durationMs > 15L * 60L * 1000L) continue
            val title = v["title"]?.jsonObject?.let { extractRunsText(it) }?.trim()?.takeIf { it.isNotBlank() } ?: continue
            val rawArtist = v["ownerText"]?.jsonObject?.let { extractRunsText(it) }
                ?: v["longBylineText"]?.jsonObject?.let { extractRunsText(it) }
                ?: "YouTube"
            val artist = rawArtist
                .replace(Regex("""\s*©\uFE0F?\s*$"""), "")
                .replace(Regex("""\s*-\s*Topic$""", RegexOption.IGNORE_CASE), "")
                .trim()
                .ifBlank { "YouTube" }
            val thumb = v["thumbnail"]?.jsonObject?.get("thumbnails")?.jsonArray
                ?.lastOrNull()?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull
            out.add(
                Track(
                    id = id,
                    title = title,
                    artist = artist,
                    durationMs = durationMs,
                    artworkUrl = upscaleArtworkUrl(thumb) ?: "https://i.ytimg.com/vi/$id/hqdefault.jpg",
                    source = TrackSource.YOUTUBE
                )
            )
            if (out.size >= limit) break
        }
        return out
    }

    /**
     * Lightweight single-call YouTube Music Songs search for Mood chips (falls back cleanly to HTML results
     * if POST /youtubei/v1/search is rate-limited/tar-pitted).
     */
    suspend fun searchSongsFast(query: String, limit: Int = 12): List<Track> = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) return@withContext emptyList()
        ensureVisitorData()
        val songs = withTimeoutOrNull(3_800L) {
            executeYtmSearch(cleanQuery, params = "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D")
        }.orEmpty()
        if (songs.isNotEmpty()) return@withContext songs.distinctBy { it.id }.take(limit)
        runCatching { searchYoutubeWebFallback(cleanQuery, limit) }.getOrDefault(emptyList())
    }

    suspend fun searchSongs(
        query: String,
        limit: Int = 25,
        tasteVector: UserTasteVector? = null
    ): List<Track> = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) return@withContext emptyList()
        ensureVisitorData()

        // Run 3 parallel YouTube Music streams (capped at 3.8s so POST /search tar-pitting fails over fast!)
        coroutineScope {
            val generalDef = async {
                withTimeoutOrNull(3_800L) { executeYtmSearchWithTopCard(cleanQuery, params = null) }
                    ?: (null to emptyList())
            }
            val songsDef = async {
                withTimeoutOrNull(3_800L) { executeYtmSearch(cleanQuery, params = "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D") }
                    .orEmpty()
            }
            val videosDef = async {
                withTimeoutOrNull(3_800L) { executeYtmSearch(cleanQuery, params = "EgWKAQIQAWoKEAkQBRAKEAMQBA%3D%3D") }
                    .orEmpty()
            }
            val (topCardId, generalTracks) = generalDef.await()
            val songTracks = songsDef.await()
            val videoTracks = videosDef.await()
            var merged = mergeUnifiedSearchResults(
                query = cleanQuery,
                generalTracks = generalTracks,
                songTracks = songTracks,
                videoTracks = videoTracks,
                topResultId = topCardId,
                limit = limit,
                tasteVector = tasteVector
            )
            // Automatic regular youtube.com fallback ONLY when music.youtube.com has zero strong matches
            val bestScore = merged.take(5).maxOfOrNull { queryMatchScore(cleanQuery, it) } ?: 0.0
            if (bestScore < 0.70) {
                val ytWeb = runCatching { searchYoutubeWebFallback(cleanQuery, limit = 10) }.getOrDefault(emptyList())
                if (ytWeb.isNotEmpty()) {
                    merged = mergeUnifiedSearchResults(
                        query = cleanQuery,
                        generalTracks = generalTracks,
                        songTracks = songTracks,
                        videoTracks = videoTracks + ytWeb,
                        topResultId = topCardId,
                        limit = limit,
                        tasteVector = tasteVector
                    )
                }
            }
            merged
        }
    }

    suspend fun getNewReleases(): NewReleasesFeed = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        newReleasesCache?.let { (ts, cached) ->
            if (now - ts < CACHE_TTL_MS && cached.sections.isNotEmpty()) return@withContext cached
        }
        newReleasesMutex.withLock {
            val recheck = System.currentTimeMillis()
            newReleasesCache?.let { (ts, cached) ->
                if (recheck - ts < CACHE_TTL_MS && cached.sections.isNotEmpty()) return@withLock cached
            }
            ensureVisitorData()

            fun isCleanRelease(t: Track): Boolean {
                if (t.id.length != 11 || t.title.isBlank()) return false
                if (t.durationMs > 8L * 60L * 1000L) return false
                if (SPAM_RELEASE_REGEX.containsMatchIn(t.title)) return false
                if (SmartRecommendationEngine.isUnwantedRadioVariant(t, null)) return false
                return true
            }

            // 100% pure /browse endpoints — ZERO /search calls on startup (~500ms, immune to search rate-limits!)
            coroutineScope {
                val vnPlDef = async {
                    runCatching { fetchPlaylistTracks(VN_NEW_RELEASES_PLAYLIST_ID, limit = 20).second }
                        .getOrDefault(emptyList())
                }

                val vevoPlDef = async {
                    runCatching { fetchPlaylistTracks(GLOBAL_NEW_MUSIC_FRIDAY_ID, limit = 20).second }
                        .getOrDefault(emptyList())
                }

                val ytmNewVideosDef = async {
                    withTimeoutOrNull(4_500L) {
                        runCatching {
                            val body = buildJsonObject {
                                put("context", webRemixContext())
                                put("browseId", "FEmusic_new_releases")
                            }.toString()
                            val root = postJson("${YTM_API}browse?prettyPrint=false", body, ytmHeaders())
                                ?: return@runCatching emptyList<Track>()
                            val out = mutableListOf<Track>()
                            collectMusicRenderers(root, out)
                            out.filter(::isCleanRelease).take(16)
                        }.getOrDefault(emptyList())
                    }.orEmpty()
                }

                fun dedupeClean(list: List<Track>, limit: Int): List<Track> {
                    val out = ArrayList<Track>(limit)
                    val seenIds = HashSet<String>()
                    val seenKeys = HashSet<String>()
                    for (t in list) {
                        if (out.size >= limit) break
                        if (!isCleanRelease(t) || t.id in seenIds) continue
                        val k = SmartRecommendationEngine.normalizeTrackKey(t)
                        if (k.isNotBlank() && k in seenKeys) continue
                        seenIds.add(t.id)
                        if (k.isNotBlank()) seenKeys.add(k)
                        out.add(t)
                    }
                    return out
                }

                val vnTracks = dedupeClean(vnPlDef.await(), 16)
                val globalTracks = dedupeClean(vevoPlDef.await() + ytmNewVideosDef.await(), 14)

                val combined = ArrayList<Track>(14)
                val seenCombined = HashSet<String>()
                var vi = 0
                var gi = 0
                while (combined.size < 14 && (vi < vnTracks.size || gi < globalTracks.size)) {
                    var addedVn = 0
                    while (addedVn < 2 && vi < vnTracks.size && combined.size < 14) {
                        val t = vnTracks[vi++]
                        if (seenCombined.add(t.id)) {
                            combined.add(t)
                            addedVn++
                        }
                    }
                    if (gi < globalTracks.size && combined.size < 14) {
                        val t = globalTracks[gi++]
                        if (seenCombined.add(t.id)) combined.add(t)
                    }
                }

                val sections = ArrayList<HomeSection>(2)
                if (vnTracks.isNotEmpty()) {
                    sections.add(
                        HomeSection(
                            id = "new_releases_vn",
                            title = "Nhạc Việt mới phát hành",
                            subtitle = "Đĩa đơn & ca khúc mới ra mắt tại thị trường Việt Nam",
                            tracks = vnTracks
                        )
                    )
                }
                if (globalTracks.isNotEmpty()) {
                    sections.add(
                        HomeSection(
                            id = "new_releases_global",
                            title = "Quốc tế mới phát hành",
                            subtitle = "Cập nhật mới nhất từ Vevo New Music Friday & YouTube Music",
                            tracks = globalTracks
                        )
                    )
                }

                val feed = NewReleasesFeed(
                    vnTracks = vnTracks,
                    globalTracks = globalTracks,
                    combinedTracks = combined,
                    sections = sections
                )
                if (sections.isNotEmpty()) {
                    newReleasesCache = System.currentTimeMillis() to feed
                }
                feed
            }
        }
    }

    suspend fun getHomeFeed(): List<HomeSection> = withContext(Dispatchers.IO) {
        ensureVisitorData()
        // Parallel FEmusic_home + FEmusic_explore (/browse only — ZERO /search calls -> <1s cold start!)
        coroutineScope {
            val homeDef = async {
                runCatching {
                    val body = buildJsonObject {
                        put("context", webRemixContext())
                        put("browseId", "FEmusic_home")
                    }.toString()
                    postJson("${YTM_API}browse?prettyPrint=false", body, ytmHeaders())
                }.getOrNull()
            }
            val exploreDef = async {
                runCatching {
                    val body = buildJsonObject {
                        put("context", webRemixContext())
                        put("browseId", "FEmusic_explore")
                    }.toString()
                    postJson("${YTM_API}browse?prettyPrint=false", body, ytmHeaders())
                }.getOrNull()
            }

            val sections = mutableListOf<HomeSection>()
            val seenTitles = HashSet<String>()
            for (root in listOfNotNull(homeDef.await(), exploreDef.await())) {
                val parsed = parseBrowseSections(root)
                for (sec in parsed) {
                    if (sec.tracks.size >= 3 && seenTitles.add(sec.title.lowercase())) {
                        sections.add(sec)
                    }
                }
            }
            sections.take(6)
        }
    }

    /**
     * Two-Graph YouTube Music Smart Radio harvester (1:1 parity with Auralis Desktop):
     *  1) Calls `/next` (`RDAMVM<videoId>`) to extract AutoMix tracks (with musicVideoType & album),
     *     native Radio Tuner chips (`Khám phá`, `Đình đám`, `Ít phổ biến`, mood/genre chips),
     *     and the `Related` tab `browseId` (`MPTRt_...`).
     *  2) Optionally fetches `browse(MPTRt_...)` (2.6s timeout cap) to harvest YTM's
     *     "Có thể bạn cũng thích" curated studio songs for Dual-Graph Consensus scoring.
     */
    suspend fun getSmartRadioBundle(
        videoId: String,
        limit: Int = 24,
        includeRelatedTab: Boolean = true,
        chipParams: String = ""
    ): SmartRadioBundle = withContext(Dispatchers.IO) {
        if (videoId.length != 11) return@withContext SmartRadioBundle()
        ensureVisitorData()

        val body = buildJsonObject {
            put("context", webRemixContext())
            put("videoId", videoId)
            put("playlistId", "RDAMVM$videoId")
            put("isAudioOnly", true)
            put("enablePersistentPlaylistPanel", true)
            put("tunerSettingValue", "AUTOMIX_SETTING_NORMAL")
            if (chipParams.isNotBlank()) put("params", chipParams)
        }.toString()

        val root = postJson("${YTM_API}next?prettyPrint=false", body, ytmHeaders())
            ?: return@withContext SmartRadioBundle()

        val automix = mutableListOf<Track>()
        collectPlaylistPanelTracks(root, automix)
        val cleanAutomix = automix
            .filter { it.id != videoId && it.id.length == 11 }
            .distinctBy { it.id }
            .take(limit)

        // Extract Radio Tuner Chips
        val chipNodes = mutableListOf<JsonObject>()
        findObjectsByKey(root, "chipCloudChipRenderer", chipNodes)
        val tunerChips = ArrayList<RadioTunerChip>()
        val seenChips = HashSet<String>()
        for (c in chipNodes) {
            val label = c["text"]?.jsonObject?.let { extractRunsText(it) }?.trim().orEmpty()
            val nav = c["navigationEndpoint"]?.jsonObject
            val params = nav?.get("queueUpdateCommand")?.jsonObject
                ?.get("fetchContentsCommand")?.jsonObject
                ?.get("watchEndpoint")?.jsonObject
                ?.get("params")?.jsonPrimitive?.contentOrNull
                ?: nav?.get("watchEndpoint")?.jsonObject?.get("params")?.jsonPrimitive?.contentOrNull
                ?: ""
            if (label.isNotBlank() && params.isNotBlank() && seenChips.add(label.lowercase(Locale.ROOT))) {
                tunerChips.add(RadioTunerChip(label = label, params = params))
            }
        }

        // Extract Related tab browseId (MPTRt_...)
        val tabNodes = mutableListOf<JsonObject>()
        findObjectsByKey(root, "tabRenderer", tabNodes)
        val relatedBrowseId = tabNodes.firstNotNullOfOrNull { tab ->
            tab["endpoint"]?.jsonObject
                ?.get("browseEndpoint")?.jsonObject
                ?.get("browseId")?.jsonPrimitive?.contentOrNull
                ?.takeIf { it.startsWith("MPTRt") }
        }

        val relatedTabTracks = if (includeRelatedTab && !relatedBrowseId.isNullOrBlank() && chipParams.isBlank()) {
            withTimeoutOrNull(2_600L) {
                runCatching {
                    val relBody = buildJsonObject {
                        put("context", webRemixContext())
                        put("browseId", relatedBrowseId)
                    }.toString()
                    val relRoot = postJson("${YTM_API}browse?prettyPrint=false", relBody, ytmHeaders())
                        ?: return@runCatching emptyList<Track>()
                    val carousels = mutableListOf<JsonObject>()
                    findObjectsByKey(relRoot, "musicCarouselShelfRenderer", carousels)
                    for (car in carousels) {
                        val listItems = mutableListOf<JsonObject>()
                        findObjectsByKey(car, "musicResponsiveListItemRenderer", listItems)
                        if (listItems.size >= 3) {
                            val parsed = listItems.mapNotNull { parseResponsiveListItem(it) }
                                .filter { it.id != videoId }
                                .distinctBy { it.id }
                                .map { t -> t.copy(musicVideoType = t.musicVideoType.ifBlank { "MUSIC_VIDEO_TYPE_ATV" }) }
                                .take(16)
                            if (parsed.isNotEmpty()) return@runCatching parsed
                        }
                    }
                    emptyList()
                }.getOrDefault(emptyList())
            }.orEmpty()
        } else emptyList()

        SmartRadioBundle(
            automixTracks = cleanAutomix,
            relatedTabTracks = relatedTabTracks,
            tunerChips = tunerChips.take(8),
            relatedBrowseId = relatedBrowseId
        )
    }

    suspend fun getRelatedTracks(videoId: String, limit: Int = 15): List<Track> =
        getSmartRadioBundle(videoId, limit = limit, includeRelatedTab = false).automixTracks.take(limit)

    /**
     * Fetches a public YouTube / YouTube Music playlist directly via InnerTube browse (no login needed).
     * Returns Pair(playlistTitle, tracks).
     */
    suspend fun fetchPlaylistTracks(rawPlaylistId: String, limit: Int = 100): Pair<String?, List<Track>> =
        withContext(Dispatchers.IO) {
            val cleanId = rawPlaylistId.trim()
            if (cleanId.isBlank()) return@withContext null to emptyList()
            val browseId = if (cleanId.startsWith("VL") || cleanId.startsWith("MPREb")) cleanId else "VL$cleanId"
            val body = buildJsonObject {
                put("context", webRemixContext())
                put("browseId", browseId)
            }.toString()

            val root = postJson("${YTM_API}browse?prettyPrint=false", body, ytmHeaders())
                ?: return@withContext null to emptyList()

            val title = extractPlaylistHeaderTitle(root)
            val results = mutableListOf<Track>()
            collectMusicRenderers(root, results)
            if (results.isEmpty()) {
                collectPlaylistPanelTracks(root, results)
            }
            val unique = results.filter { it.id.length == 11 }
                .distinctBy { it.id }
                .take(limit)
            title to unique
        }

    private fun extractPlaylistHeaderTitle(root: JsonObject): String? {
        val headerKeys = listOf(
            "musicResponsiveHeaderRenderer",
            "musicDetailHeaderRenderer",
            "musicEditablePlaylistDetailHeaderRenderer",
            "musicVisualHeaderRenderer"
        )
        for (key in headerKeys) {
            val headers = mutableListOf<JsonObject>()
            findObjectsByKey(root, key, headers)
            for (h in headers) {
                val t = h["title"]?.jsonObject?.let { extractRunsText(it) }?.trim()
                if (!t.isNullOrBlank()) return t
            }
        }
        return null
    }

    suspend fun getTrackMetadata(videoId: String): Track? = withContext(Dispatchers.IO) {
        val client = streamClients.first()
        val vd = ensureVisitorData()
        val body = buildPlayerRequestBody(videoId, client, vd, null, null)
        val root = postJson("${client.apiOrigin}/youtubei/v1/player?prettyPrint=false", body, playerHeaders(client, vd))
            ?: return@withContext null
        val details = root["videoDetails"]?.jsonObject ?: return@withContext null
        val title = details["title"]?.jsonPrimitive?.contentOrNull ?: return@withContext null
        val author = details["author"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val durationSec = details["lengthSeconds"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L
        val thumb = details["thumbnail"]?.jsonObject?.get("thumbnails")?.jsonArray
            ?.lastOrNull()?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull
            ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
        Track(
            id = videoId,
            title = title,
            artist = author.removeSuffix(" - Topic"),
            durationMs = durationSec * 1000L,
            artworkUrl = upscaleArtworkUrl(thumb),
            source = TrackSource.YOUTUBE
        )
    }

    /**
     * Ultra-fast, deduplicated, health-tracked stream resolver:
     * 1. Instant cache hit (0ms) or join existing in-flight prefetch for same track.
     * 2. Tries sticky proven-healthy Tier 1 direct clients FIRST (zero WebView/PoToken delay!).
     * 3. Skips HTTP probe when client is proven healthy (cuts ~400ms latency per track!).
     * 4. Lazily escalates to Tier 2 (embedded/MWEB/TVHTML5/WEB_REMIX with parallel PoToken) only if needed.
     * 5. Falls back to guest session rotation & NewPipeExtractor before ever giving up.
     */
    suspend fun resolveAudioStream(
        videoId: String,
        targetBitrateKbps: Int = 256,
        forceProbe: Boolean = false
    ): ResolvedStream? = withContext(Dispatchers.IO) {
        val cacheKey = "${videoId}_$targetBitrateKbps"
        if (!forceProbe) {
            getCachedStream(videoId, targetBitrateKbps)?.let { return@withContext it }
        }

        // Deduplicate concurrent play + prefetch requests for the exact same videoId
        val existingDeferred = inFlightResolves[cacheKey]
        if (existingDeferred != null && !forceProbe) {
            return@withContext existingDeferred.await()
        }

        val deferred = CompletableDeferred<ResolvedStream?>()
        if (inFlightResolves.putIfAbsent(cacheKey, deferred) != null && !forceProbe) {
            return@withContext inFlightResolves[cacheKey]?.await()
        }

        try {
            val result = resolveInternal(videoId, targetBitrateKbps, forceProbe, allowSessionRotate = true)
            if (result != null) {
                streamCache[cacheKey] = result
                lastUsedClientByVideo[videoId] = result.clientName
            }
            deferred.complete(result)
            result
        } catch (ce: CancellationException) {
            deferred.cancel(ce)
            throw ce
        } catch (t: Throwable) {
            deferred.complete(null)
            null
        } finally {
            inFlightResolves.remove(cacheKey, deferred)
        }
    }

    private suspend fun resolveInternal(
        videoId: String,
        targetBitrateKbps: Int,
        forceProbe: Boolean,
        allowSessionRotate: Boolean
    ): ResolvedStream? {
        val visitorData = ensureVisitorData()
        val orderedClients = healthTracker.orderCandidates(streamClients, videoId) { it.idKey }

        var lazySts: Int? = null
        var stsFetched = false
        var unverifiedFallback: ResolvedStream? = null

        for (client in orderedClients) {
            // Skip cipher-only web clients when neither EJS cipher nor direct URLs can work
            if (client.useWebPoTokens && ejsCipherSolver == null) continue

            val fetchOutcome = runCatching {
                val (root, poToken) = coroutineScope {
                    val potDeferred = if (client.useWebPoTokens && !client.sendPoTokenInPlayerRequest && !visitorData.isNullOrBlank() && poTokenEngine != null) {
                        async {
                            withTimeoutOrNull(3_500L) {
                                poTokenEngine.getWebClientPoToken(videoId, visitorData)
                            }
                        }
                    } else null

                    val playerPot = if (client.useWebPoTokens && client.sendPoTokenInPlayerRequest && !visitorData.isNullOrBlank() && poTokenEngine != null) {
                        withTimeoutOrNull(3_500L) {
                            poTokenEngine.getWebClientPoToken(videoId, visitorData)
                        }
                    } else null

                    if (client.sendPoTokenInPlayerRequest && playerPot == null) {
                        potDeferred?.cancel()
                        return@coroutineScope null to null
                    }

                    val sts = if (client.useSignatureTimestamp) {
                        if (!stsFetched) {
                            stsFetched = true
                            lazySts = withTimeoutOrNull(4_000L) {
                                runCatching { ejsCipherSolver?.getSignatureTimestamp() }.getOrNull()
                            }
                        }
                        lazySts
                    } else null

                    val body = buildPlayerRequestBody(
                        videoId = videoId,
                        client = client,
                        visitorData = visitorData,
                        signatureTimestamp = sts,
                        poToken = playerPot?.playerRequestPoToken
                    )
                    val playerJson = postJson(
                        "${client.apiOrigin}/youtubei/v1/player?prettyPrint=false",
                        body,
                        playerHeaders(client, visitorData)
                    )
                    val finalPot = playerPot ?: potDeferred?.await()
                    playerJson to finalPot
                }

                if (root == null) {
                    healthTracker.recordFailure(client.idKey)
                    return@runCatching null
                }

                val playability = root["playabilityStatus"]?.jsonObject
                val status = playability?.get("status")?.jsonPrimitive?.contentOrNull
                val reason = playability?.get("reason")?.jsonPrimitive?.contentOrNull.orEmpty()
                if (status != null && status != "OK") {
                    if (status == "LOGIN_REQUIRED" ||
                        reason.contains("not a bot", ignoreCase = true) ||
                        reason.contains("Sign in to confirm", ignoreCase = true)
                    ) {
                        healthTracker.recordBotRejection(client.idKey)
                    } else {
                        healthTracker.recordFailure(client.idKey)
                    }
                    return@runCatching null
                }

                val candidateStream = extractStreamFromResponse(root, client, poToken, targetBitrateKbps)
                    ?: return@runCatching null
                val candidateBackdrop = runCatching {
                    extractAndCacheVideoBackdrop(videoId, root, client, poToken, cacheResult = false)
                }.getOrNull()
                candidateStream to candidateBackdrop
            }.getOrNull() ?: continue

            val (resolvedStream, candidateBackdrop) = fetchOutcome
            // Proven healthy sticky clients skip extra probe round-trip for instant startup!
            val skipProbe = !forceProbe && healthTracker.isProvenHealthy(client.idKey)
            val probeOk = skipProbe || probeStreamFast(resolvedStream.url, resolvedStream.userAgent, resolvedStream.contentLength)
            if (probeOk) {
                healthTracker.recordSuccess(client.idKey)
                if (candidateBackdrop != null) {
                    videoBackdropCache[videoId] = candidateBackdrop
                }
                return resolvedStream
            }

            healthTracker.recordProbeFailure(client.idKey)
            if (unverifiedFallback == null) {
                unverifiedFallback = resolvedStream.copy(requireBoundedRange = true, resolvedAtMs = 0L)
            }
        }

        // Last-resort NewPipeExtractor fallback
        val np = runCatching { fetchStreamWithNewPipe(videoId, targetBitrateKbps) }.getOrNull()
        if (np != null && probeStreamFast(np.url, np.userAgent, np.contentLength)) {
            return np
        }

        // Guest session rotation retry once if NO probe-verified stream was found (even if an unverified 403 fallback existed!)
        if (allowSessionRotate) {
            val rotated = rotateGuestSession()
            if (!rotated.isNullOrBlank()) {
                healthTracker.clearVideoFailures(videoId)
                val retryRes = resolveInternal(videoId, targetBitrateKbps, forceProbe = true, allowSessionRotate = false)
                if (retryRes != null) return retryRes
            }
        }

        return unverifiedFallback ?: np
    }

    /**
     * Single 1-byte CDN probe placed STRICTLY PAST YouTube's 1 MB GVS PoToken wall (1.125 MB,
     * or the final byte of the file when < 1.125 MB). Clients gated behind the 1 MB PoToken wall
     * (like ANDROID_VR:1.65 / IPADOS / IOS) pass 512 KB probes with 206 but fail with 403 here,
     * so this immediately filters out broken clients before ExoPlayer starts playback!
     */
    private fun probeStreamFast(url: String, userAgent: String, contentLengthBytes: Long?): Boolean {
        val probeOffset = computeProbeOffset(contentLengthBytes)
        val rangeHeader = "bytes=$probeOffset-$probeOffset"
        val req = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", userAgent)
            .header("Range", rangeHeader)
            .build()
        return runCatching {
            probeClient.newCall(req).execute().use { resp ->
                resp.code == 200 || resp.code == 206
            }
        }.getOrDefault(false)
    }

    private suspend fun extractStreamFromResponse(
        root: JsonObject,
        client: PlayerClientSpec,
        poToken: com.auralis.music.data.remote.yt.AuralisPoToken?,
        targetBitrateKbps: Int
    ): ResolvedStream? {
        val streamingData = root["streamingData"]?.jsonObject ?: return null
        val adaptive = streamingData["adaptiveFormats"]?.jsonArray.orEmpty()
        val combined = streamingData["formats"]?.jsonArray.orEmpty()

        data class RawFormat(
            val itag: Int,
            val url: String?,
            val sigCipher: String?,
            val mimeType: String,
            val bitrate: Int,
            val contentLength: Long?,
            val isAudioOnly: Boolean,
            val isDefaultTrack: Boolean,
            val isAutoDubbed: Boolean,
            val audioChannels: Int
        )

        fun parseList(arr: List<JsonElement>): List<RawFormat> = arr.mapNotNull { elem ->
            val obj = elem.jsonObject
            val url = obj["url"]?.jsonPrimitive?.contentOrNull
            val sigCipher = obj["signatureCipher"]?.jsonPrimitive?.contentOrNull
                ?: obj["cipher"]?.jsonPrimitive?.contentOrNull
            if (url.isNullOrBlank() && sigCipher.isNullOrBlank()) return@mapNotNull null
            val mime = obj["mimeType"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val itag = obj["itag"]?.jsonPrimitive?.intOrNull ?: 0
            val bitrate = obj["bitrate"]?.jsonPrimitive?.intOrNull ?: 0
            val contentLen = obj["contentLength"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                ?: obj["contentLength"]?.jsonPrimitive?.longOrNull
            val isAudioOnly = mime.startsWith("audio/", ignoreCase = true) && obj["width"] == null
            if (!isAudioOnly && !mime.contains("mp4", ignoreCase = true)) return@mapNotNull null
            val audioTrack = obj["audioTrack"]?.jsonObject
            val isDefault = audioTrack?.get("audioIsDefault")?.jsonPrimitive?.contentOrNull == "true"
            val isDubbed = audioTrack?.get("isAutoDubbed")?.jsonPrimitive?.contentOrNull == "true"
            val channels = obj["audioChannels"]?.jsonPrimitive?.intOrNull ?: 2
            RawFormat(itag, url, sigCipher, mime, bitrate, contentLen, isAudioOnly, isDefault, isDubbed, channels)
        }

        val adaptiveParsed = parseList(adaptive)
        val audioOnlyAll = adaptiveParsed.filter { it.isAudioOnly }
        val audioPreferredTrack = audioOnlyAll.filter { it.isDefaultTrack }
            .ifEmpty { audioOnlyAll.filter { !it.isAutoDubbed } }
            .ifEmpty { audioOnlyAll }

        // Fallback to progressive formats (e.g. itag 18 MP4) if adaptive audio is unavailable
        val pool = audioPreferredTrack.ifEmpty { parseList(combined) }
        if (pool.isEmpty()) {
            val hls = streamingData["hlsManifestUrl"]?.jsonPrimitive?.contentOrNull
            if (!hls.isNullOrBlank()) {
                return ResolvedStream(
                    url = hls,
                    mimeType = "application/x-mpegURL",
                    bitrate = 128_000,
                    userAgent = client.userAgent,
                    clientName = "${client.idKey}-HLS"
                )
            }
            return null
        }

        // Strongly prefer hardware-decoded audio/mp4 (AAC) across all Android devices & emulators,
        // falling back cleanly to audio/webm (Opus) when mp4 isn't available.
        val targetBps = targetBitrateKbps * 1000
        val chosen = if (targetBitrateKbps >= 200) {
            pool.sortedWith(
                compareByDescending<RawFormat> { it.isAudioOnly }
                    .thenByDescending { it.mimeType.startsWith("audio/mp4", ignoreCase = true) }
                    .thenByDescending { it.audioChannels }
                    .thenByDescending { it.bitrate }
            ).first()
        } else {
            val mp4Pool = pool.filter { it.mimeType.startsWith("audio/mp4", ignoreCase = true) }.ifEmpty { pool }
            mp4Pool.minByOrNull { kotlin.math.abs(it.bitrate - targetBps) } ?: mp4Pool.first()
        }

        val rawUrl = chosen.url?.takeIf { it.isNotBlank() }
            ?: chosen.sigCipher?.let { ejsCipherSolver?.deobfuscateSignatureCipher(it) }
            ?: return null

        var finalUrl = if (client.useSignatureTimestamp || client.useWebPoTokens || N_PARAM_REGEX.containsMatchIn(rawUrl)) {
            if (ejsCipherSolver != null && (client.useSignatureTimestamp || client.useWebPoTokens)) {
                ejsCipherSolver.transformNParam(rawUrl)
            } else rawUrl
        } else {
            rawUrl
        }

        val streamingPot = poToken?.streamingDataPoToken
        if (client.useWebPoTokens && !streamingPot.isNullOrBlank() && "pot=" !in finalUrl) {
            val sep = if ('?' in finalUrl) '&' else '?'
            finalUrl = "$finalUrl${sep}pot=${URLEncoder.encode(streamingPot, "UTF-8")}"
        }

        return ResolvedStream(
            url = finalUrl,
            mimeType = chosen.mimeType.substringBefore(";").trim(),
            bitrate = chosen.bitrate,
            userAgent = client.userAgent,
            clientName = client.idKey,
            contentLength = chosen.contentLength,
            requireBoundedRange = client.requireBoundedRange || finalUrl.contains("googlevideo.com")
        )
    }

    /**
     * Harvests a direct H.264 (avc1) 480p-720p video-only MP4 stream from an existing `/player` JSON
     * at ZERO extra network cost, and classifies whether the video is a true MV/visualizer vs
     * an auto-generated static "- Topic" Art Track (ATV).
     */
    private suspend fun extractAndCacheVideoBackdrop(
        videoId: String,
        root: JsonObject,
        client: PlayerClientSpec,
        poToken: com.auralis.music.data.remote.yt.AuralisPoToken?,
        cacheResult: Boolean = true
    ): ResolvedVideoBackdrop? {
        val details = root["videoDetails"]?.jsonObject
        val videoTitle = details?.get("title")?.jsonPrimitive?.contentOrNull.orEmpty()
        val author = details?.get("author")?.jsonPrimitive?.contentOrNull.orEmpty()
        val desc = details?.get("shortDescription")?.jsonPrimitive?.contentOrNull.orEmpty()
        val musicVideoType = details?.get("musicVideoType")?.jsonPrimitive?.contentOrNull.orEmpty()
        val durationSec = details?.get("lengthSeconds")?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L

        val isStaticArtTrack = musicVideoType.equals("MUSIC_VIDEO_TYPE_ATV", ignoreCase = true) ||
            author.endsWith(" - Topic", ignoreCase = true) ||
            desc.startsWith("Provided to YouTube by ", ignoreCase = true) ||
            desc.startsWith("Auto-generated by YouTube", ignoreCase = true)

        val streamingData = root["streamingData"]?.jsonObject ?: return null
        val adaptive = streamingData["adaptiveFormats"]?.jsonArray.orEmpty()
        val muxed = streamingData["formats"]?.jsonArray.orEmpty()

        fun parseCandidates(arr: List<kotlinx.serialization.json.JsonElement>): List<MotionVideoCandidate> =
            arr.mapNotNull { elem ->
                val obj = elem.jsonObject
                val mime = obj["mimeType"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                if (!mime.startsWith("video/mp4", ignoreCase = true)) return@mapNotNull null
                val url = obj["url"]?.jsonPrimitive?.contentOrNull
                val sigCipher = obj["signatureCipher"]?.jsonPrimitive?.contentOrNull
                    ?: obj["cipher"]?.jsonPrimitive?.contentOrNull
                if (url.isNullOrBlank() && sigCipher.isNullOrBlank()) return@mapNotNull null
                val contentLen = obj["contentLength"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                    ?: obj["contentLength"]?.jsonPrimitive?.longOrNull
                val width = obj["width"]?.jsonPrimitive?.intOrNull ?: 0
                val height = obj["height"]?.jsonPrimitive?.intOrNull ?: 0
                if (height < 360 || height > 1440) return@mapNotNull null
                val bitrate = obj["bitrate"]?.jsonPrimitive?.intOrNull ?: 0
                val isH264 = mime.contains("avc1", ignoreCase = true)
                MotionVideoCandidate(url, sigCipher, contentLen, width, height, bitrate, isH264)
            }

        val candidates = parseCandidates(adaptive).ifEmpty { parseCandidates(muxed) }
        val chosen = pickBestMotionVideoCandidate(candidates) ?: return null

        val rawUrl = chosen.url?.takeIf { it.isNotBlank() }
            ?: chosen.sigCipher?.let { ejsCipherSolver?.deobfuscateSignatureCipher(it) }
            ?: return null

        var finalUrl = if (client.useSignatureTimestamp || client.useWebPoTokens || N_PARAM_REGEX.containsMatchIn(rawUrl)) {
            if (ejsCipherSolver != null && (client.useSignatureTimestamp || client.useWebPoTokens)) {
                ejsCipherSolver.transformNParam(rawUrl)
            } else rawUrl
        } else {
            rawUrl
        }

        val streamingPot = poToken?.streamingDataPoToken
        if (client.useWebPoTokens && !streamingPot.isNullOrBlank() && "pot=" !in finalUrl) {
            val sep = if ('?' in finalUrl) '&' else '?'
            finalUrl = "$finalUrl${sep}pot=${URLEncoder.encode(streamingPot, "UTF-8")}"
        }

        val staticStillVideo = isLikelyStaticStillVideo(desc, chosen.contentLength, durationSec)
        val backdrop = ResolvedVideoBackdrop(
            videoId = videoId,
            url = finalUrl,
            userAgent = client.userAgent,
            videoTitle = videoTitle,
            author = author,
            musicVideoType = musicVideoType,
            contentLength = chosen.contentLength,
            width = chosen.width,
            height = chosen.height,
            durationSec = durationSec,
            isLikelyMotionVideo = !isStaticArtTrack && !staticStillVideo
        )
        if (cacheResult) {
            videoBackdropCache[videoId] = backdrop
        }
        return backdrop
    }

    private fun fetchStreamWithNewPipe(videoId: String, targetBitrateKbps: Int): ResolvedStream? {
        if (newPipeInitialized.compareAndSet(false, true)) {
            NewPipe.init(OkHttpNewPipeDownloader(okHttpClient))
        }
        val info = StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$videoId")
        val streams = info.audioStreams.filter { !it.content.isNullOrBlank() }
        if (streams.isEmpty()) return null

        val mp4Preferred = streams.filter { it.format?.mimeType?.contains("mp4", true) == true }.ifEmpty { streams }
        val chosen = if (targetBitrateKbps >= 200) {
            mp4Preferred.maxByOrNull { it.averageBitrate } ?: mp4Preferred.first()
        } else {
            mp4Preferred.minByOrNull { kotlin.math.abs(it.averageBitrate - targetBitrateKbps) } ?: mp4Preferred.first()
        }

        return ResolvedStream(
            url = chosen.content,
            mimeType = chosen.format?.mimeType ?: "audio/mp4",
            bitrate = chosen.averageBitrate * 1000,
            userAgent = USER_AGENT_WEB,
            clientName = "NewPipeExtractor",
            requireBoundedRange = chosen.content.contains("googlevideo.com")
        )
    }

    private fun executeYtmSearch(query: String, params: String?): List<Track> {
        return executeYtmSearchWithTopCard(query, params).second
    }

    private fun executeYtmSearchWithTopCard(query: String, params: String?): Pair<String?, List<Track>> {
        val body = buildJsonObject {
            put("context", webRemixContext())
            put("query", query)
            if (params != null) put("params", params)
        }.toString()
        val root = postJsonFastSearch("${YTM_API}search?prettyPrint=false", body, ytmHeaders()) ?: return null to emptyList()
        val topCards = mutableListOf<JsonObject>()
        findObjectsByKey(root, "musicCardShelfRenderer", topCards)
        val topTrack = topCards.firstNotNullOfOrNull { parseCardShelfItem(it) }
        val tracks = mutableListOf<Track>()
        if (topTrack != null) tracks.add(topTrack)
        collectMusicRenderers(root, tracks)
        return topTrack?.id to tracks.distinctBy { it.id }
    }

    private fun parseBrowseSections(root: JsonObject): List<HomeSection> {
        val sections = mutableListOf<HomeSection>()
        val shelves = mutableListOf<JsonObject>()
        findObjectsByKey(root, "musicCarouselShelfRenderer", shelves)
        findObjectsByKey(root, "musicShelfRenderer", shelves)

        shelves.forEachIndexed { idx, shelf ->
            val headerTitle = shelf["header"]?.jsonObject
                ?.get("musicCarouselShelfBasicHeaderRenderer")?.jsonObject
                ?.get("title")?.jsonObject
                ?.let { extractRunsText(it) }
                ?: shelf["title"]?.jsonObject?.let { extractRunsText(it) }
                ?: return@forEachIndexed

            val tracks = mutableListOf<Track>()
            collectMusicRenderers(shelf, tracks)
            val unique = tracks.distinctBy { it.id }
            if (unique.size >= 2) {
                sections.add(
                    HomeSection(
                        id = "home_$idx",
                        title = headerTitle,
                        tracks = unique.take(15)
                    )
                )
            }
        }
        return sections
    }

    private fun collectMusicRenderers(element: JsonElement, out: MutableList<Track>) {
        when (element) {
            is JsonObject -> {
                element["musicCardShelfRenderer"]?.jsonObject?.let { card ->
                    parseCardShelfItem(card)?.let { out.add(it) }
                }
                element["musicResponsiveListItemRenderer"]?.jsonObject?.let { item ->
                    parseResponsiveListItem(item)?.let { out.add(it) }
                }
                element["musicTwoRowItemRenderer"]?.jsonObject?.let { item ->
                    parseTwoRowItem(item)?.let { out.add(it) }
                }
                for (value in element.values) {
                    collectMusicRenderers(value, out)
                }
            }
            is JsonArray -> {
                for (item in element) {
                    collectMusicRenderers(item, out)
                }
            }
            else -> Unit
        }
    }

    private fun extractMusicVideoType(node: JsonObject): String {
        fun fromWatch(ep: JsonObject?): String? =
            ep?.get("watchEndpointMusicSupportedConfigs")?.jsonObject
                ?.get("watchEndpointMusicConfig")?.jsonObject
                ?.get("musicVideoType")?.jsonPrimitive?.contentOrNull

        val overlayWatch = node["overlay"]?.jsonObject
            ?.get("musicItemThumbnailOverlayRenderer")?.jsonObject
            ?.get("content")?.jsonObject
            ?.get("musicPlayButtonRenderer")?.jsonObject
            ?.get("playNavigationEndpoint")?.jsonObject
            ?.get("watchEndpoint")?.jsonObject
        fromWatch(overlayWatch)?.let { return it }

        val thumbOverlayWatch = node["thumbnailOverlay"]?.jsonObject
            ?.get("musicItemThumbnailOverlayRenderer")?.jsonObject
            ?.get("content")?.jsonObject
            ?.get("musicPlayButtonRenderer")?.jsonObject
            ?.get("playNavigationEndpoint")?.jsonObject
            ?.get("watchEndpoint")?.jsonObject
        fromWatch(thumbOverlayWatch)?.let { return it }

        fromWatch(node["navigationEndpoint"]?.jsonObject?.get("watchEndpoint")?.jsonObject)?.let { return it }
        fromWatch(node["onTap"]?.jsonObject?.get("watchEndpoint")?.jsonObject)?.let { return it }

        val flexRunWatch = node["flexColumns"]?.jsonArray?.getOrNull(0)?.jsonObject
            ?.get("musicResponsiveListItemFlexColumnRenderer")?.jsonObject
            ?.get("text")?.jsonObject
            ?.get("runs")?.jsonArray?.getOrNull(0)?.jsonObject
            ?.get("navigationEndpoint")?.jsonObject
            ?.get("watchEndpoint")?.jsonObject
        fromWatch(flexRunWatch)?.let { return it }

        node["title"]?.jsonObject?.get("runs")?.jsonArray?.forEach { run ->
            fromWatch(run.jsonObject["navigationEndpoint"]?.jsonObject?.get("watchEndpoint")?.jsonObject)?.let { return it }
        }
        node["buttons"]?.jsonArray?.forEach { btn ->
            fromWatch(btn.jsonObject["buttonRenderer"]?.jsonObject?.get("command")?.jsonObject?.get("watchEndpoint")?.jsonObject)?.let { return it }
        }
        return ""
    }

    private fun parseCardShelfItem(card: JsonObject): Track? {
        val titleObj = card["title"]?.jsonObject
        val videoId = titleObj?.get("runs")?.jsonArray?.firstNotNullOfOrNull { run ->
            run.jsonObject["navigationEndpoint"]?.jsonObject
                ?.get("watchEndpoint")?.jsonObject
                ?.get("videoId")?.jsonPrimitive?.contentOrNull
        } ?: card["onTap"]?.jsonObject
            ?.get("watchEndpoint")?.jsonObject
            ?.get("videoId")?.jsonPrimitive?.contentOrNull
            ?: card["buttons"]?.jsonArray?.firstNotNullOfOrNull { btn ->
                btn.jsonObject["buttonRenderer"]?.jsonObject
                    ?.get("command")?.jsonObject
                    ?.get("watchEndpoint")?.jsonObject
                    ?.get("videoId")?.jsonPrimitive?.contentOrNull
            }
            ?: return null
        if (videoId.length != 11) return null

        val title = titleObj?.let { extractRunsText(it) }?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val subRaw = card["subtitle"]?.jsonObject?.let { extractRunsText(it) }.orEmpty()
        val subParts = subRaw.split("•", "·").map { it.replace('\u00A0', ' ').trim() }.filter { it.isNotBlank() }
        var durationMs = 0L
        var playCountApprox = 0L
        var playCountLabel = ""
        val cleanArtists = mutableListOf<String>()
        val durationRegex = Regex("""^\d{1,2}:\d{2}(:\d{2})?$""")
        val metaNoiseRegex = Regex("""^(bài hát|song|video|album|đĩa nhạc|single|ep|\d[\d.,\s]*[kmbtrngỳy]+)$""", RegexOption.IGNORE_CASE)
        for (part in subParts) {
            if (durationRegex.matches(part)) {
                durationMs = parseDurationToMs(part)
            } else if (COUNT_META_REGEX.containsMatchIn(part)) {
                val (cnt, lbl) = parseApproxPlayCount(part)
                if (cnt > playCountApprox) {
                    playCountApprox = cnt
                    playCountLabel = lbl
                }
            } else if (!metaNoiseRegex.matches(part)) {
                cleanArtists.add(part.replace(Regex("""\s*©\uFE0F?\s*$"""), "").trim())
            }
        }
        val artist = (cleanArtists.firstOrNull() ?: "Auralis").replace(Regex("""\s*-\s*Topic$""", RegexOption.IGNORE_CASE), "")
        val musicVideoType = extractMusicVideoType(card)
        val thumb = card["thumbnail"]?.jsonObject
            ?.get("musicThumbnailRenderer")?.jsonObject
            ?.get("thumbnail")?.jsonObject
            ?.get("thumbnails")?.jsonArray
            ?.lastOrNull()?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull

        return Track(
            id = videoId,
            title = title,
            artist = artist,
            durationMs = durationMs,
            artworkUrl = upscaleArtworkUrl(thumb) ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
            source = TrackSource.YOUTUBE,
            musicVideoType = musicVideoType,
            playCountApprox = playCountApprox,
            playCountLabel = playCountLabel,
            isTopResult = true
        )
    }

    private fun collectPlaylistPanelTracks(element: JsonElement, out: MutableList<Track>) {
        when (element) {
            is JsonObject -> {
                element["playlistPanelVideoRenderer"]?.jsonObject?.let { item ->
                    val videoId = item["videoId"]?.jsonPrimitive?.contentOrNull ?: return@let
                    val title = item["title"]?.jsonObject?.let { extractRunsText(it) } ?: return@let
                    val bylineRaw = item["longBylineText"]?.jsonObject?.let { extractRunsText(it) }
                        ?: item["shortBylineText"]?.jsonObject?.let { extractRunsText(it) }.orEmpty()
                    val bylineParts = bylineRaw.split("•", "·").map { it.trim() }.filter { it.isNotBlank() }
                    val artist = bylineParts.firstOrNull().orEmpty().replace(Regex("""\s*-\s*Topic$""", RegexOption.IGNORE_CASE), "")
                    val album = bylineParts.getOrNull(1)?.takeUnless { Regex("""^\d{4}$""").matches(it) }.orEmpty()
                    val durationText = item["lengthText"]?.jsonObject?.let { extractRunsText(it) }
                    val mvType = extractMusicVideoType(item)
                    val thumb = item["thumbnail"]?.jsonObject?.get("thumbnails")?.jsonArray
                        ?.lastOrNull()?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull
                    out.add(
                        Track(
                            id = videoId,
                            title = title,
                            artist = artist,
                            album = album,
                            durationMs = parseDurationToMs(durationText),
                            artworkUrl = upscaleArtworkUrl(thumb)
                                ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
                            source = TrackSource.YOUTUBE,
                            musicVideoType = mvType
                        )
                    )
                }
                for (value in element.values) {
                    collectPlaylistPanelTracks(value, out)
                }
            }
            is JsonArray -> {
                for (item in element) collectPlaylistPanelTracks(item, out)
            }
            else -> Unit
        }
    }

    private fun parseResponsiveListItem(item: JsonObject): Track? {
        val videoId = item["playlistItemData"]?.jsonObject?.get("videoId")?.jsonPrimitive?.contentOrNull
            ?: findFirstStringByKey(item, "videoId")
            ?: return null
        if (videoId.length != 11) return null

        val flexColumns = item["flexColumns"]?.jsonArray.orEmpty()
        val texts = flexColumns.mapNotNull { col ->
            col.jsonObject["musicResponsiveListItemFlexColumnRenderer"]?.jsonObject
                ?.get("text")?.jsonObject
                ?.let { extractRunsText(it) }
                ?.trim()
                ?.takeIf { it.isNotBlank() }
        }
        val title = texts.firstOrNull() ?: return null
        val metaParts = texts.drop(1)
            .joinToString(" • ")
            .split("•", "·")
            .map { it.replace('\u00A0', ' ').trim() }
            .filter { it.isNotBlank() }

        val durationRegex = Regex("""^\d{1,2}:\d{2}(:\d{2})?$""")
        val metaNoiseRegex = Regex("""^(bài hát|song|video|album|đĩa nhạc|single|ep|\d[\d.,\s]*[kmbtrngỳy]+)$""", RegexOption.IGNORE_CASE)
        var durationMs = 0L
        var playCountApprox = 0L
        var playCountLabel = ""
        val cleanArtists = mutableListOf<String>()
        for (part in metaParts) {
            if (durationRegex.matches(part)) {
                durationMs = parseDurationToMs(part)
            } else if (COUNT_META_REGEX.containsMatchIn(part)) {
                val (cnt, lbl) = parseApproxPlayCount(part)
                if (cnt > playCountApprox) {
                    playCountApprox = cnt
                    playCountLabel = lbl
                }
            } else if (!metaNoiseRegex.matches(part)) {
                cleanArtists.add(part.replace(Regex("""\s*©\uFE0F?\s*$"""), "").trim())
            }
        }
        val artist = cleanArtists.firstOrNull().orEmpty().replace(Regex("""\s*-\s*Topic$""", RegexOption.IGNORE_CASE), "")
        val album = cleanArtists.getOrNull(1).orEmpty()
        val musicVideoType = extractMusicVideoType(item)

        val thumb = item["thumbnail"]?.jsonObject
            ?.get("musicThumbnailRenderer")?.jsonObject
            ?.get("thumbnail")?.jsonObject
            ?.get("thumbnails")?.jsonArray
            ?.lastOrNull()?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull

        return Track(
            id = videoId,
            title = title,
            artist = artist,
            album = album,
            durationMs = durationMs,
            artworkUrl = upscaleArtworkUrl(thumb) ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
            source = TrackSource.YOUTUBE,
            musicVideoType = musicVideoType,
            playCountApprox = playCountApprox,
            playCountLabel = playCountLabel
        )
    }

    private fun parseTwoRowItem(item: JsonObject): Track? {
        val watchEndpoint = item["navigationEndpoint"]?.jsonObject?.get("watchEndpoint")?.jsonObject
            ?: return null
        val videoId = watchEndpoint["videoId"]?.jsonPrimitive?.contentOrNull ?: return null
        if (videoId.length != 11) return null

        val title = item["title"]?.jsonObject?.let { extractRunsText(it) }?.takeIf { it.isNotBlank() }
            ?: return null
        val subtitle = item["subtitle"]?.jsonObject?.let { extractRunsText(it) }.orEmpty()
        val artist = subtitle.split("•", "·")
            .map { it.trim() }
            .firstOrNull { it.isNotBlank() && !it.equals("Song", true) && !it.equals("Video", true) }
            .orEmpty()

        val thumb = item["thumbnailRenderer"]?.jsonObject
            ?.get("musicThumbnailRenderer")?.jsonObject
            ?.get("thumbnail")?.jsonObject
            ?.get("thumbnails")?.jsonArray
            ?.lastOrNull()?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull

        return Track(
            id = videoId,
            title = title,
            artist = artist,
            artworkUrl = upscaleArtworkUrl(thumb) ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
            source = TrackSource.YOUTUBE
        )
    }

    private fun extractRunsText(obj: JsonObject): String {
        obj["simpleText"]?.jsonPrimitive?.contentOrNull?.let { return it }
        val runs = obj["runs"]?.jsonArray ?: return ""
        return runs.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull }.joinToString("")
    }

    private fun findFirstStringByKey(element: JsonElement, key: String): String? {
        when (element) {
            is JsonObject -> {
                element[key]?.jsonPrimitive?.contentOrNull?.let { return it }
                for (v in element.values) {
                    findFirstStringByKey(v, key)?.let { return it }
                }
            }
            is JsonArray -> {
                for (item in element) {
                    findFirstStringByKey(item, key)?.let { return it }
                }
            }
            else -> Unit
        }
        return null
    }

    private fun findObjectsByKey(element: JsonElement, key: String, out: MutableList<JsonObject>) {
        when (element) {
            is JsonObject -> {
                element[key]?.jsonObject?.let { out.add(it) }
                for (v in element.values) findObjectsByKey(v, key, out)
            }
            is JsonArray -> {
                for (item in element) findObjectsByKey(item, key, out)
            }
            else -> Unit
        }
    }

    private fun webRemixContext(): JsonObject = buildJsonObject {
        putJsonObject("client") {
            put("clientName", "WEB_REMIX")
            put("clientVersion", "1.20261115.14.00")
            put("hl", "vi")
            put("gl", "VN")
        }
    }

    private fun buildPlayerRequestBody(
        videoId: String,
        client: PlayerClientSpec,
        visitorData: String?,
        signatureTimestamp: Int?,
        poToken: String?
    ): String = buildJsonObject {
        putJsonObject("context") {
            putJsonObject("client") {
                put("clientName", client.name)
                put("clientVersion", client.version)
                put("hl", "vi")
                put("gl", "VN")
                if (client.includeUserAgentInContext) put("userAgent", client.userAgent)
                client.osName?.let { put("osName", it) }
                client.osVersion?.let { put("osVersion", it) }
                client.deviceMake?.let { put("deviceMake", it) }
                client.deviceModel?.let { put("deviceModel", it) }
                client.androidSdkVersion?.let { put("androidSdkVersion", it) }
                visitorData?.takeIf { it.isNotBlank() }?.let { put("visitorData", it) }
            }
            if (client.isEmbedded) {
                putJsonObject("thirdParty") {
                    put("embedUrl", "https://www.youtube.com/watch?v=$videoId")
                }
            }
        }
        put("videoId", videoId)
        if (signatureTimestamp != null) {
            putJsonObject("playbackContext") {
                putJsonObject("contentPlaybackContext") {
                    put("signatureTimestamp", signatureTimestamp)
                }
            }
        }
        if (!poToken.isNullOrBlank()) {
            putJsonObject("serviceIntegrityDimensions") {
                put("poToken", poToken)
            }
        }
        put("contentCheckOk", true)
        put("racyCheckOk", true)
    }.toString()

    private fun ytmHeaders(): Map<String, String> = mapOf(
        "User-Agent" to USER_AGENT_WEB,
        "Origin" to YTM_ORIGIN,
        "Referer" to "$YTM_ORIGIN/",
        "X-YouTube-Client-Name" to "67",
        "X-YouTube-Client-Version" to "1.20261115.14.00",
        "Accept-Language" to "vi-VN,vi;q=0.9,en-US;q=0.8,en;q=0.7"
    )

    private fun playerHeaders(client: PlayerClientSpec, visitorData: String?): Map<String, String> =
        buildMap {
            put("User-Agent", client.userAgent)
            put("X-Goog-Api-Format-Version", "1")
            put("X-YouTube-Client-Name", client.clientId)
            put("X-YouTube-Client-Version", client.version)
            if (client.sendOriginHeaders) {
                put("Origin", client.apiOrigin)
                put("X-Origin", client.apiOrigin)
                put("Referer", "${client.apiOrigin}/")
            }
            visitorData?.takeIf { it.isNotBlank() }?.let { put("X-Goog-Visitor-Id", it) }
        }

    private fun postJson(url: String, body: String, headers: Map<String, String>): JsonObject? {
        val reqBuilder = Request.Builder()
            .url(url)
            .post(body.toRequestBody(JSON_MEDIA.toMediaType()))
        headers.forEach { (k, v) -> reqBuilder.header(k, v) }
        return runCatching {
            okHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val raw = resp.body?.string() ?: return@use null
                json.parseToJsonElement(raw).jsonObject
            }
        }.getOrNull()
    }

    private class OkHttpNewPipeDownloader(private val client: OkHttpClient) : Downloader() {
        override fun execute(request: NpRequest): NpResponse {
            val builder = Request.Builder()
                .url(request.url())
                .method(
                    request.httpMethod(),
                    request.dataToSend()?.toRequestBody()
                )
                .header("User-Agent", USER_AGENT_WEB)
            request.headers().forEach { (k, values) ->
                if (values.size == 1) builder.header(k, values[0])
                else {
                    builder.removeHeader(k)
                    values.forEach { builder.addHeader(k, it) }
                }
            }
            client.newCall(builder.build()).execute().use { resp ->
                return NpResponse(
                    resp.code,
                    resp.message,
                    resp.headers.toMultimap(),
                    resp.body?.string().orEmpty(),
                    resp.request.url.toString()
                )
            }
        }
    }
}
