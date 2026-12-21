package com.auralis.music.data.remote

import java.util.concurrent.ConcurrentHashMap

/**
 * Adaptive client health tracker synthesized from TubeX's ClientHealthTracker and
 * Vivi/InnerTubeXPlayer's per-video client exclusion map.
 *
 * Remembers the fastest proven-healthy streaming client on the user's current network
 * (sticky client), cools down bot-rejected or probe-failed clients automatically,
 * and ensures retries for a specific track never repeat a client that already failed on it.
 */
class StreamClientHealthTracker(
    private val clockMs: () -> Long = System::currentTimeMillis
) {
    companion object {
        private const val BOT_COOLDOWN_MS = 5 * 60 * 1000L
        private const val PROBE_FAIL_COOLDOWN_MS = 60 * 1000L
        private const val VIDEO_FAIL_TTL_MS = 5 * 60 * 1000L
        private const val MAX_SCORE = 40
        private const val MIN_SCORE = -60
    }

    private data class VideoClientFailures(
        val clientKeys: Set<String>,
        val updatedAtMs: Long
    )

    private val scores = ConcurrentHashMap<String, Int>()
    private val cooldownUntilMs = ConcurrentHashMap<String, Long>()
    private val perVideoFailures = ConcurrentHashMap<String, VideoClientFailures>()
    @Volatile private var stickyClientKey: String? = null
    @Volatile private var lastSessionKey: String? = null

    fun syncSession(visitorData: String?) {
        val key = visitorData.orEmpty()
        if (key != lastSessionKey) {
            scores.clear()
            cooldownUntilMs.clear()
            stickyClientKey = null
            lastSessionKey = key
        }
    }

    fun <T> orderCandidates(
        candidates: List<T>,
        videoId: String,
        keyOf: (T) -> String
    ): List<T> {
        val now = clockMs()
        val videoExcluded = failedClientsForVideo(videoId, now)
        val eligible = candidates.filter { keyOf(it) !in videoExcluded }.ifEmpty { candidates }
        val healthy = eligible.filter { (cooldownUntilMs[keyOf(it)] ?: 0L) <= now }.ifEmpty { eligible }

        return healthy.withIndex().sortedWith(
            compareByDescending<IndexedValue<T>> { (_, item) ->
                val k = keyOf(item)
                if (k == stickyClientKey) Int.MAX_VALUE else (scores[k] ?: 0)
            }.thenBy { it.index }
        ).map { it.value }
    }

    fun isProvenHealthy(clientKey: String): Boolean {
        val now = clockMs()
        return (scores[clientKey] ?: 0) > 0 && (cooldownUntilMs[clientKey] ?: 0L) <= now
    }

    fun recordSuccess(clientKey: String) {
        stickyClientKey = clientKey
        cooldownUntilMs.remove(clientKey)
        scores[clientKey] = ((scores[clientKey] ?: 0) + 12).coerceAtMost(MAX_SCORE)
    }

    fun recordBotRejection(clientKey: String) {
        if (stickyClientKey == clientKey) stickyClientKey = null
        cooldownUntilMs[clientKey] = clockMs() + BOT_COOLDOWN_MS
        scores[clientKey] = ((scores[clientKey] ?: 0) - 30).coerceAtLeast(MIN_SCORE)
    }

    fun recordProbeFailure(clientKey: String) {
        if (stickyClientKey == clientKey) stickyClientKey = null
        cooldownUntilMs[clientKey] = clockMs() + PROBE_FAIL_COOLDOWN_MS
        scores[clientKey] = ((scores[clientKey] ?: 0) - 20).coerceAtLeast(MIN_SCORE)
    }

    fun recordFailure(clientKey: String) {
        if (stickyClientKey == clientKey) stickyClientKey = null
        scores[clientKey] = ((scores[clientKey] ?: 0) - 10).coerceAtLeast(MIN_SCORE)
    }

    fun markFailedForVideo(videoId: String, clientKey: String) {
        val now = clockMs()
        perVideoFailures.compute(videoId) { _, existing ->
            val current = if (existing != null && now - existing.updatedAtMs < VIDEO_FAIL_TTL_MS) {
                existing.clientKeys
            } else emptySet()
            VideoClientFailures(current + clientKey, now)
        }
        recordFailure(clientKey)
    }

    fun failedClientsForVideo(videoId: String, now: Long = clockMs()): Set<String> {
        val entry = perVideoFailures[videoId] ?: return emptySet()
        if (now - entry.updatedAtMs >= VIDEO_FAIL_TTL_MS) {
            perVideoFailures.remove(videoId, entry)
            return emptySet()
        }
        return entry.clientKeys
    }

    fun clearVideoFailures(videoId: String) {
        perVideoFailures.remove(videoId)
    }
}
