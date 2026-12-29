package app.simplifymy.browser.ui.component

import android.content.Context
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * Dual-engine crisp haptics:
 * - Galaxy S25 Ultra (Linear Resonant Actuator): Apple-like Taptic Engine primitive compositions.
 * - Galaxy Tab S9 (ERM motor on/off, Android 17): USAGE_MEDIA one-shot pulses so One UI never mutes them.
 */
object Haptics {

    @Volatile
    private var supportsPrimitives: Boolean? = null

    fun tick(context: Context) {
        val vib = vibrator(context) ?: return
        if (hasPrimitives(vib)) {
            val effect = VibrationEffect.startComposition()
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.52f)
                .compose()
            play(vib, effect)
        } else {
            play(vib, VibrationEffect.createOneShot(28L, 165))
        }
    }

    fun click(context: Context) {
        val vib = vibrator(context) ?: return
        if (hasPrimitives(vib)) {
            val effect = VibrationEffect.startComposition()
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.68f)
                .compose()
            play(vib, effect)
        } else {
            play(vib, VibrationEffect.createOneShot(36L, 200))
        }
    }

    fun heavy(context: Context) {
        val vib = vibrator(context) ?: return
        if (hasPrimitives(vib)) {
            val effect = VibrationEffect.startComposition()
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, 0.62f)
                .compose()
            play(vib, effect)
        } else {
            play(vib, VibrationEffect.createOneShot(46L, 230))
        }
    }

    fun success(context: Context) {
        val vib = vibrator(context) ?: return
        if (hasPrimitives(vib)) {
            val effect = VibrationEffect.startComposition()
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_QUICK_RISE, 0.45f)
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.78f, 32)
                .compose()
            play(vib, effect)
        } else {
            play(vib, VibrationEffect.createOneShot(44L, 220))
        }
    }

    private fun vibrator(context: Context): Vibrator? = runCatching {
        val v = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
        v?.takeIf { it.hasVibrator() }
    }.getOrNull()

    private fun hasPrimitives(vib: Vibrator): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        supportsPrimitives?.let { return it }
        val ok = runCatching {
            vib.areAllPrimitivesSupported(
                VibrationEffect.Composition.PRIMITIVE_LOW_TICK,
                VibrationEffect.Composition.PRIMITIVE_CLICK,
                VibrationEffect.Composition.PRIMITIVE_QUICK_RISE,
                VibrationEffect.Composition.PRIMITIVE_THUD,
            )
        }.getOrDefault(false)
        supportsPrimitives = ok
        return ok
    }

    private fun play(vib: Vibrator, effect: VibrationEffect) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val attrs = VibrationAttributes.Builder()
                    .setUsage(VibrationAttributes.USAGE_MEDIA)
                    .build()
                vib.vibrate(effect, attrs)
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(effect)
            }
        }
    }
}
