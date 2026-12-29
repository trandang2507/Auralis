package com.auralis.music.playback

import com.auralis.music.data.model.HomeSection
import com.auralis.music.data.model.Track
import com.auralis.music.data.model.TrackSource
import java.text.Normalizer
import java.util.Locale
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

enum class RadioTunerMode(val labelVi: String) {
    BALANCED("Phù hợp"),
    DISCOVER("Khám phá"),
    POPULAR("Đình đám"),
    FAMILIAR("Quen thuộc")
}

data class ArtistCredit(
    val name: String,
    val norm: String,
    val weight: Double
)

data class UserTasteVector(
    val artistWeights: Map<String, Double> = emptyMap(),
    val artistDisplay: Map<String, String> = emptyMap(),
    val trackWeights: Map<String, Double> = emptyMap(),
    val baseTitleWeights: Map<String, Double> = emptyMap(),
    val heavilySkippedIds: Set<String> = emptySet(),
    val dislikedArtists: Set<String> = emptySet(),
    val knownTrackIds: Set<String> = emptySet(),
    val knownBaseTitles: Set<String> = emptySet(),
    val viPreference: Double = 0.5,
    val hasHistory: Boolean = false
)

data class TasteArtistSeed(
    val name: String,
    val seed: Track,
    val score: Double
)

data class TasteProfile(
    val seeds: List<Track>,
    val topArtist: TasteArtistSeed?,
    val frequentTracks: List<Track>,
    val cleanFavorites: List<Track>,
    val heavilySkippedIds: Set<String>,
    val tasteVector: UserTasteVector = UserTasteVector()
)

/**
 * YouTube-Music-grade Two-Stage Recommendation & True-Completion Engine (1:1 parity with Auralis Desktop):
 *  1. Filters karaoke / beat / lyrics-reup / TV-clip / bloated-duration junk unless the seed itself requests it.
 *  2. Counts "Hay nghe" strictly from genuine >=75% continuous listens — never from quick clicks.
 *  3. Builds a recency-decayed personal Taste Vector (artists, featured collaborators, song titles, negative skips).
 *  4. Scores Dual-Graph candidates (RDAMVM AutoMix + MPTRt_ Related tab) with Consensus bonus + MMR Artist Diversity.
 *  5. Builds multi-seed Home shelves: Dành riêng cho bạn -> Tương tự Top Artist -> Khám phá mới hợp gu -> Nhạc mới.
 */
object SmartRecommendationEngine {

    private val UNWANTED_VARIANT_REGEXES: List<Regex> = listOf(
        Regex("\\bkaraoke\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(beat|beat goc|beat chuan|ballad beat|lofi beat|remix beat)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(instrumental|nhac nen|backing track|off vocal)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(sped up|speed up|nightcore)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(slowed|reverb)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(8d audio|16d audio|8d)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(ringtone|nhac chuong)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(lyrics?\\s*video|vietsub|engsub)\\b|\\[lyrics?\\]|\\(lyrics?\\)", RegexOption.IGNORE_CASE),
        Regex("\\b(live stage|full tap|tap full|reaction|teaser|trailer|parody|nhac che|1 hour|1 gio|tuyen tap|lien khuc)\\b|\\[performance\\]", RegexOption.IGNORE_CASE),
        Regex("\\b(cover|guitar cover|piano cover|drum cover)\\b", RegexOption.IGNORE_CASE),
        Regex("\\bmashup\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(remix|vinahouse|nonstop|dj)\\b", RegexOption.IGNORE_CASE)
    )

    private val DIACRITICS_REGEX = Regex("\\p{InCombiningDiacriticalMarks}+")
    private val BRACKETS_REGEX = Regex("\\([^)]*\\)|\\[[^\\]]*\\]")
    private val SQUARE_BRACKETS_REGEX = Regex("\\[[^\\]]*\\]")
    private val PAREN_BRACKETS_REGEX = Regex("\\([^)]*\\)")
    private val PIPE_TAIL_REGEX = Regex("\\|.*$")
    private val DASH_SPLIT_REGEX = Regex("\\s+[-–—]\\s+")
    private val NON_ALNUM_REGEX = Regex("[^a-z0-9\\s]")
    private val MULTI_SPACE_REGEX = Regex("\\s+")
    private val ARTIST_SPLIT_REGEX = Regex(",|&|\\bft\\.?\\b|\\bfeat\\.?\\b|\\bvà\\b|\\bva\\b|\\bcùng với\\b|\\bcung voi\\b|\\bx\\b", RegexOption.IGNORE_CASE)
    private val PAREN_FEAT_REGEX = Regex("\\((?:cùng với|cung voi|feat\\.?|ft\\.?)\\s+([^)]+)\\)", RegexOption.IGNORE_CASE)
    private val INLINE_FEAT_REGEX = Regex("(?:^|\\s)(?:ft\\.?|feat\\.?)\\s+([^-|\\[\\]()]+)", RegexOption.IGNORE_CASE)
    private val CHANNEL_NOISE_REGEX = Regex("\\b(official|music|channel|vevo)\\b", RegexOption.IGNORE_CASE)
    private val TOPIC_SUFFIX_REGEX = Regex("\\s*-\\s*Topic$", RegexOption.IGNORE_CASE)
    private val COPYRIGHT_SUFFIX_REGEX = Regex("\\s*©\\uFE0F?\\s*$")
    private val VIETNAMESE_CHAR_REGEX = Regex("[àáảãạăằắẳẵặâầấẩẫậèéẻẽẹêềếểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵđ]", RegexOption.IGNORE_CASE)
    private val ISO_DATE_REGEX = Regex("^(\\d{4})-(\\d{2})-(\\d{2})")

    fun stripDiacritics(input: String?): String {
        if (input.isNullOrEmpty()) return ""
        val normalized = Normalizer.normalize(input, Normalizer.Form.NFD)
        return DIACRITICS_REGEX.replace(normalized, "")
            .replace('đ', 'd')
            .replace('Đ', 'd')
            .lowercase(Locale.ROOT)
    }

    fun extractPrimaryArtist(artist: String?): String {
        val raw = artist?.trim().orEmpty()
        if (raw.isBlank()) return ""
        return ARTIST_SPLIT_REGEX.split(raw).firstOrNull().orEmpty()
            .replace(TOPIC_SUFFIX_REGEX, "")
            .replace(COPYRIGHT_SUFFIX_REGEX, "")
            .trim()
    }

    /**
     * Extracts primary artist + featured collaborators from both `artist` and title annotations
     * such as `(cùng với Robber)` or `ft. YoungPuppy`.
     */
    fun extractAllArtists(artist: String?, title: String? = ""): List<ArtistCredit> {
        val results = ArrayList<ArtistCredit>()
        val seen = HashSet<String>()
        fun push(raw: String, weight: Double) {
            val clean = raw
                .replace(TOPIC_SUFFIX_REGEX, "")
                .replace(COPYRIGHT_SUFFIX_REGEX, "")
                .replace(CHANNEL_NOISE_REGEX, "")
                .trim()
            val norm = MULTI_SPACE_REGEX.replace(NON_ALNUM_REGEX.replace(stripDiacritics(clean), " "), " ").trim()
            if (norm.length < 2 || norm == "auralis" || norm == "various artists" || norm == "youtube") return
            if (seen.add(norm)) {
                results.add(ArtistCredit(clean, norm, weight))
            }
        }

        val artistRaw = artist.orEmpty()
        if (artistRaw.isNotBlank()) {
            ARTIST_SPLIT_REGEX.split(artistRaw).forEachIndexed { idx, part ->
                push(part, if (idx == 0) 1.0 else 0.65)
            }
        }

        val titleRaw = title.orEmpty()
        if (titleRaw.isNotBlank()) {
            PAREN_FEAT_REGEX.findAll(titleRaw).forEach { match ->
                val inner = match.groupValues.getOrNull(1).orEmpty()
                ARTIST_SPLIT_REGEX.split(inner).forEach { part -> push(part, 0.75) }
            }
            INLINE_FEAT_REGEX.find(titleRaw)?.groupValues?.getOrNull(1)?.let { inner ->
                ARTIST_SPLIT_REGEX.split(inner).forEach { part -> push(part, 0.70) }
            }
        }
        return results
    }

    /**
     * Extracts normalized base title stripped of `(cùng với ...)`, `[Performance]`, `| Rap Việt 2024`,
     * and TV clip subtitle tails ("1TINHYEU - Robber rủ..." -> "1tinhyeu").
     */
    fun extractNormalizedBaseTitle(title: String?): String {
        var raw = title?.trim().orEmpty()
        if (raw.isBlank()) return ""
        raw = PIPE_TAIL_REGEX.replace(
            PAREN_BRACKETS_REGEX.replace(
                SQUARE_BRACKETS_REGEX.replace(raw, " "),
                " "
            ),
            " "
        )
        val dashSplit = DASH_SPLIT_REGEX.split(raw)
        if (dashSplit.size >= 2 && dashSplit[0].trim().length >= 3 && dashSplit.drop(1).joinToString(" ").length >= 12) {
            raw = dashSplit[0]
        }
        return MULTI_SPACE_REGEX.replace(NON_ALNUM_REGEX.replace(stripDiacritics(raw), " "), " ").trim()
    }

    fun normalizeTrackKey(track: Track?): String {
        if (track == null) return ""
        val cleanTitle = extractNormalizedBaseTitle(track.title)
        val primaryArtist = MULTI_SPACE_REGEX.replace(
            NON_ALNUM_REGEX.replace(stripDiacritics(extractPrimaryArtist(track.artist)), " "),
            " "
        ).trim()
        return "$cleanTitle|$primaryArtist"
    }

    fun isUnwantedRadioVariant(candidate: Track, seedTrack: Track?): Boolean {
        if (candidate.title.isBlank()) return true
        val candText = stripDiacritics("${candidate.title} ${candidate.artist}")
        val seedText = stripDiacritics("${seedTrack?.title.orEmpty()} ${seedTrack?.artist.orEmpty()}")
        return UNWANTED_VARIANT_REGEXES.any { re ->
            re.containsMatchIn(candText) && !re.containsMatchIn(seedText)
        }
    }

    fun isBloatedRadioDuration(candidate: Track, seedTrack: Track?): Boolean {
        val dur = candidate.durationMs
        if (dur <= 0L) return false
        if (dur < 45_000L) return true
        val seedDur = seedTrack?.durationMs ?: 0L
        val maxAllowed = if (seedDur > 7L * 60_000L) max(12L * 60_000L, (seedDur * 1.4).toLong()) else 510_000L
        return dur > maxAllowed
    }

    fun shouldCountCompletedListen(
        accumulatedMs: Long,
        durationMs: Long,
        reachedNaturalEnd: Boolean
    ): Boolean {
        val acc = accumulatedMs.coerceAtLeast(0L)
        val dur = durationMs.coerceAtLeast(0L)
        if (dur < 20_000L) {
            return acc >= 90_000L
        }
        val thresholdMs = min((dur * 0.75).toLong(), 180_000L)
        if (acc >= thresholdMs) return true
        if (reachedNaturalEnd && acc >= (dur * 0.65).toLong()) return true
        return false
    }

    fun isQuickSkip(
        accumulatedMs: Long,
        durationMs: Long,
        reachedNaturalEnd: Boolean
    ): Boolean {
        if (reachedNaturalEnd) return false
        val acc = accumulatedMs.coerceAtLeast(0L)
        val dur = durationMs.coerceAtLeast(0L)
        if (acc < 1_000L || acc >= 25_000L) return false
        if (dur > 0L && acc >= (dur * 0.25).toLong()) return false
        return true
    }

    /**
     * Builds a recency-decayed personal Taste Vector across completed listens, favorites,
     * recent session history, and quick-skip negative feedback.
     */
    fun buildUserTasteVector(
        frequentTracks: List<Track> = emptyList(),
        favorites: List<Track> = emptyList(),
        history: List<Track> = emptyList(),
        heavilySkippedIds: Set<String> = emptySet(),
        nowMs: Long = System.currentTimeMillis()
    ): UserTasteVector {
        val artistWeights = LinkedHashMap<String, Double>()
        val artistDisplay = LinkedHashMap<String, String>()
        val artistSkipCounts = HashMap<String, Int>()
        val artistCompCounts = HashMap<String, Int>()
        val trackWeights = HashMap<String, Double>()
        val baseTitleWeights = HashMap<String, Double>()
        val skippedSet = HashSet<String>(heavilySkippedIds)
        val knownTrackIds = HashSet<String>()
        val knownBaseTitles = HashSet<String>()

        var viTracks = 0
        var totalSignalTracks = 0

        fun observeLang(t: Track) {
            if (t.title.isBlank()) return
            totalSignalTracks++
            if (VIETNAMESE_CHAR_REGEX.containsMatchIn("${t.title} ${t.artist} ${t.album}")) {
                viTracks++
            }
        }

        fun addArtistScore(t: Track, delta: Double) {
            for (a in extractAllArtists(t.artist, t.title)) {
                artistWeights[a.norm] = (artistWeights[a.norm] ?: 0.0) + delta * a.weight
                artistDisplay.putIfAbsent(a.norm, a.name)
            }
        }

        fun addBaseTitleScore(t: Track, delta: Double) {
            val bt = extractNormalizedBaseTitle(t.title)
            if (bt.length >= 3) {
                baseTitleWeights[bt] = (baseTitleWeights[bt] ?: 0.0) + delta
            }
        }

        // Deduplicated view of stats-bearing tracks across frequent + history
        val statsById = LinkedHashMap<String, Track>()
        for (t in frequentTracks) statsById[t.id] = t
        for (t in history) statsById.putIfAbsent(t.id, t)

        for (t in statsById.values) {
            val completed = t.playCount.coerceAtLeast(0)
            val skips = t.quickSkipCount.coerceAtLeast(0)
            val listenMin = min(12.0, t.totalListenMs.coerceAtLeast(0L) / 180_000.0)
            val lastTs = t.lastPlayedAt.takeIf { it > 0L } ?: nowMs
            val ageDays = (nowMs - lastTs).coerceAtLeast(0L) / 86_400_000.0
            val decay = 0.5.pow(ageDays / 21.0)

            knownTrackIds.add(t.id)
            val bt = extractNormalizedBaseTitle(t.title)
            if (bt.isNotBlank()) knownBaseTitles.add(bt)

            if (skips >= 2 && completed == 0) skippedSet.add(t.id)
            for (a in extractAllArtists(t.artist, t.title)) {
                artistSkipCounts[a.norm] = (artistSkipCounts[a.norm] ?: 0) + skips
                artistCompCounts[a.norm] = (artistCompCounts[a.norm] ?: 0) + completed
            }

            if (completed >= 1) {
                observeLang(t)
                val v = (completed * 4.2 + listenMin - skips * 2.0) * (0.55 + 0.45 * decay)
                if (v > 0.0) {
                    trackWeights[t.id] = (trackWeights[t.id] ?: 0.0) + v
                    addBaseTitleScore(t, v)
                    addArtistScore(t, v)
                }
            } else if (skips >= 1) {
                val pen = -skips * 1.8
                trackWeights[t.id] = (trackWeights[t.id] ?: 0.0) + pen
                addArtistScore(t, pen * 0.65)
            }
        }

        for (fav in favorites) {
            if (fav.id in skippedSet) continue
            observeLang(fav)
            knownTrackIds.add(fav.id)
            val bt = extractNormalizedBaseTitle(fav.title)
            if (bt.isNotBlank()) knownBaseTitles.add(bt)
            trackWeights[fav.id] = (trackWeights[fav.id] ?: 0.0) + 4.0
            addBaseTitleScore(fav, 3.6)
            addArtistScore(fav, 3.5)
        }

        // Recent non-skipped session intent (mirrors YouTube Music live session context)
        history.take(14).forEachIndexed { idx, h ->
            if (h.id in skippedSet) return@forEachIndexed
            knownTrackIds.add(h.id)
            val bt = extractNormalizedBaseTitle(h.title)
            if (bt.isNotBlank()) knownBaseTitles.add(bt)
            if (h.quickSkipCount > 0 && h.playCount == 0) return@forEachIndexed
            observeLang(h)
            val sessionBoost = 1.6 / (1.0 + 0.25 * idx)
            trackWeights[h.id] = (trackWeights[h.id] ?: 0.0) + sessionBoost
            addBaseTitleScore(h, sessionBoost)
            addArtistScore(h, sessionBoost * 0.85)
        }

        val dislikedArtists = HashSet<String>()
        for ((aNorm, skips) in artistSkipCounts) {
            val comps = artistCompCounts[aNorm] ?: 0
            if (skips >= 3 && comps == 0 && (artistWeights[aNorm] ?: 0.0) < 0.0) {
                dislikedArtists.add(aNorm)
            }
        }

        return UserTasteVector(
            artistWeights = artistWeights,
            artistDisplay = artistDisplay,
            trackWeights = trackWeights,
            baseTitleWeights = baseTitleWeights,
            heavilySkippedIds = skippedSet,
            dislikedArtists = dislikedArtists,
            knownTrackIds = knownTrackIds,
            knownBaseTitles = knownBaseTitles,
            viPreference = if (totalSignalTracks > 0) viTracks.toDouble() / totalSignalTracks.toDouble() else 0.5,
            hasHistory = totalSignalTracks > 0
        )
    }

    /**
     * Computes normalized personal affinity in [-1.2, +1.85] for a candidate track.
     */
    fun scoreTrackPersonalAffinity(track: Track, taste: UserTasteVector?): Double {
        if (taste == null || !taste.hasHistory) return 0.0
        if (track.id in taste.heavilySkippedIds) return -1.1

        var score = 0.0
        val direct = taste.trackWeights[track.id] ?: 0.0
        val bt = extractNormalizedBaseTitle(track.title)
        val btWeight = if (bt.isNotBlank()) taste.baseTitleWeights[bt] ?: 0.0 else 0.0

        val songSignal = max(direct, btWeight * 0.92)
        if (songSignal > 0.0) {
            score += min(1.55, 0.72 + ln(1.0 + songSignal) * 0.42)
        } else if (direct < 0.0) {
            score += max(-0.9, direct * 0.35)
        }

        var bestArtistSignal = 0.0
        var worstArtistSignal = 0.0
        for (a in extractAllArtists(track.artist, track.title)) {
            val w = (taste.artistWeights[a.norm] ?: 0.0) * a.weight
            if (w > bestArtistSignal) bestArtistSignal = w
            if (w < worstArtistSignal) worstArtistSignal = w
        }
        if (bestArtistSignal > 0.0) {
            score += min(0.95, 0.30 + ln(1.0 + bestArtistSignal) * 0.28)
        } else if (worstArtistSignal < 0.0) {
            score += max(-0.85, worstArtistSignal * 0.25)
        }

        return score.coerceIn(-1.2, 1.85)
    }

    /**
     * Maximal Marginal Relevance (MMR) artist-spacing selector:
     * Prevents consecutive songs by the same primary artist and caps repetition per batch.
     */
    fun selectWithArtistDiversity(
        scoredItems: List<Pair<Track, Double>>,
        seedArtistNorm: String = "",
        limit: Int = 16,
        maxPerArtist: Int = 2
    ): List<Track> {
        val pool = scoredItems.toMutableList()
        val selected = ArrayList<Track>(limit)
        val artistCount = HashMap<String, Int>()

        while (selected.size < limit && pool.isNotEmpty()) {
            var bestIdx = 0
            var bestMarginal = Double.NEGATIVE_INFINITY
            val prev1Artist = if (selected.isNotEmpty()) {
                stripDiacritics(extractPrimaryArtist(selected.last().artist))
            } else seedArtistNorm
            val prev2Artist = if (selected.size > 1) {
                stripDiacritics(extractPrimaryArtist(selected[selected.size - 2].artist))
            } else ""

            for (i in pool.indices) {
                val (track, rawScore) = pool[i]
                val aNorm = stripDiacritics(extractPrimaryArtist(track.artist))
                var penalty = 0.0
                if (aNorm.isNotBlank()) {
                    val count = artistCount[aNorm] ?: 0
                    if (aNorm == prev1Artist) penalty += 1.85
                    else if (aNorm == prev2Artist) penalty += 0.75
                    if (count >= maxPerArtist) penalty += 1.65 * (count - maxPerArtist + 1)
                }
                val marginal = rawScore - penalty
                if (marginal > bestMarginal) {
                    bestMarginal = marginal
                    bestIdx = i
                }
            }

            val chosen = pool.removeAt(bestIdx).first
            selected.add(chosen)
            val chosenArtist = stripDiacritics(extractPrimaryArtist(chosen.artist))
            if (chosenArtist.isNotBlank()) {
                artistCount[chosenArtist] = (artistCount[chosenArtist] ?: 0) + 1
            }
        }
        return selected
    }

    fun rankFrequentlyCompleted(
        candidates: List<Track>,
        excludeIds: Set<String> = emptySet(),
        limit: Int = 10,
        nowMs: Long = System.currentTimeMillis()
    ): List<Track> {
        return candidates.asSequence()
            .filter { it.id !in excludeIds && it.playCount >= 1 }
            .mapNotNull { t ->
                val listenFactor = min(12.0, t.totalListenMs.coerceAtLeast(0L) / 180_000.0)
                val ageDays = ((nowMs - t.lastPlayedAt).coerceAtLeast(0L)) / 86_400_000.0
                val recencyBoost = 1.0 / (1.0 + ageDays * 0.08)
                val score = (t.playCount * 4.5 + listenFactor - t.quickSkipCount * 2.5) * (0.75 + 0.25 * recencyBoost)
                if (score <= 0.0) null else (t to score)
            }
            .sortedWith(compareByDescending<Pair<Track, Double>> { it.second }.thenByDescending { it.first.playCount })
            .take(limit)
            .map { it.first }
            .toList()
    }

    /**
     * Two-Stage Dual-Graph Up-Next Queue Builder (RDAMVM AutoMix + MPTRt_ Related tab + MMR Diversity).
     */
    fun buildSmartUpNextQueue(
        seedTrack: Track,
        relatedTracks: List<Track>,
        frequentTracks: List<Track>,
        existingIds: Set<String> = emptySet(),
        recentIds: List<String> = emptyList(),
        heavilySkippedIds: Set<String> = emptySet(),
        limit: Int = 16,
        nowMs: Long = System.currentTimeMillis(),
        relatedTabTracks: List<Track> = emptyList(),
        favorites: List<Track> = emptyList(),
        history: List<Track> = emptyList(),
        mode: RadioTunerMode = RadioTunerMode.BALANCED
    ): List<Track> {
        val taste = buildUserTasteVector(
            frequentTracks = frequentTracks,
            favorites = favorites,
            history = history,
            heavilySkippedIds = heavilySkippedIds,
            nowMs = nowMs
        )
        val blockedIds = HashSet<String>(existingIds).apply { add(seedTrack.id) }
        val seedKey = normalizeTrackKey(seedTrack)
        val seedBaseTitle = extractNormalizedBaseTitle(seedTrack.title)
        val seedArtistNorm = stripDiacritics(extractPrimaryArtist(seedTrack.artist))

        val recentWeight = HashMap<String, Double>()
        recentIds.take(8).forEachIndexed { idx, rid ->
            recentWeight[rid] = if (idx < 3) 2.0 else 0.85
        }

        data class GraphCand(var track: Track, var automixRank: Int, var relatedRank: Int)
        val candMap = LinkedHashMap<String, GraphCand>()
        val seenKeys = HashMap<String, String>()

        fun absorb(t: Track, isRelatedTab: Boolean, rank: Int) {
            if (t.id in blockedIds || t.id in taste.heavilySkippedIds) return
            if (isUnwantedRadioVariant(t, seedTrack)) return
            if (isBloatedRadioDuration(t, seedTrack)) return
            val primaryNorm = stripDiacritics(extractPrimaryArtist(t.artist))
            if (primaryNorm.isNotBlank() && primaryNorm in taste.dislikedArtists) return

            val key = normalizeTrackKey(t)
            val bt = extractNormalizedBaseTitle(t.title)
            if ((key.isNotBlank() && key == seedKey) || (bt.length >= 4 && bt == seedBaseTitle)) return

            val canonicalId = (if (key.isNotBlank()) seenKeys[key] else null) ?: t.id
            val prev = candMap[canonicalId]
            if (prev == null) {
                if (key.isNotBlank()) seenKeys[key] = t.id
                candMap[t.id] = GraphCand(
                    track = t,
                    automixRank = if (!isRelatedTab) rank else Int.MAX_VALUE,
                    relatedRank = if (isRelatedTab) rank else Int.MAX_VALUE
                )
            } else {
                if (prev.track.musicVideoType != "MUSIC_VIDEO_TYPE_ATV" && t.musicVideoType == "MUSIC_VIDEO_TYPE_ATV") {
                    prev.track = t
                }
                if (!isRelatedTab) prev.automixRank = min(prev.automixRank, rank)
                else prev.relatedRank = min(prev.relatedRank, rank)
            }
        }

        relatedTracks.forEachIndexed { i, t -> absorb(t, false, i) }
        relatedTabTracks.forEachIndexed { i, t -> absorb(t, true, i) }

        val scoredGraph = ArrayList<Pair<Track, Double>>(candMap.size)
        for (entry in candMap.values) {
            val t = entry.track
            val inAutomix = entry.automixRank < Int.MAX_VALUE
            val inRelated = entry.relatedRank < Int.MAX_VALUE
            val bt = extractNormalizedBaseTitle(t.title)
            val isKnown = t.id in taste.knownTrackIds || (bt.isNotBlank() && bt in taste.knownBaseTitles)

            if (mode == RadioTunerMode.DISCOVER && isKnown) continue

            var score = 0.0
            if (inAutomix) score += 1.40 / (1.0 + 0.14 * entry.automixRank)
            if (inRelated) score += 1.15 / (1.0 + 0.16 * entry.relatedRank)
            if (inAutomix && inRelated) score += 0.65 // Dual-Graph Consensus!

            when (t.musicVideoType.uppercase(Locale.ROOT)) {
                "MUSIC_VIDEO_TYPE_ATV" -> score += 0.40
                "MUSIC_VIDEO_TYPE_OMV" -> score += 0.10
                "MUSIC_VIDEO_TYPE_UGC" -> score -= 0.30
            }

            var artistBoost = 0.0
            for (a in extractAllArtists(t.artist, t.title)) {
                val w = (taste.artistWeights[a.norm] ?: 0.0) * a.weight
                if (w > artistBoost) artistBoost = w
            }
            if (artistBoost > 0.0) {
                score += min(0.80, ln(1.0 + artistBoost) * 0.24)
            }

            when (mode) {
                RadioTunerMode.DISCOVER -> score += 0.75
                RadioTunerMode.FAMILIAR -> if (isKnown) score += 0.65
                RadioTunerMode.BALANCED -> if (!isKnown) score += 0.18
                RadioTunerMode.POPULAR -> Unit
            }

            val fatigue = recentWeight[t.id] ?: 0.0
            if (fatigue > 0.0) score -= fatigue

            scoredGraph.add(t to score)
        }

        val diverseGraph = selectWithArtistDiversity(
            scoredItems = scoredGraph,
            seedArtistNorm = seedArtistNorm,
            limit = limit + 4,
            maxPerArtist = 2
        )

        if (mode == RadioTunerMode.DISCOVER) {
            return diverseGraph.take(limit)
        }

        val frequentExclude = HashSet<String>(blockedIds).apply { addAll(recentIds.take(3)) }
        val graphKeySet = diverseGraph.mapNotNull { normalizeTrackKey(it).takeIf { k -> k.isNotBlank() } }.toSet()
        val topFrequent = rankFrequentlyCompleted(
            candidates = frequentTracks,
            excludeIds = frequentExclude,
            limit = 10,
            nowMs = nowMs
        ).filter { t ->
            val k = normalizeTrackKey(t)
            k.isBlank() || k !in graphKeySet
        }

        val graphStride = if (mode == RadioTunerMode.FAMILIAR) 1 else 2
        val maxFavs = if (mode == RadioTunerMode.FAMILIAR) min(8, (limit + 1) / 2) else 5

        val result = ArrayList<Track>(limit)
        val addedIds = HashSet<String>(blockedIds)
        val addedKeys = HashSet<String>().apply { if (seedKey.isNotBlank()) add(seedKey) }

        fun tryAdd(t: Track): Boolean {
            if (t.id in addedIds) return false
            val k = normalizeTrackKey(t)
            if (k.isNotBlank() && k in addedKeys) return false
            addedIds.add(t.id)
            if (k.isNotBlank()) addedKeys.add(k)
            result.add(t)
            return true
        }

        var rIdx = 0
        var fIdx = 0
        var favAdded = 0
        while (result.size < limit && (rIdx < diverseGraph.size || fIdx < topFrequent.size)) {
            var addedRelated = 0
            while (addedRelated < graphStride && result.size < limit && rIdx < diverseGraph.size) {
                if (tryAdd(diverseGraph[rIdx++])) addedRelated++
            }
            if (result.size < limit && fIdx < topFrequent.size && favAdded < maxFavs) {
                if (tryAdd(topFrequent[fIdx++])) favAdded++
            }
            if (rIdx >= diverseGraph.size && fIdx < topFrequent.size) {
                tryAdd(topFrequent[fIdx++])
            }
        }

        return result.take(limit)
    }

    fun formatReleaseDateLabel(isoDate: String?): String {
        val match = ISO_DATE_REGEX.find(isoDate?.trim().orEmpty()) ?: return ""
        return "Mới • ${match.groupValues[3]}/${match.groupValues[2]}/${match.groupValues[1]}"
    }

    fun selectTasteSeeds(
        frequentTracks: List<Track>,
        favorites: List<Track>,
        history: List<Track>,
        heavilySkippedIds: Set<String> = emptySet(),
        maxSeeds: Int = 4,
        nowMs: Long = System.currentTimeMillis()
    ): TasteProfile {
        val taste = buildUserTasteVector(
            frequentTracks = frequentTracks,
            favorites = favorites,
            history = history,
            heavilySkippedIds = heavilySkippedIds,
            nowMs = nowMs
        )
        val effectiveSkipped = taste.heavilySkippedIds

        fun isPlayableYt(t: Track): Boolean =
            t.id.length == 11 && t.source != TrackSource.LOCAL && t.id !in effectiveSkipped

        val rankedFrequent = rankFrequentlyCompleted(
            candidates = frequentTracks,
            excludeIds = effectiveSkipped,
            limit = 18,
            nowMs = nowMs
        ).filter(::isPlayableYt)
        val cleanFavorites = favorites.filter(::isPlayableYt)

        val artistBestSeed = LinkedHashMap<String, Pair<String, Track>>()
        for (t in rankedFrequent + cleanFavorites) {
            val primary = extractPrimaryArtist(t.artist)
            val norm = stripDiacritics(primary)
            if (norm.isNotBlank() && norm !in artistBestSeed) {
                artistBestSeed[norm] = primary to t
            }
        }
        var topArtist: TasteArtistSeed? = null
        for ((norm, pair) in artistBestSeed) {
            val sc = taste.artistWeights[norm] ?: 0.0
            if (sc > 0.0 && (topArtist == null || sc > topArtist.score)) {
                topArtist = TasteArtistSeed(name = pair.first, seed = pair.second, score = sc)
            }
        }

        val seeds = ArrayList<Track>(maxSeeds)
        val usedIds = HashSet<String>()
        val usedArtists = HashSet<String>()
        fun tryPick(list: List<Track>, requireDistinctArtist: Boolean) {
            for (t in list) {
                if (seeds.size >= maxSeeds) break
                if (!isPlayableYt(t) || t.id in usedIds) continue
                val aNorm = stripDiacritics(extractPrimaryArtist(t.artist))
                if (requireDistinctArtist && aNorm.isNotBlank() && aNorm in usedArtists) continue
                usedIds.add(t.id)
                if (aNorm.isNotBlank()) usedArtists.add(aNorm)
                seeds.add(t)
            }
        }

        tryPick(rankedFrequent, true)
        tryPick(cleanFavorites, true)
        if (seeds.size < maxSeeds) {
            tryPick(rankedFrequent, false)
            tryPick(cleanFavorites, false)
        }
        if (seeds.isEmpty()) {
            val cleanHist = history.filter { isPlayableYt(it) && it.quickSkipCount == 0 }
            tryPick(cleanHist, true)
        }

        return TasteProfile(
            seeds = seeds,
            topArtist = topArtist,
            frequentTracks = rankedFrequent,
            cleanFavorites = cleanFavorites,
            heavilySkippedIds = effectiveSkipped,
            tasteVector = taste
        )
    }

    /**
     * Multi-Seed Collaborative Home Shelf Builder (1:1 parity with Auralis Desktop):
     *  1) `Dành riêng cho bạn` (multi-seed RDAMVM + MPTRt_ intersection + MMR diversity)
     *  2) `Tương tự <Top Artist>`
     *  3) `Khám phá mới hợp gu` (100% unheard Discover Mix)
     *  4) `Nhạc mới phát hành` (taste-boosted live market drops)
     *  5) General market trends / explore shelves below.
     */
    fun buildPersonalizedHomeShelves(
        seeds: List<Track>,
        topArtist: TasteArtistSeed?,
        radioBySeedId: Map<String, List<Track>>,
        frequentTracks: List<Track>,
        favorites: List<Track>,
        newReleaseTracks: List<Track>,
        generalHomeSections: List<HomeSection>,
        heavilySkippedIds: Set<String> = emptySet(),
        relatedBySeedId: Map<String, List<Track>> = emptyMap(),
        history: List<Track> = emptyList(),
        tasteVector: UserTasteVector? = null
    ): List<HomeSection> {
        val taste = tasteVector ?: buildUserTasteVector(
            frequentTracks = frequentTracks,
            favorites = favorites,
            history = history,
            heavilySkippedIds = heavilySkippedIds
        )
        val effectiveSkipped = heavilySkippedIds + taste.heavilySkippedIds
        val shelves = ArrayList<HomeSection>()
        val highlightedIds = HashSet<String>()
        val highlightedKeys = HashSet<String>()

        fun registerShown(t: Track): Boolean {
            if (t.id in highlightedIds) return false
            val k = normalizeTrackKey(t)
            if (k.isNotBlank() && k in highlightedKeys) return false
            highlightedIds.add(t.id)
            if (k.isNotBlank()) highlightedKeys.add(k)
            return true
        }

        data class CandAgg(var track: Track, var score: Double, val seedHits: HashSet<String>, var inRelated: Boolean)
        val candAgg = LinkedHashMap<String, CandAgg>()
        val keyToId = HashMap<String, String>()

        fun feedBucket(seed: Track, list: List<Track>, isRelatedTab: Boolean) {
            list.forEachIndexed { idx, cand ->
                if (cand.id in effectiveSkipped) return@forEachIndexed
                if (isUnwantedRadioVariant(cand, seed) || isBloatedRadioDuration(cand, seed)) return@forEachIndexed
                val pNorm = stripDiacritics(extractPrimaryArtist(cand.artist))
                if (pNorm.isNotBlank() && pNorm in taste.dislikedArtists) return@forEachIndexed

                val k = normalizeTrackKey(cand)
                val cid = (if (k.isNotBlank()) keyToId[k] else null) ?: cand.id
                val posScore = (if (isRelatedTab) 1.15 else 1.35) / (1.0 + 0.16 * idx)
                val existing = candAgg[cid]
                if (existing == null) {
                    if (k.isNotBlank()) keyToId[k] = cand.id
                    candAgg[cand.id] = CandAgg(cand, posScore, hashSetOf(seed.id), isRelatedTab)
                } else {
                    if (existing.track.musicVideoType != "MUSIC_VIDEO_TYPE_ATV" && cand.musicVideoType == "MUSIC_VIDEO_TYPE_ATV") {
                        existing.track = cand
                    }
                    existing.score += posScore * 0.65
                    existing.seedHits.add(seed.id)
                    if (isRelatedTab) existing.inRelated = true
                }
            }
        }

        for (seed in seeds) {
            feedBucket(seed, radioBySeedId[seed.id].orEmpty(), false)
            feedBucket(seed, relatedBySeedId[seed.id].orEmpty(), true)
        }

        val scoredPool = ArrayList<Pair<Track, Double>>(candAgg.size)
        for (rec in candAgg.values) {
            val t = rec.track
            var total = rec.score
            if (rec.seedHits.size >= 2) total += 1.15 * (rec.seedHits.size - 1)
            if (rec.inRelated) total += 0.30
            if (t.musicVideoType == "MUSIC_VIDEO_TYPE_ATV") total += 0.35
            else if (t.musicVideoType == "MUSIC_VIDEO_TYPE_UGC") total -= 0.25

            var bestArtist = 0.0
            for (a in extractAllArtists(t.artist, t.title)) {
                val w = (taste.artistWeights[a.norm] ?: 0.0) * a.weight
                if (w > bestArtist) bestArtist = w
            }
            if (bestArtist > 0.0) total += min(0.75, ln(1.0 + bestArtist) * 0.22)
            scoredPool.add(t to total)
        }

        val diverseRadio = selectWithArtistDiversity(scoredPool, limit = 36, maxPerArtist = 2)

        val personalPool = ArrayList<Track>()
        val pSeen = HashSet<String>()
        for (t in frequentTracks + favorites) {
            if (t.id !in effectiveSkipped && pSeen.add(t.id)) {
                personalPool.add(t)
            }
        }

        // 1. "Dành riêng cho bạn"
        if (diverseRadio.size >= 3 || personalPool.size >= 3) {
            val forYou = ArrayList<Track>(12)
            var rIdx = 0
            var pIdx = 0
            while (forYou.size < 12 && (rIdx < diverseRadio.size || pIdx < personalPool.size)) {
                var tookRadio = 0
                while (tookRadio < 2 && forYou.size < 12 && rIdx < diverseRadio.size) {
                    val cand = diverseRadio[rIdx++]
                    if (registerShown(cand)) {
                        forYou.add(cand)
                        tookRadio++
                    }
                }
                if (forYou.size < 12 && pIdx < personalPool.size && pIdx < 4) {
                    val fav = personalPool[pIdx++]
                    if (registerShown(fav)) forYou.add(fav)
                }
                if (rIdx >= diverseRadio.size && pIdx < personalPool.size) {
                    val fav = personalPool[pIdx++]
                    if (registerShown(fav)) forYou.add(fav)
                }
            }
            if (forYou.size >= 3) {
                shelves.add(
                    HomeSection(
                        id = "for_you",
                        title = "Dành riêng cho bạn",
                        subtitle = "Giao điểm gu nghe trọn & bài đã thích",
                        tracks = forYou
                    )
                )
            }
        }

        // 2. "Tương tự <Top Artist>"
        if (topArtist != null) {
            val rawArtistPool = radioBySeedId[topArtist.seed.id].orEmpty() + relatedBySeedId[topArtist.seed.id].orEmpty()
            val scoredArtist = ArrayList<Pair<Track, Double>>()
            val seenA = HashSet<String>()
            rawArtistPool.forEachIndexed { idx, cand ->
                if (cand.id in effectiveSkipped || !seenA.add(cand.id)) return@forEachIndexed
                if (isUnwantedRadioVariant(cand, topArtist.seed) || isBloatedRadioDuration(cand, topArtist.seed)) return@forEachIndexed
                if (cand.id in highlightedIds) return@forEachIndexed
                val k = normalizeTrackKey(cand)
                if (k.isNotBlank() && k in highlightedKeys) return@forEachIndexed
                val bonus = if (cand.musicVideoType == "MUSIC_VIDEO_TYPE_ATV") 0.35 else 0.0
                scoredArtist.add(cand to (1.5 / (1.0 + 0.14 * idx) + bonus))
            }
            val similarTracks = selectWithArtistDiversity(
                scoredItems = scoredArtist,
                seedArtistNorm = stripDiacritics(topArtist.name),
                limit = 12,
                maxPerArtist = 4
            ).filter(::registerShown)
            if (similarTracks.size >= 4) {
                shelves.add(
                    HomeSection(
                        id = "similar_artist",
                        title = "Tương tự ${topArtist.name}",
                        subtitle = "Cùng sắc thái với ${topArtist.seed.title}",
                        tracks = similarTracks
                    )
                )
            }
        }

        // 3. "Khám phá mới hợp gu" (Discover Mix — 100% unheard tracks!)
        if (scoredPool.size >= 4 && taste.knownTrackIds.isNotEmpty()) {
            val unheardScored = scoredPool.filter { (t, _) ->
                if (t.id in highlightedIds) return@filter false
                val k = normalizeTrackKey(t)
                if (k.isNotBlank() && k in highlightedKeys) return@filter false
                val bt = extractNormalizedBaseTitle(t.title)
                t.id !in taste.knownTrackIds && (bt.isBlank() || bt !in taste.knownBaseTitles)
            }
            val discoverPicks = selectWithArtistDiversity(unheardScored, limit = 12, maxPerArtist = 2)
                .filter(::registerShown)
            if (discoverPicks.size >= 4) {
                shelves.add(
                    HomeSection(
                        id = "discover_mix",
                        title = "Khám phá mới hợp gu",
                        subtitle = "Bài hát mới bạn chưa nghe nhưng hợp gu",
                        tracks = discoverPicks
                    )
                )
            }
        }

        // 4. "Nhạc mới phát hành" (gently taste-boosted)
        val cleanNewScored = ArrayList<Pair<Track, Double>>()
        val nrSeenIds = HashSet<String>()
        val nrSeenKeys = HashSet<String>()
        newReleaseTracks.forEachIndexed { idx, t ->
            if (t.id in effectiveSkipped || t.id in nrSeenIds) return@forEachIndexed
            val k = normalizeTrackKey(t)
            if (k.isNotBlank() && k in nrSeenKeys) return@forEachIndexed
            nrSeenIds.add(t.id)
            if (k.isNotBlank()) nrSeenKeys.add(k)
            val baseScore = 1.6 / (1.0 + 0.12 * idx)
            val tasteBoost = max(0.0, scoreTrackPersonalAffinity(t, taste)) * 0.55
            cleanNewScored.add(t to (baseScore + tasteBoost))
        }
        val cleanNewReleases = cleanNewScored.sortedByDescending { it.second }.take(14).map { it.first }
        if (cleanNewReleases.size >= 3) {
            shelves.add(
                HomeSection(
                    id = "new_releases",
                    title = "Nhạc mới phát hành",
                    subtitle = "Phát hành mới nhất • Theo dõi thị trường nhạc",
                    tracks = cleanNewReleases
                )
            )
        }

        // 5. General market shelves pushed underneath
        val existingTitles = shelves.map { it.title.lowercase(Locale.ROOT) }.toMutableSet()
        for (sec in generalHomeSections) {
            if (shelves.size >= 8) break
            if (sec.tracks.size < 3) continue
            val titleKey = sec.title.lowercase(Locale.ROOT)
            if (existingTitles.add(titleKey)) {
                shelves.add(sec)
            }
        }

        return shelves
    }

    fun selectHeroTracks(
        sections: List<HomeSection>,
        isNewReleasesMode: Boolean = false,
        limit: Int = 5
    ): List<Track> {
        val result = ArrayList<Track>(limit)
        val seen = HashSet<String>()
        fun push(t: Track): Boolean {
            if (result.size >= limit || !seen.add(t.id)) return false
            result.add(t)
            return true
        }

        if (isNewReleasesMode) {
            for (sec in sections) {
                for (t in sec.tracks) push(t)
            }
            return result
        }

        val forYou = sections.firstOrNull { it.id == "for_you" }
        val newRel = sections.firstOrNull { it.id == "new_releases" }

        if (forYou != null && forYou.tracks.isNotEmpty()) {
            val tasteQuota = (limit - if (!newRel?.tracks.isNullOrEmpty()) 1 else 0).coerceAtLeast(1)
            for (t in forYou.tracks) {
                if (result.size >= tasteQuota) break
                push(t)
            }
            newRel?.tracks?.forEach { push(it) }
        } else if (newRel != null && newRel.tracks.isNotEmpty()) {
            newRel.tracks.take(min(3, limit)).forEach { push(it) }
        }

        for (sec in sections) {
            for (t in sec.tracks) {
                if (result.size >= limit) break
                push(t)
            }
        }
        return result
    }
}
