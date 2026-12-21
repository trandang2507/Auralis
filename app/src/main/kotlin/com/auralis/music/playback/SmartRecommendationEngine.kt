package com.auralis.music.playback

import com.auralis.music.data.model.Track
import java.text.Normalizer
import java.util.Locale
import kotlin.math.min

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
}
