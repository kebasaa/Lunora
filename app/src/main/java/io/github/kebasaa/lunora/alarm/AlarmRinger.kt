package io.github.kebasaa.lunora.alarm

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.os.Build
import io.github.kebasaa.lunora.core.alarm.DoubleTapDetector
import io.github.kebasaa.lunora.core.alarm.PickupDetector
import io.github.kebasaa.lunora.core.alarm.Vibration
import io.github.kebasaa.lunora.core.alarm.VolumeRamp
import io.github.kebasaa.lunora.core.sound.Synth
import io.github.kebasaa.lunora.data.FadeIn
import io.github.kebasaa.lunora.data.Settings
import java.io.File

/** Plays the alarm on USAGE_ALARM with the fade-in ramp, vibration timing and snooze gestures (05 §5–6). */
class AlarmRinger(private val c: Context, private val settings: Settings, private val onGestureSnooze: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val am = c.getSystemService(AudioManager::class.java)
    private val vibrator: Vibrator = if (Build.VERSION.SDK_INT >= 31) c.getSystemService(VibratorManager::class.java).defaultVibrator
        else @Suppress("DEPRECATION") c.getSystemService(Vibrator::class.java)
    private val sm = c.getSystemService(SensorManager::class.java)
    private var track: AudioTrack? = null
    private var player: MediaPlayer? = null
    private var focus: AudioFocusRequest? = null
    private var startedAt = 0L
    private var savedVolume: Int? = null
    var vibrating = false
        private set
    var playing = false
        private set
    private var gestureListener: SensorEventListener? = null

    private val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()

    fun start() {
        stopNow()
        startedAt = SystemClock.elapsedRealtime()
        val plan = Vibration.plan(settings.vibration, settings.safetyVibration)
        plan.soundDelayMs?.let { d -> main.postDelayed({ startSound() }, d) }
        plan.vibrationDelayMs?.let { d -> main.postDelayed({ startVibration() }, d) }
        startGestures()
    }

    private fun startSound() {
        focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener { if (it == AudioManager.AUDIOFOCUS_LOSS) stopSoundOnly() }.build()
        am.requestAudioFocus(focus!!)
        settings.alarmVolume?.let { pct ->
            if (savedVolume == null) savedVolume = am.getStreamVolume(AudioManager.STREAM_ALARM)
            val max = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            am.setStreamVolume(AudioManager.STREAM_ALARM, (max * pct / 100).coerceAtLeast(1), 0)
        }
        val sound = settings.alarmSound
        val custom = sound.removePrefix("file:").takeIf { sound.startsWith("file:") }?.let(::File)?.takeIf { it.exists() }
        if (custom != null && playFile(custom)) Unit else playBuiltin(sound)
        playing = true
        rampTick()
    }

    private fun playFile(f: File): Boolean = runCatching {
        player = MediaPlayer().apply {
            setAudioAttributes(attrs); setDataSource(f.absolutePath); isLooping = true; setVolume(0f, 0f); prepare(); start()
        }
    }.isSuccess

    private fun playBuiltin(sound: String) {
        val idx = when {
            sound == "random" -> (0 until Synth.ALARMS.size).random()
            sound.startsWith("builtin:") -> sound.removePrefix("builtin:").toIntOrNull() ?: 0
            else -> 0
        }
        val pcm = Synth.alarm(idx)
        val t = AudioTrack.Builder().setAudioAttributes(attrs)
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(Synth.RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.size * 4).build()
        t.write(pcm, 0, pcm.size, AudioTrack.WRITE_BLOCKING)
        t.setLoopPoints(0, pcm.size, -1)
        t.setVolume(0f)
        t.play()
        track = t
    }

    private fun volumeNow(): Float {
        val elapsed = SystemClock.elapsedRealtime() - startedAt
        return when (settings.fadeIn) {
            FadeIn.OFF -> 1f
            FadeIn.STANDARD -> VolumeRamp.volumeAt(elapsed).toFloat()
            FadeIn.SLOW -> VolumeRamp.volumeAt(elapsed * 105 / 300).toFloat()
        }
    }

    private fun rampTick() {
        if (!playing) return
        val v = volumeNow()
        track?.setVolume(v)
        player?.setVolume(v, v)
        if (v < 1f) main.postDelayed(::rampTick, 150)
    }

    private fun startVibration() {
        vibrating = true
        vibrator.vibrate(VibrationEffect.createWaveform(Vibration.PATTERN, 0), attrs)
    }

    private fun startGestures() {
        val pickupOn = settings.gesturePickup
        val tapOn = settings.gestureDoubleTap
        if (!pickupOn && !tapOn) return
        val gyro = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        val acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        val pickup = PickupDetector(gyro != null)
        val tap = DoubleTapDetector(System.currentTimeMillis())
        val l = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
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
            track?.setVolume(from * k); player?.setVolume(from * k, from * k)
            main.postDelayed(::step, 10)
        }
        step()
    }

    fun stopSoundOnly() {
        playing = false
        track?.let { runCatching { it.stop() }; it.release() }; track = null
        player?.let { runCatching { it.stop() }; it.release() }; player = null
        focus?.let { am.abandonAudioFocusRequest(it) }; focus = null
        savedVolume?.let { am.setStreamVolume(AudioManager.STREAM_ALARM, it, 0) }; savedVolume = null
    }

    fun stopNow() {
        main.removeCallbacksAndMessages(null)
        gestureListener?.let(sm::unregisterListener); gestureListener = null
        vibrator.cancel(); vibrating = false
        stopSoundOnly()
    }

    fun notPossible() {
        vibrator.vibrate(VibrationEffect.createOneShot(Vibration.NOT_POSSIBLE_MS, VibrationEffect.DEFAULT_AMPLITUDE))
    }
}
