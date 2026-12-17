package io.github.kebasaa.lunora.tracking

import android.annotation.SuppressLint
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** 100 ms microphone frames (03 §1) with drift-corrected timestamps, handed over through a bounded queue. */
class AudioCapture(private val onFrame: (FloatArray, Int, Long, Long) -> Unit) {
    class Frame(val x: FloatArray, val n: Int, val startMs: Long, val endMs: Long)

    @Volatile private var running = false
    private var reader: Thread? = null
    private var worker: Thread? = null
    private val queue = ArrayBlockingQueue<Frame>(64)
    @Volatile var dropouts = 0L
        private set
    @Volatile var frames = 0L
        private set
    var usedFloat = false
        private set

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        val rate = 44_100
        val frame = 4_410
        var enc = AudioFormat.ENCODING_PCM_FLOAT
        var min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, enc)
        var rec: AudioRecord? = null
        if (min > 0) rec = runCatching {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO, enc, maxOf(2 * min, 4 * frame))
        }.getOrNull()?.takeIf { it.state == AudioRecord.STATE_INITIALIZED }
        if (rec == null) {
            enc = AudioFormat.ENCODING_PCM_16BIT
            min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, enc)
            rec = runCatching {
                AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO, enc, maxOf(2 * min, 2 * frame))
            }.getOrNull()?.takeIf { it.state == AudioRecord.STATE_INITIALIZED } ?: return false
        }
        usedFloat = enc == AudioFormat.ENCODING_PCM_FLOAT
        running = true
        val r = rec
        reader = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            r.startRecording()
            val f = FloatArray(frame)
            val s = ShortArray(frame)
            var anchorMs = System.currentTimeMillis()
            var samples = 0L
            var lastCheck = anchorMs
            while (running) {
                var got = 0
                while (got < frame && running) {
                    val n = if (usedFloat) r.read(f, got, frame - got, AudioRecord.READ_BLOCKING)
                    else r.read(s, got, frame - got).also { k -> for (i in 0 until maxOf(k, 0)) f[got + i] = s[got + i] / 32767f }
                    if (n <= 0) { Thread.sleep(20); continue }
                    got += n
                }
                if (!running) break
                val start = anchorMs + samples * 1000 / rate
                samples += frame
                val end = anchorMs + samples * 1000 / rate
                val now = System.currentTimeMillis()
                if (now - lastCheck >= 60_000) {
                    lastCheck = now
                    if (abs(now - end) > 500) { anchorMs = now - samples * 1000 / rate }
                }
                frames++
                if (!queue.offer(Frame(f.copyOf(), frame, start, end))) dropouts++
            }
            runCatching { r.stop() }
            r.release()
        }, "lunora-audio").apply { start() }
        worker = Thread({
            while (running || queue.isNotEmpty()) {
                val fr = queue.poll(500, TimeUnit.MILLISECONDS) ?: continue
                runCatching { onFrame(fr.x, fr.n, fr.startMs, fr.endMs) }
            }
        }, "lunora-analysis").apply { start() }
        return true
    }

    fun stop() {
        running = false
        reader?.join(2_000)
        worker?.join(5_000)
    }
}

/** 40 Hz accelerometer without batching (04 §1.2), with a 5 s watchdog and a 60 s retry when no sensor exists. */
class AccelCapture(
    private val sm: SensorManager,
    private val onSample: (Double, Double, Double, Long) -> Unit,
    private val onError: (String) -> Unit = {},
) : SensorEventListener {
    private val thread = HandlerThread("lunora-sensor").apply { start() }
    private val handler = Handler(thread.looper)
    private var sensor: Sensor? = null
    @Volatile private var lastSampleMs = 0L
    private var reRegistered = false
    private var running = false

    fun start() {
        running = true
        register()
        handler.postDelayed(::watchdog, 5_000)
    }

    private fun register() {
        sensor = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: sm.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
        val s = sensor
        if (s == null) { handler.postDelayed({ if (running) register() }, 60_000); return }
        sm.registerListener(this, s, 25_000, 0, handler)
        lastSampleMs = System.currentTimeMillis()
    }

    private fun watchdog() {
        if (!running) return
        if (sensor != null && System.currentTimeMillis() - lastSampleMs > 5_000) {
            if (!reRegistered) { reRegistered = true; sm.unregisterListener(this); register() } else onError("accelerometer stopped")
        }
        handler.postDelayed(::watchdog, 5_000)
    }

    override fun onSensorChanged(e: SensorEvent) {
        val now = System.currentTimeMillis()
        lastSampleMs = now
        val g = SensorManager.GRAVITY_EARTH.toDouble()
        onSample(e.values[0] / g, e.values[1] / g, e.values[2] / g, now)
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    fun stop() {
        running = false
        sm.unregisterListener(this)
        handler.removeCallbacksAndMessages(null)
        thread.quitSafely()
    }
}
