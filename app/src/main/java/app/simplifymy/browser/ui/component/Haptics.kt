package app.simplifymy.browser.ui.component

import android.content.Context
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * Crisp haptic feedback using USAGE_MEDIA so both S25 Ultra (linear actuator)
 * and Galaxy Tab S9 (ERM motor on/off, Android 17) deliver clear, pleasant pulses.
 */
object Haptics {
    fun tick(context: Context) = vibrate(context, durationMs = 28L, amplitude = 150)
    fun click(context: Context) = vibrate(context, durationMs = 38L, amplitude = 200)
    fun success(context: Context) = vibrate(context, durationMs = 45L, amplitude = 220)

    private fun vibrate(context: Context, durationMs: Long, amplitude: Int) {
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            } ?: return
            if (!vibrator.hasVibrator()) return
            val effect = VibrationEffect.createOneShot(durationMs, amplitude.coerceIn(1, 255))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val attrs = VibrationAttributes.Builder()
                    .setUsage(VibrationAttributes.USAGE_MEDIA)
                    .build()
                vibrator.vibrate(effect, attrs)
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(effect)
            }
        }
    }
}
