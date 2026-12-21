package com.auralis.music.playback

import android.media.audiofx.BassBoost
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import com.auralis.music.data.model.EqPreset
import com.auralis.music.data.model.PARAMETRIC_EQ_FREQS_HZ
import kotlin.math.roundToInt

/**
 * Hi-Fi Audio Effects Controller for Auralis Android:
 *  - On Android 9+ (API 28+): True 6-Band Parametric Equalizer (60Hz..10kHz) + Limiter Loudness
 *    Normalization powered by native Android DynamicsProcessing.
 *  - Automatic graceful fallback to standard Equalizer + LoudnessEnhancer on devices where
 *    DynamicsProcessing is unavailable.
 *  - Companion BassBoost effect preserved seamlessly.
 */
class AudioEffectsController {
    private var dynamicsProcessing: DynamicsProcessing? = null
    private var fallbackEqualizer: Equalizer? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var bassBoost: BassBoost? = null

    private var currentSessionId: Int = 0
    private var eqEnabled: Boolean = false
    private var customBandsDb: List<Float> = listOf(0f, 0f, 0f, 0f, 0f, 0f)
    private var loudnessNormEnabled: Boolean = true
    private var activeBassStrength: Int = 250

    fun attachToSession(audioSessionId: Int) {
        if (audioSessionId <= 0 || audioSessionId == currentSessionId) return
        release()
        currentSessionId = audioSessionId

        var attachedDynamics = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching {
                val cfg = DynamicsProcessing.Config.Builder(
                    DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                    /* channelCount = */ 2,
                    /* preEqInUse = */ true,
                    /* preEqBandCount = */ PARAMETRIC_EQ_FREQS_HZ.size,
                    /* mbcInUse = */ false,
                    /* mbcBandCount = */ 0,
                    /* postEqInUse = */ false,
                    /* postEqBandCount = */ 0,
                    /* limiterInUse = */ true
                ).build()
                val dp = DynamicsProcessing(0, audioSessionId, cfg)
                val preEq = DynamicsProcessing.Eq(true, eqEnabled, PARAMETRIC_EQ_FREQS_HZ.size)
                PARAMETRIC_EQ_FREQS_HZ.forEachIndexed { idx, freqHz ->
                    val band = preEq.getBand(idx)
                    band.isEnabled = true
                    band.cutoffFrequency = freqHz
                    band.gain = if (eqEnabled) customBandsDb.getOrElse(idx) { 0f } else 0f
                }
                dp.setPreEqAllChannelsTo(preEq)
                dp.enabled = true
                dynamicsProcessing = dp
                attachedDynamics = true
            }
        }

        if (!attachedDynamics) {
            runCatching {
                fallbackEqualizer = Equalizer(0, audioSessionId).apply { enabled = eqEnabled }
            }
            runCatching {
                loudnessEnhancer = LoudnessEnhancer(audioSessionId).apply {
                    setTargetGain(if (loudnessNormEnabled) 420 else 0)
                    enabled = loudnessNormEnabled
                }
            }
        }

        runCatching {
            bassBoost = BassBoost(0, audioSessionId).apply { enabled = activeBassStrength > 0 }
        }

        applyCustomBands(eqEnabled, customBandsDb)
        applyLoudnessNormalization(loudnessNormEnabled)
        applyBassBoost(activeBassStrength)
    }

    fun applyCustomBands(enabled: Boolean, bandsDb: List<Float>) {
        eqEnabled = enabled
        customBandsDb = List(PARAMETRIC_EQ_FREQS_HZ.size) { idx ->
            (bandsDb.getOrNull(idx) ?: 0f).coerceIn(-12f, 12f)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val dp = dynamicsProcessing
            if (dp != null) {
                runCatching {
                    val preEq = DynamicsProcessing.Eq(true, eqEnabled, PARAMETRIC_EQ_FREQS_HZ.size)
                    PARAMETRIC_EQ_FREQS_HZ.forEachIndexed { idx, freqHz ->
                        val band = preEq.getBand(idx)
                        band.isEnabled = true
                        band.cutoffFrequency = freqHz
                        band.gain = if (eqEnabled) customBandsDb[idx] else 0f
                    }
                    dp.setPreEqAllChannelsTo(preEq)
                    dp.enabled = eqEnabled || loudnessNormEnabled
                }
                return
            }
        }

        val eq = fallbackEqualizer ?: return
        runCatching {
            eq.enabled = eqEnabled
            val numBands = eq.numberOfBands.toInt()
            if (numBands <= 0) return
            val range = eq.bandLevelRange
            val minLevel = range[0].toInt()
            val maxLevel = range[1].toInt()
            for (band in 0 until numBands) {
                val mappedIdx = (band * (customBandsDb.size - 1)) / (numBands - 1).coerceAtLeast(1)
                val mb = (customBandsDb[mappedIdx] * 100f).roundToInt()
                val level = if (eqEnabled) mb.coerceIn(minLevel, maxLevel).toShort() else 0.toShort()
                eq.setBandLevel(band.toShort(), level)
            }
        }
    }

    fun applyLoudnessNormalization(enabled: Boolean) {
        loudnessNormEnabled = enabled
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val dp = dynamicsProcessing
            if (dp != null) {
                runCatching {
                    val limiter = DynamicsProcessing.Limiter(
                        /* inUse = */ true,
                        /* enabled = */ enabled,
                        /* linkGroup = */ 0,
                        /* attackTime = */ 4f,
                        /* releaseTime = */ 140f,
                        /* ratio = */ 3.5f,
                        /* threshold = */ -6.0f,
                        /* postGain = */ if (enabled) 2.5f else 0f
                    )
                    dp.setLimiterAllChannelsTo(limiter)
                    dp.enabled = eqEnabled || loudnessNormEnabled
                }
                return
            }
        }

        val le = loudnessEnhancer ?: return
        runCatching {
            le.setTargetGain(if (enabled) 420 else 0)
            le.enabled = enabled
        }
    }

    /** Backwards-compatible preset helper mapping legacy 5-band EqPreset to 6-band dB array */
    fun applyPreset(preset: EqPreset) {
        val offsets = preset.bandOffsetsMb
        val sixDb = List(6) { idx ->
            val mapped = (idx * (offsets.size - 1)) / 5
            (offsets[mapped].toFloat() / 100f).coerceIn(-12f, 12f)
        }
        applyCustomBands(enabled = preset != EqPreset.FLAT, bandsDb = sixDb)
    }

    fun applyBassBoost(strength: Int) {
        activeBassStrength = strength.coerceIn(0, 1000)
        val bb = bassBoost ?: return
        runCatching {
            if (bb.strengthSupported) {
                bb.setStrength(activeBassStrength.toShort())
            }
            bb.enabled = activeBassStrength > 0
        }
    }

    fun release() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { dynamicsProcessing?.release() }
            dynamicsProcessing = null
        }
        runCatching { fallbackEqualizer?.release() }
        runCatching { loudnessEnhancer?.release() }
        runCatching { bassBoost?.release() }
        fallbackEqualizer = null
        loudnessEnhancer = null
        bassBoost = null
        currentSessionId = 0
    }
}
