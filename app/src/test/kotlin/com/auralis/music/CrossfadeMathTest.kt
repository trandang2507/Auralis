package com.auralis.music

import com.auralis.music.playback.CrossfadeMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrossfadeMathTest {

    @Test
    fun equalPowerCurveMaintainsConstantPerceivedLoudnessAcrossTransition() {
        val (startOut, startIn) = CrossfadeMath.equalPowerVolumes(0f)
        assertEquals(1f, startOut, 1e-4f)
        assertEquals(0f, startIn, 1e-4f)

        val (endOut, endIn) = CrossfadeMath.equalPowerVolumes(1f)
        assertEquals(0f, endOut, 1e-4f)
        assertEquals(1f, endIn, 1e-4f)

        // Check cos²(θ) + sin²(θ) == 1.0 across the entire fade curve (zero mid-fade dip!)
        for (step in 0..20) {
            val t = step / 20f
            val (o, i) = CrossfadeMath.equalPowerVolumes(t)
            val powerSum = o * o + i * i
            assertEquals("Power must stay 1.0 at t=$t", 1.0f, powerSum, 1e-3f)
        }
    }

    @Test
    fun clampsSecondsAndShortTrackDurationsSafely() {
        assertEquals(1, CrossfadeMath.clampSeconds(0))
        assertEquals(12, CrossfadeMath.clampSeconds(30))
        assertEquals(5, CrossfadeMath.clampSeconds(5))

        // Normal 3.5 min track with 5s crossfade -> exact 5000ms
        assertEquals(5_000L, CrossfadeMath.computeEffectiveCrossfadeMs(210_000L, 5))
        // Short 12s interlude with 10s configured -> safely clamped to (12000 - 4000) / 2 = 4000ms
        assertEquals(4_000L, CrossfadeMath.computeEffectiveCrossfadeMs(12_000L, 10))
        // Ultra-short 6s clip -> disabled (0ms)
        assertEquals(0L, CrossfadeMath.computeEffectiveCrossfadeMs(6_000L, 5))
    }

    @Test
    fun preArmAndSwapWindowsTriggerInExactSequence() {
        val eff = 5_000L
        assertFalse(CrossfadeMath.shouldPreArm(remainingMs = 15_000L, effectiveCrossfadeMs = eff))
        assertTrue(CrossfadeMath.shouldPreArm(remainingMs = 10_000L, effectiveCrossfadeMs = eff))
        assertFalse(CrossfadeMath.shouldTriggerSwap(remainingMs = 6_000L, effectiveCrossfadeMs = eff))
        assertTrue(CrossfadeMath.shouldTriggerSwap(remainingMs = 4_900L, effectiveCrossfadeMs = eff))
        assertFalse(CrossfadeMath.shouldTriggerSwap(remainingMs = 200L, effectiveCrossfadeMs = eff))
    }
}
