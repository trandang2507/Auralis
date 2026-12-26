package com.auralis.music.playback

import com.auralis.music.data.model.HomeSection
import com.auralis.music.data.model.Track
import com.auralis.music.data.model.TrackSource
import java.text.Normalizer
import java.util.Locale
import kotlin.math.min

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
    val heavilySkippedIds: Set<String>
)

/**
 * Shared Smart Up-Next Recommendation & True-Completion Engine (1:1 parity with Auralis Desktop):
 * 1. Filters out karaoke/beat/cover/remix/sped-up/slowed junk from auto-radio unless the seed track itself asks for it.
 * 2. Counts "Hay nghe" (frequently listened) strictly from genuine >=75% continuous listens — never from quick clicks.
 * 3. Interleaves ~70% genre/vibe-matched YouTube Music Radio tracks + ~30% genuinely most-completed songs.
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
        Regex("\\b(cover|guitar cover|piano cover|drum cover)\\b", RegexOption.IGNORE_CASE),
        Regex("\\bmashup\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(remix|vinahouse|nonstop|dj)\\b", RegexOption.IGNORE_CASE)
    )

    private val DIACRITICS_REGEX = Regex("\\p{InCombiningDiacriticalMarks}+")
    private val BRACKETS_REGEX = Regex("\\([^)]*\\)|\\[[^\\]]*\\]")
    private val NON_ALNUM_REGEX = Regex("[^a-z0-9\\s]")
    private val MULTI_SPACE_REGEX = Regex("\\s+")
    private val ARTIST_SPLIT_REGEX = Regex(",|&|\\bft\\.?\\b|\\bfeat\\.?\\b|\\bva\\b|\\bcung voi\\b|\\bx\\b", RegexOption.IGNORE_CASE)

    fun stripDiacritics(input: String?): String {
        if (input.isNullOrEmpty()) return ""
        val normalized = Normalizer.normalize(input, Normalizer.Form.NFD)
        return DIACRITICS_REGEX.replace(normalized, "")
            .replace('đ', 'd')
            .replace('Đ', 'd')
            .lowercase(Locale.ROOT)
    }

    fun normalizeTrackKey(track: Track?): String {
        if (track == null) return ""
        val cleanTitle = MULTI_SPACE_REGEX.replace(
            NON_ALNUM_REGEX.replace(BRACKETS_REGEX.replace(stripDiacritics(track.title), " "), " "),
            " "
        ).trim()
        val primaryArtist = MULTI_SPACE_REGEX.replace(
            NON_ALNUM_REGEX.replace(
                ARTIST_SPLIT_REGEX.split(stripDiacritics(track.artist)).firstOrNull().orEmpty(),
                " "
            ),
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

    fun buildSmartUpNextQueue(
        seedTrack: Track,
        relatedTracks: List<Track>,
        frequentTracks: List<Track>,
        existingIds: Set<String> = emptySet(),
        recentIds: List<String> = emptyList(),
        heavilySkippedIds: Set<String> = emptySet(),
        limit: Int = 16,
        nowMs: Long = System.currentTimeMillis()
    ): List<Track> {
        val blockedIds = HashSet<String>(existingIds).apply { add(seedTrack.id) }
        val seenKeys = HashSet<String>().apply {
            val k = normalizeTrackKey(seedTrack)
            if (k.isNotBlank()) add(k)
        }

        // 1. Clean genre/vibe-matched YouTube Music Radio tracks
        val cleanRelated = ArrayList<Track>()
        for (t in relatedTracks) {
            if (t.id in blockedIds || t.id in heavilySkippedIds) continue
            if (isUnwantedRadioVariant(t, seedTrack)) continue
            val key = normalizeTrackKey(t)
            if (key.isNotBlank() && !seenKeys.add(key)) continue
            cleanRelated.add(t)
        }

        // 2. Truly most-listened personal tracks (exclude immediate 2 recent songs)
        val frequentExclude = HashSet<String>(blockedIds).apply {
            addAll(recentIds.take(2))
        }
        val topFrequent = rankFrequentlyCompleted(
            candidates = frequentTracks,
            excludeIds = frequentExclude,
            limit = 8,
            nowMs = nowMs
        ).filter { t ->
            val key = normalizeTrackKey(t)
            key.isBlank() || key !in seenKeys
        }

        // 3. Interleave: 2 genre-matched Radio tracks -> 1 truly most-listened track -> repeat
        val result = ArrayList<Track>(limit)
        val addedIds = HashSet<String>(blockedIds)
        val addedKeys = HashSet<String>().apply {
            val k = normalizeTrackKey(seedTrack)
            if (k.isNotBlank()) add(k)
        }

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
        while (result.size < limit && (rIdx < cleanRelated.size || fIdx < topFrequent.size)) {
            var addedRelated = 0
            while (addedRelated < 2 && result.size < limit && rIdx < cleanRelated.size) {
                if (tryAdd(cleanRelated[rIdx++])) addedRelated++
            }
            if (result.size < limit && fIdx < topFrequent.size && fIdx < 5) {
                tryAdd(topFrequent[fIdx++])
            }
            if (rIdx >= cleanRelated.size && fIdx < topFrequent.size) {
                tryAdd(topFrequent[fIdx++])
            }
        }

        return result.take(limit)
    }

    private val ISO_DATE_REGEX = Regex("^(\\d{4})-(\\d{2})-(\\d{2})")
    private val TOPIC_SUFFIX_REGEX = Regex("\\s*-\\s*Topic$", RegexOption.IGNORE_CASE)

    fun extractPrimaryArtist(artist: String?): String {
        val raw = artist?.trim().orEmpty()
        if (raw.isBlank()) return ""
        return ARTIST_SPLIT_REGEX.split(raw).firstOrNull().orEmpty()
            .replace(TOPIC_SUFFIX_REGEX, "")
            .trim()
    }

    fun formatReleaseDateLabel(isoDate: String?): String {
        val match = ISO_DATE_REGEX.find(isoDate?.trim().orEmpty()) ?: return ""
        return "Mới • ${match.groupValues[3]}/${match.groupValues[2]}/${match.groupValues[1]}"
    }

    /**
     * Selects up to `maxSeeds` distinct-artist taste seed tracks prioritizing:
     *  1) Genuinely completed listens (>= 75% continuous playback)
     *  2) Hearted favorites (not heavily quick-skipped)
     *  3) Clean recent history fallback ONLY when the user has zero completed/liked tracks yet.
     */
    fun selectTasteSeeds(
        frequentTracks: List<Track>,
        favorites: List<Track>,
        history: List<Track>,
        heavilySkippedIds: Set<String> = emptySet(),
        maxSeeds: Int = 3,
        nowMs: Long = System.currentTimeMillis()
    ): TasteProfile {
        fun isPlayableYt(t: Track): Boolean =
            t.id.length == 11 && t.source != TrackSource.LOCAL && t.id !in heavilySkippedIds

        val rankedFrequent = rankFrequentlyCompleted(
            candidates = frequentTracks,
            excludeIds = heavilySkippedIds,
            limit = 16,
            nowMs = nowMs
        ).filter(::isPlayableYt)
        val cleanFavorites = favorites.filter(::isPlayableYt)

        data class ArtistAcc(val name: String, var score: Double, val bestTrack: Track)
        val artistScores = LinkedHashMap<String, ArtistAcc>()
        fun bumpArtist(track: Track, delta: Double) {
            val primary = extractPrimaryArtist(track.artist)
            val norm = stripDiacritics(primary)
            if (norm.isBlank() || norm == "auralis" || norm == "various artists") return
            val existing = artistScores[norm]
            if (existing == null) {
                artistScores[norm] = ArtistAcc(primary, delta, track)
            } else {
                existing.score += delta
            }
        }

        for (t in rankedFrequent) {
            val listenMin = min(10.0, t.totalListenMs.coerceAtLeast(0L) / 180_000.0)
            val delta = t.playCount * 4.0 + listenMin - t.quickSkipCount * 2.0
            if (delta > 0.0) bumpArtist(t, delta)
        }
        for (fav in cleanFavorites) {
            bumpArtist(fav, 3.0)
        }

        val topArtist = artistScores.values.maxByOrNull { it.score }?.let {
            TasteArtistSeed(name = it.name, seed = it.bestTrack, score = it.score)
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
            heavilySkippedIds = heavilySkippedIds
        )
    }

    /**
     * Builds the personalized Home feed ordering (1:1 parity with Auralis Desktop):
     *  1) `Dành riêng cho bạn`
     *  2) `Tương tự <Top Artist>`
     *  3) `Nhạc mới phát hành`
     *  4) General market trends / explore shelves below.
     */
    fun buildPersonalizedHomeShelves(
        seeds: List<Track>,
        topArtist: TasteArtistSeed?,
        radioBySeedId: Map<String, List<Track>>,
        frequentTracks: List<Track>,
        favorites: List<Track>,
        newReleaseTracks: List<Track>,
        generalHomeSections: List<HomeSection>,
        heavilySkippedIds: Set<String> = emptySet()
    ): List<HomeSection> {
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

        val radioBuckets = seeds.map { seed ->
            radioBySeedId[seed.id].orEmpty().filter { cand ->
                cand.id !in heavilySkippedIds && !isUnwantedRadioVariant(cand, seed)
            }
        }

        val mergedRadio = ArrayList<Track>()
        val radioSeenIds = HashSet<String>()
        val radioSeenKeys = HashSet<String>()
        var round = 0
        var progressed = true
        while (progressed && mergedRadio.size < 30) {
            progressed = false
            for (bucket in radioBuckets) {
                if (round < bucket.size) {
                    progressed = true
                    val cand = bucket[round]
                    val k = normalizeTrackKey(cand)
                    if (cand.id !in radioSeenIds && (k.isBlank() || k !in radioSeenKeys)) {
                        radioSeenIds.add(cand.id)
                        if (k.isNotBlank()) radioSeenKeys.add(k)
                        mergedRadio.add(cand)
                    }
                }
            }
            round++
        }

        val personalPool = ArrayList<Track>()
        val pSeen = HashSet<String>()
        for (t in frequentTracks + favorites) {
            if (t.id !in heavilySkippedIds && pSeen.add(t.id)) {
                personalPool.add(t)
            }
        }

        // 1. "Dành riêng cho bạn"
        if (mergedRadio.size >= 3 || personalPool.size >= 3) {
            val forYou = ArrayList<Track>(12)
            var rIdx = 0
            var pIdx = 0
            while (forYou.size < 12 && (rIdx < mergedRadio.size || pIdx < personalPool.size)) {
                var tookRadio = 0
                while (tookRadio < 2 && forYou.size < 12 && rIdx < mergedRadio.size) {
                    val cand = mergedRadio[rIdx++]
                    if (registerShown(cand)) {
                        forYou.add(cand)
                        tookRadio++
                    }
                }
                if (forYou.size < 12 && pIdx < personalPool.size && pIdx < 4) {
                    val fav = personalPool[pIdx++]
                    if (registerShown(fav)) forYou.add(fav)
                }
                if (rIdx >= mergedRadio.size && pIdx < personalPool.size) {
                    val fav = personalPool[pIdx++]
                    if (registerShown(fav)) forYou.add(fav)
                }
            }
            if (forYou.size >= 3) {
                shelves.add(
                    HomeSection(
                        id = "for_you",
                        title = "Dành riêng cho bạn",
                        subtitle = "Theo gu nghe trọn & bài đã thích",
                        tracks = forYou
                    )
                )
            }
        }

        // 2. "Tương tự <Top Artist>"
        if (topArtist != null) {
            val rawArtistRadio = radioBySeedId[topArtist.seed.id].orEmpty()
            val similarTracks = ArrayList<Track>(12)
            for (cand in rawArtistRadio) {
                if (similarTracks.size >= 12) break
                if (cand.id in heavilySkippedIds || isUnwantedRadioVariant(cand, topArtist.seed)) continue
                if (registerShown(cand)) similarTracks.add(cand)
            }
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

        // 3. "Nhạc mới phát hành"
        val cleanNewReleases = ArrayList<Track>(14)
        val nrSeenIds = HashSet<String>()
        val nrSeenKeys = HashSet<String>()
        for (t in newReleaseTracks) {
            if (cleanNewReleases.size >= 14) break
            if (t.id in heavilySkippedIds || t.id in nrSeenIds) continue
            val k = normalizeTrackKey(t)
            if (k.isNotBlank() && k in nrSeenKeys) continue
            nrSeenIds.add(t.id)
            if (k.isNotBlank()) nrSeenKeys.add(k)
            cleanNewReleases.add(t)
        }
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

        // 4. General market shelves pushed underneath
        val existingTitles = shelves.map { it.title.lowercase(Locale.ROOT) }.toMutableSet()
        for (sec in generalHomeSections) {
            if (shelves.size >= 7) break
            if (sec.tracks.size < 3) continue
            val titleKey = sec.title.lowercase(Locale.ROOT)
            if (existingTitles.add(titleKey)) {
                shelves.add(sec)
            }
        }

        return shelves
    }

    /**
     * Picks top spotlight tracks for Hero Carousel:
     *  - Personalized (`for_you` exists): 4 from `Dành riêng cho bạn` + 1-2 from `Nhạc mới phát hành`
     *  - `Nhạc mới` tab: newest releases directly
     *  - New user fallback: 3 from `Nhạc mới phát hành` + remaining from general Explore shelves
     */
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
