package io.github.kebasaa.lunora.alarm

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.os.Build
import io.github.kebasaa.lunora.core.alarm.DoubleTapDetector
import io.github.kebasaa.lunora.core.alarm.PickupDetector
import io.github.kebasaa.lunora.core.alarm.Vibration
import io.github.kebasaa.lunora.core.alarm.VolumeRamp
import io.github.kebasaa.lunora.data.Settings

/** Plays the alarm on USAGE_ALARM with the fade-in ramp, vibration timing and snooze gestures (05 §5–6). */
class AlarmRinger(private val c: Context, private val settings: Settings, private val onGestureSnooze: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val am = c.getSystemService(AudioManager::class.java)
    private val vibrator: Vibrator = if (Build.VERSION.SDK_INT >= 31) c.getSystemService(VibratorManager::class.java).defaultVibrator
        else @Suppress("DEPRECATION") c.getSystemService(Vibrator::class.java)
    private val sm = c.getSystemService(SensorManager::class.java)
    private val player = AlarmPlayer(c)
    private val volume = AlarmVolume(c, settings)
    private val wakeLock = c.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "lunora:alarm").apply { setReferenceCounted(false) }
    private var focus: AudioFocusRequest? = null
    private var soundStartedAt = 0L
    var vibrating = false
        private set
    var playing = false
        private set
    private var gestureListener: SensorEventListener? = null

    fun start() {
        stopNow()
        wakeLock.acquire(RING_WAKE_MS)
        val plan = Vibration.plan(settings.vibration, settings.safetyVibration)
        plan.soundDelayMs?.let { d -> main.postDelayed({ startSound() }, d) }
        plan.vibrationDelayMs?.let { d -> main.postDelayed({ startVibration() }, d) }
        startGestures()
    }

    private fun startSound() {
        // Asking for focus pauses other players. Losing it is ignored: another app must not be able to silence the alarm.
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(AlarmPlayer.ATTRIBUTES)
            .setOnAudioFocusChangeListener { }.build()
        focus = request
        runCatching { am.requestAudioFocus(request) }
        volume.raise()
        // The fade counts from here, not from the start of ringing: with vibration first, the sound comes minutes later.
        soundStartedAt = SystemClock.elapsedRealtime()
        playing = player.play(settings.alarmSound, volumeNow())
        if (!playing && !vibrating) startVibration()
        rampTick()
    }

    private fun volumeNow(): Float =
        VolumeRamp.volumeAt(SystemClock.elapsedRealtime() - soundStartedAt, settings.fadeIn.ms).toFloat()

    private fun rampTick() {
        if (!playing) return
        val v = volumeNow()
        player.setVolume(v)
        if (v < 1f) main.postDelayed(::rampTick, 100)
    }

    private fun startVibration() {
        vibrating = true
        vibrator.vibrate(VibrationEffect.createWaveform(Vibration.PATTERN, 0), AlarmPlayer.ATTRIBUTES)
    }

    private fun startGestures() {
        val pickupOn = settings.gesturePickup
        val tapOn = settings.gestureDoubleTap
        if (!pickupOn && !tapOn) return
        val gyro = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        val acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        val pickup = PickupDetector(gyro != null)
        val tap = DoubleTapDetector(System.currentTimeMillis())
        val from = SystemClock.elapsedRealtime() + GESTURE_GRACE_MS
        val l = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                // Reaching for the phone or a nudge as it starts ringing is not a snooze.
                if (SystemClock.elapsedRealtime() < from) return
                val v = e.values
                val hit = if (e.sensor.type == Sensor.TYPE_GYROSCOPE || (gyro == null && e.sensor.type == Sensor.TYPE_ACCELEROMETER)) {
                    pickupOn && pickup.push(v[0].toDouble(), v[1].toDouble(), v[2].toDouble())
                } else false
                val tapHit = e.sensor.type == Sensor.TYPE_ACCELEROMETER && tapOn &&
                    tap.push(v[0].toDouble(), v[1].toDouble(), v[2].toDouble(), System.currentTimeMillis(), vibrating)
                if (hit || tapHit) main.post(onGestureSnooze)
            }
            override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        }
        gyro?.let { sm.registerListener(l, it, 25_000) }
        sm.registerListener(l, acc, 25_000)
        gestureListener = l
    }

    /** Stop sound and vibration with a 1 s fade. */
    fun stop(onDone: () -> Unit = {}) {
        val start = SystemClock.elapsedRealtime()
        val from = volumeNow()
        main.removeCallbacksAndMessages(null)
        gestureListener?.let(sm::unregisterListener); gestureListener = null
        vibrator.cancel(); vibrating = false
        fun step() {
            val k = 1f - (SystemClock.elapsedRealtime() - start).toFloat() / VolumeRamp.STOP_FADE_MS
            if (k <= 0f || !playing) { stopNow(); onDone(); return }
            player.setVolume(from * k)
            main.postDelayed(::step, 10)
        }
        step()
    }

    private fun stopSound() {
        playing = false
        player.stop()
        focus?.let { runCatching { am.abandonAudioFocusRequest(it) } }; focus = null
        volume.restore()
    }

    /** Stop everything at once: sound, vibration (also a planned one) and the snooze gestures. */
    fun stopNow() {
        main.removeCallbacksAndMessages(null)
        gestureListener?.let(sm::unregisterListener); gestureListener = null
        vibrator.cancel(); vibrating = false
        stopSound()
        if (wakeLock.isHeld) wakeLock.release()
    }

    fun notPossible() {
        vibrator.vibrate(VibrationEffect.createOneShot(Vibration.NOT_POSSIBLE_MS, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    private companion object {
        const val GESTURE_GRACE_MS = 5_000L
        /** Longer than any ringing: the auto-snooze ends it after 30 minutes at most. */
        const val RING_WAKE_MS = 35 * 60_000L
    }
}
