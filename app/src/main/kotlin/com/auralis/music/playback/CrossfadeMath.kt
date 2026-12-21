package com.auralis.music.playback

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure equal-power crossfade math & trigger window helpers.
 * Uses constant-power trigonometric curves (cos²(θ) + sin²(θ) = 1.0) so perceived loudness
 * stays perfectly level across the transition with zero mid-fade volume dip.
 */
object CrossfadeMath {
    const val MIN_SECONDS = 1
    const val MAX_SECONDS = 12
    const val DEFAULT_SECONDS = 5
    const val PRE_ARM_LEAD_MS = 5_500L
    const val MIN_TRACK_DURATION_FOR_CROSSFADE_MS = 10_000L

    fun clampSeconds(seconds: Int): Int = seconds.coerceIn(MIN_SECONDS, MAX_SECONDS)

    /**
     * Returns Pair(outgoingVolume, incomingVolume) for normalized progress t in [0f, 1f].
     */
    fun equalPowerVolumes(progress: Float): Pair<Float, Float> {
        val t = progress.coerceIn(0f, 1f)
        val angle = t * (PI / 2.0)
        val outVol = cos(angle).toFloat().coerceIn(0f, 1f)
        val inVol = sin(angle).toFloat().coerceIn(0f, 1f)
        return outVol to inVol
    }

    /**
     * Computes a safe crossfade duration for a track so short intros/interludes never break.
     * Returns 0L if the track is too short to crossfade cleanly.
     */
    fun computeEffectiveCrossfadeMs(durationMs: Long, configuredSeconds: Int): Long {
        if (durationMs < MIN_TRACK_DURATION_FOR_CROSSFADE_MS) return 0L
        val requestedMs = clampSeconds(configuredSeconds) * 1_000L
        val maxSafeMs = ((durationMs - 4_000L) / 2L).coerceAtLeast(0L)
        val effective = minOf(requestedMs, maxSafeMs)
        return if (effective >= 1_000L) effective else 0L
    }

    fun shouldPreArm(remainingMs: Long, effectiveCrossfadeMs: Long): Boolean {
        if (effectiveCrossfadeMs <= 0L || remainingMs <= 0L) return false
        return remainingMs <= effectiveCrossfadeMs + PRE_ARM_LEAD_MS
    }

    fun shouldTriggerSwap(remainingMs: Long, effectiveCrossfadeMs: Long): Boolean {
        if (effectiveCrossfadeMs <= 0L || remainingMs <= 0L) return false
        return remainingMs <= effectiveCrossfadeMs && remainingMs >= 400L
    }
}
