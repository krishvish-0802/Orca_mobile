package com.orcamobile.core.designsystem.haptics

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext

/**
 * The app's feel under the finger: short, crisp, strong taps built from the
 * vibrator's primitives where the phone has them (clicks, ticks, thuds,
 * rises), its preset effects where it doesn't, and plain timed pulses as a
 * last resort. Each moment has its own: a press, a detent of a wheel, a snap
 * into place, a success, an error.
 */
class Haptics(context: Context) {
    private val vibrator: Vibrator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        }?.takeIf { it.hasVibrator() }

    /** Primitives (Android 11+): click and tick at least. */
    private val primitives = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
        vibrator?.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_CLICK, VibrationEffect.Composition.PRIMITIVE_TICK) == true

    /** The richer ones (Android 12+): a low tick, a thud, a quick rise. */
    private val rich = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && primitives &&
        vibrator?.areAllPrimitivesSupported(
            VibrationEffect.Composition.PRIMITIVE_LOW_TICK,
            VibrationEffect.Composition.PRIMITIVE_THUD,
            VibrationEffect.Composition.PRIMITIVE_QUICK_RISE,
        ) == true

    private var lastTick = 0L

    /** A finger lands on something that can be pressed. */
    fun press() = play(Kind.CLICK, 0.75f)

    /** The finger lifts off it: a lighter answer. */
    fun release() = play(Kind.TICK, 0.5f)

    /** A choice made: a tab, a chip, an axis, a switch. */
    fun select() = play(Kind.CLICK, 1f)

    /** A wheel passes a step: a fine tick, a firm click on every major step. Fast turns are thinned out, never blurred. */
    fun detent(major: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (!major && now - lastTick < MIN_TICK_GAP_MILLIS) return
        lastTick = now
        if (major) play(Kind.CLICK, 1f) else play(Kind.TICK, 0.7f)
    }

    /** Something meets its end stop (a wheel's limit, a panel pulled past open). */
    fun limit() = play(Kind.THUD, 0.8f)

    /** Something settles into place: a panel opening or folding, a dock snapping. */
    fun snap() = play(Kind.THUD, 1f)

    /** Something picked up to drag (an object grabbed on the plate). */
    fun grab() = play(Kind.CLICK, 0.9f)

    /** A light touch: something selected on the plate, a step of progress. */
    fun tick() = play(Kind.TICK, 0.8f)

    /** Done, and well: a rising swell and two bright clicks. */
    fun success() {
        val v = vibrator ?: return
        val effect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && rich) {
            richSuccess()
        } else {
            VibrationEffect.createPredefined(VibrationEffect.EFFECT_DOUBLE_CLICK)
        }
        vibrate(v, effect)
    }

    /** Went wrong: two heavy knocks. */
    fun error() {
        val v = vibrator ?: return
        val effect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && rich) {
            richError()
        } else {
            VibrationEffect.createWaveform(longArrayOf(0, 40, 90, 40), intArrayOf(0, 255, 0, 255), -1)
        }
        vibrate(v, effect)
    }

    private enum class Kind { CLICK, TICK, THUD }

    private fun play(kind: Kind, strength: Float) {
        val v = vibrator ?: return
        val effect = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && rich -> richPrimitive(kind, strength)
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && primitives && kind != Kind.THUD -> primitive(kind, strength)
            else -> VibrationEffect.createPredefined(
                when (kind) {
                    Kind.CLICK -> VibrationEffect.EFFECT_CLICK
                    Kind.TICK -> VibrationEffect.EFFECT_TICK
                    Kind.THUD -> VibrationEffect.EFFECT_HEAVY_CLICK
                },
            )
        }
        vibrate(v, effect)
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun primitive(kind: Kind, strength: Float): VibrationEffect =
        VibrationEffect.startComposition()
            .addPrimitive(
                if (kind == Kind.CLICK) VibrationEffect.Composition.PRIMITIVE_CLICK else VibrationEffect.Composition.PRIMITIVE_TICK,
                strength.coerceIn(0f, 1f),
            )
            .compose()

    @RequiresApi(Build.VERSION_CODES.S)
    private fun richPrimitive(kind: Kind, strength: Float): VibrationEffect =
        VibrationEffect.startComposition()
            .addPrimitive(
                when (kind) {
                    Kind.CLICK -> VibrationEffect.Composition.PRIMITIVE_CLICK
                    Kind.TICK -> if (strength < 0.6f) VibrationEffect.Composition.PRIMITIVE_LOW_TICK else VibrationEffect.Composition.PRIMITIVE_TICK
                    Kind.THUD -> VibrationEffect.Composition.PRIMITIVE_THUD
                },
                strength.coerceIn(0f, 1f),
            )
            .compose()

    @RequiresApi(Build.VERSION_CODES.S)
    private fun richSuccess(): VibrationEffect =
        VibrationEffect.startComposition()
            .addPrimitive(VibrationEffect.Composition.PRIMITIVE_QUICK_RISE, 0.6f)
            .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 1f, 40)
            .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.8f, 90)
            .compose()

    @RequiresApi(Build.VERSION_CODES.S)
    private fun richError(): VibrationEffect =
        VibrationEffect.startComposition()
            .addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, 1f)
            .addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, 1f, 110)
            .compose()

    private fun vibrate(v: Vibrator, effect: VibrationEffect) {
        runCatching {
            // As touch feedback, so the phone's own "touch feedback" setting turns it off.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                v.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(effect)
            }
        }
    }

    private companion object {
        /** Ticks closer than this are dropped: a flung wheel stays crisp, not a buzz. */
        const val MIN_TICK_GAP_MILLIS = 22L
    }
}

/** The app's haptics, provided by the theme. */
val LocalHaptics = staticCompositionLocalOf<Haptics?> { null }

/** The app's haptics (or, outside the theme, a set of its own). */
@Composable
fun rememberHaptics(): Haptics {
    val provided = LocalHaptics.current
    val context = LocalContext.current
    return provided ?: remember(context) { Haptics(context.applicationContext) }
}
