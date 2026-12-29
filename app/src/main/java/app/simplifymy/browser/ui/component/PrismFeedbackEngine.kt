package app.simplifymy.browser.ui.component

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

enum class FeedbackCue {
    SOFT_TICK,
    WARM_CLICK,
    TOGGLE_ON,
    TOGGLE_OFF,
    GENTLE_CONFIRM,
    SCRUB_DETENT,
}

/**
 * Ported directly from :picker-core AppFeedbackEngine.
 * Dual-engine crisp haptics + synthesized clean SoundPool micro-SFX:
 * - Galaxy S25 Ultra (Linear Resonant Actuator): VibrationEffect.Composition primitives + USAGE_TOUCH.
 * - Galaxy Tab S9 (ERM motor on/off, Android 17): USAGE_MEDIA 36–50ms + AudioAttributes.USAGE_MEDIA.
 */
class PrismFeedbackEngine(
    context: Context,
    private val hapticsEnabled: () -> Boolean,
    private val soundEffectsEnabled: () -> Boolean,
) {
    private val appContext = context.applicationContext
    private val audioManager = runCatching {
        appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }.getOrNull()

    private val vibrator: Vibrator? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            vm?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }.getOrNull()

    private val supportsLowTick = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        runCatching { vibrator?.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_LOW_TICK) == true }.getOrDefault(false)
    } else false

    private val supportsTick = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        runCatching { vibrator?.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_TICK) == true }.getOrDefault(false)
    } else false

    private val supportsClick = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        runCatching { vibrator?.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_CLICK) == true }.getOrDefault(false)
    } else false

    private val hasAmplitudeControl = runCatching { vibrator?.hasAmplitudeControl() == true }.getOrDefault(false)
    private val isErmOnOffMotor = !supportsTick && !supportsClick && !supportsLowTick && !hasAmplitudeControl

    @Volatile private var soundPool: SoundPool? = null
    @Volatile private var softTickSoundId: Int = 0
    @Volatile private var warmClickSoundId: Int = 0
    @Volatile private var toggleOnSoundId: Int = 0
    @Volatile private var toggleOffSoundId: Int = 0
    @Volatile private var gentleConfirmSoundId: Int = 0
    @Volatile private var scrollTickSoundId: Int = 0
    private val loadedSoundIds = HashSet<Int>()

    private var lastHapticAtMs = 0L
    private var lastSoundAtMs = 0L
    private var lastScrollSoundAtMs = 0L

    init {
        // Offload WAV synthesis + SoundPool loading to a background thread so first tap NEVER stutters!
        sfxExecutor.execute { initSoundPool() }
    }

    private fun initSoundPool() {
        runCatching {
            val sfxDir = File(appContext.cacheDir, "prism_browser_sfx_v1").apply { mkdirs() }
            val softTickFile = ensureSfxFile(sfxDir, "soft_tick.wav", ::synthesizeSoftTick)
            val warmClickFile = ensureSfxFile(sfxDir, "warm_click.wav", ::synthesizeWarmClick)
            val toggleOnFile = ensureSfxFile(sfxDir, "toggle_on.wav", ::synthesizeToggleOn)
            val toggleOffFile = ensureSfxFile(sfxDir, "toggle_off.wav", ::synthesizeToggleOff)
            val confirmFile = ensureSfxFile(sfxDir, "gentle_confirm.wav", ::synthesizeGentleConfirm)
            val scrollTickFile = ensureSfxFile(sfxDir, "scroll_tick.wav", ::synthesizeScrollTick)

            val soundUsage = if (isErmOnOffMotor) {
                AudioAttributes.USAGE_MEDIA
            } else {
                AudioAttributes.USAGE_ASSISTANCE_SONIFICATION
            }
            val attrs = AudioAttributes.Builder()
                .setUsage(soundUsage)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()

            val pool = SoundPool.Builder()
                .setMaxStreams(4)
                .setAudioAttributes(attrs)
                .build()

            pool.setOnLoadCompleteListener { _, sampleId, status ->
                if (status == 0) {
                    synchronized(loadedSoundIds) { loadedSoundIds.add(sampleId) }
                }
            }

            softTickSoundId = pool.load(softTickFile.absolutePath, 1)
            warmClickSoundId = pool.load(warmClickFile.absolutePath, 1)
            toggleOnSoundId = pool.load(toggleOnFile.absolutePath, 1)
            toggleOffSoundId = pool.load(toggleOffFile.absolutePath, 1)
            gentleConfirmSoundId = pool.load(confirmFile.absolutePath, 1)
            scrollTickSoundId = pool.load(scrollTickFile.absolutePath, 1)
            soundPool = pool
        }
    }

    fun play(cue: FeedbackCue) {
        val now = SystemClock.uptimeMillis()

        if (hapticsEnabled() && (now - lastHapticAtMs >= MIN_HAPTIC_INTERVAL_MS || cue == FeedbackCue.GENTLE_CONFIRM)) {
            lastHapticAtMs = now
            performWarmHaptic(cue)
        }

        if (soundEffectsEnabled() && isRingerNormal()) {
            if (cue == FeedbackCue.SCRUB_DETENT) {
                if (now - lastScrollSoundAtMs >= MIN_SCROLL_SOUND_INTERVAL_MS) {
                    lastScrollSoundAtMs = now
                    performSubtleSound(cue)
                }
            } else if (now - lastSoundAtMs >= MIN_SOUND_INTERVAL_MS || cue == FeedbackCue.GENTLE_CONFIRM) {
                lastSoundAtMs = now
                performSubtleSound(cue)
            }
        }
    }

    private fun isRingerNormal(): Boolean {
        val am = audioManager ?: return false
        return runCatching { am.ringerMode == AudioManager.RINGER_MODE_NORMAL }.getOrDefault(false)
    }

    private fun performWarmHaptic(cue: FeedbackCue) {
        val vib = vibrator ?: return
        if (!vib.hasVibrator()) return

        runCatching {
            val effect = buildWarmEffect(cue) ?: return@runCatching
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val usage = if (isErmOnOffMotor) VibrationAttributes.USAGE_MEDIA else VibrationAttributes.USAGE_TOUCH
                val attrs = VibrationAttributes.Builder()
                    .setUsage(usage)
                    .build()
                vib.vibrate(effect, attrs)
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(effect)
            }
        }
    }

    private fun buildWarmEffect(cue: FeedbackCue): VibrationEffect? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            when (cue) {
                FeedbackCue.SOFT_TICK -> {
                    if (supportsTick) {
                        return VibrationEffect.startComposition()
                            .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.68f)
                            .compose()
                    }
                    if (supportsLowTick && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        return VibrationEffect.startComposition()
                            .addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.76f)
                            .compose()
                    }
                }
                FeedbackCue.SCRUB_DETENT -> {
                    if (supportsLowTick && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        return VibrationEffect.startComposition()
                            .addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.58f)
                            .compose()
                    }
                    if (supportsTick) {
                        return VibrationEffect.startComposition()
                            .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.52f)
                            .compose()
                    }
                }
                FeedbackCue.WARM_CLICK -> {
                    if (supportsClick) {
                        return VibrationEffect.startComposition()
                            .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.86f)
                            .compose()
                    }
                    if (supportsTick) {
                        return VibrationEffect.startComposition()
                            .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.90f)
                            .compose()
                    }
                }
                FeedbackCue.TOGGLE_ON -> {
                    if (supportsClick) {
                        return VibrationEffect.startComposition()
                            .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.84f)
                            .compose()
                    }
                    if (supportsTick) {
                        return VibrationEffect.startComposition()
                            .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.82f)
                            .compose()
                    }
                }
                FeedbackCue.TOGGLE_OFF -> {
                    if (supportsTick) {
                        return VibrationEffect.startComposition()
                            .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.66f)
                            .compose()
                    }
                }
                FeedbackCue.GENTLE_CONFIRM -> {
                    if (supportsTick && supportsClick) {
                        return VibrationEffect.startComposition()
                            .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.72f)
                            .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.96f, 42)
                            .compose()
                    }
                    if (supportsClick) {
                        return VibrationEffect.startComposition()
                            .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.94f)
                            .compose()
                    }
                }
            }
        }

        // ERM motor fallback (Galaxy Tab S9 / S9+)
        return when (cue) {
            FeedbackCue.SOFT_TICK -> {
                if (hasAmplitudeControl) VibrationEffect.createOneShot(24L, 180)
                else VibrationEffect.createOneShot(36L, VibrationEffect.DEFAULT_AMPLITUDE)
            }
            FeedbackCue.SCRUB_DETENT -> {
                if (hasAmplitudeControl) VibrationEffect.createOneShot(16L, 145)
                else VibrationEffect.createOneShot(26L, VibrationEffect.DEFAULT_AMPLITUDE)
            }
            FeedbackCue.WARM_CLICK -> {
                if (hasAmplitudeControl) VibrationEffect.createOneShot(32L, 235)
                else VibrationEffect.createOneShot(50L, VibrationEffect.DEFAULT_AMPLITUDE)
            }
            FeedbackCue.TOGGLE_ON -> {
                if (hasAmplitudeControl) VibrationEffect.createOneShot(28L, 220)
                else VibrationEffect.createOneShot(46L, VibrationEffect.DEFAULT_AMPLITUDE)
            }
            FeedbackCue.TOGGLE_OFF -> {
                if (hasAmplitudeControl) VibrationEffect.createOneShot(22L, 175)
                else VibrationEffect.createOneShot(38L, VibrationEffect.DEFAULT_AMPLITUDE)
            }
            FeedbackCue.GENTLE_CONFIRM -> {
                if (hasAmplitudeControl) {
                    VibrationEffect.createWaveform(
                        longArrayOf(0L, 26L, 38L, 36L),
                        intArrayOf(0, 200, 0, 255),
                        -1,
                    )
                } else {
                    VibrationEffect.createWaveform(longArrayOf(0L, 38L, 42L, 54L), -1)
                }
            }
        }
    }

    private fun performSubtleSound(cue: FeedbackCue) {
        val pool = soundPool ?: return
        val (soundId, volume) = when (cue) {
            FeedbackCue.SOFT_TICK -> softTickSoundId to 0.56f
            FeedbackCue.WARM_CLICK -> warmClickSoundId to 0.64f
            FeedbackCue.TOGGLE_ON -> toggleOnSoundId to 0.60f
            FeedbackCue.TOGGLE_OFF -> toggleOffSoundId to 0.54f
            FeedbackCue.GENTLE_CONFIRM -> gentleConfirmSoundId to 0.70f
            FeedbackCue.SCRUB_DETENT -> scrollTickSoundId to 0.22f
        }
        if (soundId == 0) return
        val isLoaded = synchronized(loadedSoundIds) { soundId in loadedSoundIds }
        if (!isLoaded) return
        val deviceGain = if (isErmOnOffMotor) 1.0f else 0.30f
        val effectiveVolume = (volume * deviceGain).coerceIn(0f, 1f)
        runCatching { pool.play(soundId, effectiveVolume, effectiveVolume, 1, 0, 1.0f) }
    }

    private fun ensureSfxFile(dir: File, name: String, generator: () -> ShortArray): File {
        val file = File(dir, name)
        if (!file.exists() || file.length() < 44L) {
            writeMonoWav(file, generator(), SAMPLE_RATE)
        }
        return file
    }

    private fun synthesizeSoftTick(): ShortArray {
        val count = (SAMPLE_RATE * 18) / 1000
        val out = ShortArray(count)
        var phase = 0.0
        for (i in 0 until count) {
            val t = i.toDouble() / SAMPLE_RATE
            val progress = i.toDouble() / count
            val freq = 820.0 + (430.0 - 820.0) * progress
            phase += 2.0 * PI * freq / SAMPLE_RATE
            val attack = (t / 0.0014).coerceAtMost(1.0)
            val decay = exp(-t * 215.0)
            out[i] = toPcm16((sin(phase) * 0.88 + sin(phase * 2.0) * 0.12) * attack * decay * 0.72)
        }
        return out
    }

    private fun synthesizeWarmClick(): ShortArray {
        val count = (SAMPLE_RATE * 24) / 1000
        val out = ShortArray(count)
        var phase = 0.0
        for (i in 0 until count) {
            val t = i.toDouble() / SAMPLE_RATE
            val progress = i.toDouble() / count
            val freq = 560.0 + (860.0 - 560.0) * progress
            phase += 2.0 * PI * freq / SAMPLE_RATE
            val attack = (t / 0.0018).coerceAtMost(1.0)
            val decay = exp(-t * 155.0)
            out[i] = toPcm16((sin(phase) * 0.82 + sin(phase * 2.0) * 0.18) * attack * decay * 0.78)
        }
        return out
    }

    private fun synthesizeToggleOn(): ShortArray {
        val count = (SAMPLE_RATE * 36) / 1000
        val out = ShortArray(count)
        var phase = 0.0
        for (i in 0 until count) {
            val t = i.toDouble() / SAMPLE_RATE
            val progress = i.toDouble() / count
            val freq = 620.0 + (1040.0 - 620.0) * progress * progress
            phase += 2.0 * PI * freq / SAMPLE_RATE
            val attack = (t / 0.0022).coerceAtMost(1.0)
            val decay = exp(-t * 105.0)
            out[i] = toPcm16(sin(phase) * attack * decay * 0.74)
        }
        return out
    }

    private fun synthesizeToggleOff(): ShortArray {
        val count = (SAMPLE_RATE * 30) / 1000
        val out = ShortArray(count)
        var phase = 0.0
        for (i in 0 until count) {
            val t = i.toDouble() / SAMPLE_RATE
            val progress = i.toDouble() / count
            val freq = 760.0 + (420.0 - 760.0) * progress
            phase += 2.0 * PI * freq / SAMPLE_RATE
            val attack = (t / 0.002).coerceAtMost(1.0)
            val decay = exp(-t * 130.0)
            out[i] = toPcm16(sin(phase) * attack * decay * 0.70)
        }
        return out
    }

    private fun synthesizeGentleConfirm(): ShortArray {
        val count = (SAMPLE_RATE * 110) / 1000
        val out = ShortArray(count)
        val start2 = 0.032
        for (i in 0 until count) {
            val t = i.toDouble() / SAMPLE_RATE
            val env1 = (t / 0.004).coerceAtMost(1.0) * exp(-t * 36.0)
            val note1 = sin(2.0 * PI * 1046.5 * t) * env1 * 0.48
            val note2 = if (t >= start2) {
                val t2 = t - start2
                val env2 = (t2 / 0.005).coerceAtMost(1.0) * exp(-t2 * 32.0)
                sin(2.0 * PI * 1568.0 * t2) * env2 * 0.42
            } else 0.0
            out[i] = toPcm16(note1 + note2)
        }
        return out
    }

    private fun synthesizeScrollTick(): ShortArray {
        val count = (SAMPLE_RATE * 9) / 1000
        val out = ShortArray(count)
        var phase = 0.0
        for (i in 0 until count) {
            val t = i.toDouble() / SAMPLE_RATE
            val progress = i.toDouble() / count
            val freq = 1480.0 + (780.0 - 1480.0) * progress
            phase += 2.0 * PI * freq / SAMPLE_RATE
            val attack = (t / 0.0008).coerceAtMost(1.0)
            val decay = exp(-t * 460.0)
            out[i] = toPcm16(sin(phase) * attack * decay * 0.62)
        }
        return out
    }

    private fun toPcm16(sample: Double): Short =
        (sample * Short.MAX_VALUE).toInt()
            .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            .toShort()

    private fun writeMonoWav(file: File, pcm: ShortArray, sampleRate: Int) {
        val dataSize = pcm.size * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + dataSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(sampleRate)
            putInt(sampleRate * 2)
            putShort(2)
            putShort(16)
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }
        val body = ByteBuffer.allocate(dataSize).order(ByteOrder.LITTLE_ENDIAN)
        pcm.forEach { body.putShort(it) }
        FileOutputStream(file).use { out ->
            out.write(header.array())
            out.write(body.array())
        }
    }

    companion object {
        private const val SAMPLE_RATE = 44_100
        private const val MIN_HAPTIC_INTERVAL_MS = 24L
        private const val MIN_SOUND_INTERVAL_MS = 32L
        private const val MIN_SCROLL_SOUND_INTERVAL_MS = 55L
        private val sfxExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "prism-sfx-init").apply { isDaemon = true }
        }
    }
}
