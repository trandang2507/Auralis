package com.auralis.music.playback

import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import com.auralis.music.data.model.EqPreset

class AudioEffectsController {
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var currentSessionId: Int = 0
    private var activePreset: EqPreset = EqPreset.AURORA_WIDE
    private var activeBassStrength: Int = 250

    fun attachToSession(audioSessionId: Int) {
        if (audioSessionId <= 0 || audioSessionId == currentSessionId) return
        release()
        currentSessionId = audioSessionId
        runCatching {
            equalizer = Equalizer(0, audioSessionId).apply { enabled = true }
        }
        runCatching {
            bassBoost = BassBoost(0, audioSessionId).apply { enabled = true }
        }
        applyPreset(activePreset)
        applyBassBoost(activeBassStrength)
    }

    fun applyPreset(preset: EqPreset) {
        activePreset = preset
        val eq = equalizer ?: return
        runCatching {
            val numBands = eq.numberOfBands.toInt()
            if (numBands <= 0) return
            val range = eq.bandLevelRange
            val minLevel = range[0].toInt()
            val maxLevel = range[1].toInt()
            val offsets = preset.bandOffsetsMb
            for (band in 0 until numBands) {
                val mappedIdx = (band * (offsets.size - 1)) / (numBands - 1).coerceAtLeast(1)
                val level = offsets[mappedIdx].toInt().coerceIn(minLevel, maxLevel).toShort()
                eq.setBandLevel(band.toShort(), level)
            }
        }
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
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.release() }
        equalizer = null
        bassBoost = null
        currentSessionId = 0
    }
}
