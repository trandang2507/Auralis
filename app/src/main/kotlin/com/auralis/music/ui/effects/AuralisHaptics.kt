package com.auralis.music.ui.effects

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView

/**
 * Calibrated tactile feedback cues synthesized from Mochy-Music's LRA haptic design.
 */
enum class HapticCue {
    TAP,
    TICK,
    PLAY,
    PAUSE,
    SKIP,
    LIKE,
    UNLIKE,
    SHEET_OPEN,
    SHEET_CLOSE,
    TOGGLE
}

@Stable
class AuralisHaptics(
    context: Context?,
    private val view: View?,
    private val enabledProvider: () -> Boolean
) {
    private val vibrator: Vibrator? = context?.let { ctx ->
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val mgr = ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                mgr?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
        }.getOrNull()
    }

    private var lastTickAtMs: Long = 0L

    fun trigger(cue: HapticCue) {
        if (!enabledProvider()) return

        val now = SystemClock.uptimeMillis()
        if (cue == HapticCue.TICK) {
            if (now - lastTickAtMs < 36L) return
            lastTickAtMs = now
        }

        val vib = vibrator
        if (vib == null || !vib.hasVibrator()) {
            triggerViewFallback(cue)
            return
        }

        val performed = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                performPrimitive(vib, cue)
            } else {
                performLegacyWaveform(vib, cue)
            }
        }.getOrDefault(false)

        if (!performed) {
            triggerViewFallback(cue)
        }
    }

    private fun performPrimitive(vib: Vibrator, cue: HapticCue): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        val comp = VibrationEffect.startComposition()
        val hasLowTick = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            vib.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_LOW_TICK)
        val hasThud = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            vib.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_THUD)
        val hasClick = vib.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_CLICK)
        val hasTick = vib.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_TICK)

        if (!hasClick && !hasTick) {
            return performLegacyWaveform(vib, cue)
        }

        val click = if (hasClick) VibrationEffect.Composition.PRIMITIVE_CLICK else VibrationEffect.Composition.PRIMITIVE_TICK
        val tick = if (hasTick) VibrationEffect.Composition.PRIMITIVE_TICK else click
        val lowTick = if (hasLowTick) VibrationEffect.Composition.PRIMITIVE_LOW_TICK else tick
        val thud = if (hasThud) VibrationEffect.Composition.PRIMITIVE_THUD else click

        when (cue) {
            HapticCue.TAP -> comp.addPrimitive(tick, 0.35f)
            HapticCue.TICK -> comp.addPrimitive(lowTick, 0.28f)
            HapticCue.PLAY -> {
                comp.addPrimitive(click, 0.65f)
                comp.addPrimitive(tick, 0.40f, 34)
            }
            HapticCue.PAUSE -> comp.addPrimitive(thud, 0.55f)
            HapticCue.SKIP -> comp.addPrimitive(click, 0.55f)
            HapticCue.LIKE -> {
                comp.addPrimitive(tick, 0.45f)
                comp.addPrimitive(click, 0.82f, 48)
                comp.addPrimitive(lowTick, 0.35f, 36)
            }
            HapticCue.UNLIKE -> comp.addPrimitive(lowTick, 0.42f)
            HapticCue.SHEET_OPEN -> comp.addPrimitive(click, 0.48f)
            HapticCue.SHEET_CLOSE -> comp.addPrimitive(lowTick, 0.38f)
            HapticCue.TOGGLE -> comp.addPrimitive(click, 0.45f)
        }

        vib.vibrate(comp.compose())
        return true
    }

    private fun performLegacyWaveform(vib: Vibrator, cue: HapticCue): Boolean {
        val effect = when (cue) {
            HapticCue.TAP -> VibrationEffect.createOneShot(10L, 65)
            HapticCue.TICK -> VibrationEffect.createOneShot(6L, 45)
            HapticCue.PLAY -> VibrationEffect.createWaveform(longArrayOf(0, 14, 28, 10), intArrayOf(0, 125, 0, 80), -1)
            HapticCue.PAUSE -> VibrationEffect.createOneShot(16L, 95)
            HapticCue.SKIP -> VibrationEffect.createOneShot(12L, 110)
            HapticCue.LIKE -> VibrationEffect.createWaveform(longArrayOf(0, 12, 42, 20), intArrayOf(0, 95, 0, 160), -1)
            HapticCue.UNLIKE -> VibrationEffect.createOneShot(10L, 60)
            HapticCue.SHEET_OPEN -> VibrationEffect.createOneShot(12L, 85)
            HapticCue.SHEET_CLOSE -> VibrationEffect.createOneShot(8L, 60)
            HapticCue.TOGGLE -> VibrationEffect.createOneShot(10L, 80)
        }
        vib.vibrate(effect)
        return true
    }

    private fun triggerViewFallback(cue: HapticCue) {
        val v = view ?: return
        val constant = when (cue) {
            HapticCue.TICK -> HapticFeedbackConstants.CLOCK_TICK
            HapticCue.LIKE, HapticCue.PLAY -> HapticFeedbackConstants.VIRTUAL_KEY
            else -> HapticFeedbackConstants.KEYBOARD_TAP
        }
        runCatching { v.performHapticFeedback(constant) }
    }
}

val LocalAuralisHaptics = compositionLocalOf<AuralisHaptics> {
    AuralisHaptics(context = null, view = null, enabledProvider = { false })
}

@Composable
fun rememberAuralisHaptics(enabled: Boolean): AuralisHaptics {
    val context = LocalContext.current
    val view = LocalView.current
    val enabledHolder = remember { booleanArrayOf(enabled) }
    enabledHolder[0] = enabled
    return remember(context, view) {
        AuralisHaptics(context = context, view = view, enabledProvider = { enabledHolder[0] })
    }
}
