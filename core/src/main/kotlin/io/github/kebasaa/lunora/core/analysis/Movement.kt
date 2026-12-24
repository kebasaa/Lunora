package io.github.kebasaa.lunora.core.analysis

import io.github.kebasaa.lunora.core.alarm.MovementEvent
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sqrt

@Serializable
enum class MovementSource { MIC, ACCEL }

/**
 * A stored movement (one per 60 s window for the accelerometer, one per sound event for the microphone). [rise] and
 * [highShare] say how loud and how bright a heard one was, see SoundEvent; nights of version 0.1 don't have them.
 */
@Serializable
data class Movement(
    val timeMs: Long, val intensity: Double, val delayed: Boolean = false, val source: MovementSource = MovementSource.MIC,
    val rise: Double? = null, val highShare: Double? = null,
)

/**
 * Accelerometer movement detector (04 §1.2). Feed samples in g at 40 Hz. Emits live events for the smart alarm
 * and aggregates the stored stream (max one per 60 s window, delayed wins).
 */
class AccelMovementDetector(calibration: Double? = null) {
    val moveThreshold = (calibration ?: DEFAULT_CALIBRATION) * 1.8
    private val rotThreshold = exp((moveThreshold - 0.327) / 0.043) * (if (moveThreshold < 0.04) 2.1 else 1.0)

    private var prev: DoubleArray? = null
    private var ref: DoubleArray? = null
    private var count = 0L
    private val blockSum = DoubleArray(3)
    private var blockN = 0
    private var prevBlockMean: DoubleArray? = null
    private var lastMovementMs = Long.MIN_VALUE / 2
    private var lastNewMs = Long.MIN_VALUE / 2

    // Storage aggregation
    private var windowStart = Long.MIN_VALUE
    private var windowIntensity: Double? = null
    private var windowDelayed = false
    val stored = ArrayList<Movement>()

    // Calibration: quietest minute after 11 min.
    private var sessionStartMs: Long? = null
    private var calMinuteStart = 0L
    private var calMinuteMax = 0.0
    var quietestMinuteMax: Double? = null
        private set

    /** Returns a live event when this sample is a movement. */
    fun push(x: Double, y: Double, z: Double, tMs: Long): MovementEvent? {
        if (sessionStartMs == null) { sessionStartMs = tMs; calMinuteStart = tMs + 660_000 }
        val v = doubleArrayOf(x, y, z)
        val p = prev ?: v
        if (count % 100 == 0L) ref = v
        val d1 = dist(v, p)
        val d2 = dist(v, ref!!)
        prev = v
        count++
        val dMax = max(d1, d2)
        var out: MovementEvent? = null
        if (dMax > moveThreshold) out = movement(tMs, dMax, delayed = false)
        calibrate(tMs, if (dMax > moveThreshold) dMax else d1)

        for (i in 0..2) blockSum[i] += v[i]
        blockN++
        if (blockN == 400) {
            val m = DoubleArray(3) { blockSum[it] / 400 }
            prevBlockMean?.let { pm ->
                val diff = (0..2).maxOf { abs(m[it] - pm[it]) }
                if (diff > rotThreshold && out == null) out = movement(tMs, diff, delayed = true)
            }
            prevBlockMean = m
            blockSum.fill(0.0); blockN = 0
        }
        return out
    }

    private fun movement(tMs: Long, intensity: Double, delayed: Boolean): MovementEvent {
        val isNew = tMs - lastMovementMs > 10_000
        if (isNew) lastNewMs = tMs
        lastMovementMs = tMs
        aggregate(tMs, intensity, delayed)
        return MovementEvent(tMs, intensity, isNew = isNew, inProgress = !isNew, isDelayed = delayed)
    }

    private fun aggregate(tMs: Long, intensity: Double, delayed: Boolean) {
        val w = tMs - tMs % 60_000
        if (w != windowStart) { flushWindow(); windowStart = w; windowDelayed = false; windowIntensity = null }
        if (delayed) { windowDelayed = true; windowIntensity = intensity }
        else if (!windowDelayed) windowIntensity = intensity
    }

    private fun flushWindow() {
        val i = windowIntensity ?: return
        stored += Movement(windowStart, i, windowDelayed, MovementSource.ACCEL)
        windowIntensity = null
    }

    /** Flush at session end and return all stored movements. */
    fun finish(): List<Movement> { flushWindow(); return stored }

    private fun calibrate(tMs: Long, intensity: Double) {
        if (tMs < calMinuteStart) return
        if (tMs - calMinuteStart <= 60_000) { calMinuteMax = max(calMinuteMax, intensity); return }
        quietestMinuteMax = quietestMinuteMax?.let { minOf(it, calMinuteMax) } ?: calMinuteMax
        calMinuteMax = 0.0
        calMinuteStart = tMs + 61_000 // wait more than 60 s, then repeat
    }

    companion object {
        const val DEFAULT_CALIBRATION = 0.0396
        const val GRAVITY = 9.80665

        /** New calibration after a ≥ 2 h session (Lunora makes it effective): min(previous, quietest), bounded. */
        fun updatedCalibration(previous: Double?, quietest: Double?, sessionMs: Long): Double? {
            if (quietest == null || sessionMs < 2 * 3_600_000L) return previous
            return minOf(previous ?: quietest, quietest).coerceIn(0.005, 0.2)
        }

        private fun dist(a: DoubleArray, b: DoubleArray): Double {
            val dx = a[0] - b[0]; val dy = a[1] - b[1]; val dz = a[2] - b[2]
            return sqrt(dx * dx + dy * dy + dz * dz)
        }
    }
}

/** Sound movement event → movement (04 §1.1): intensity = confidence × duration. */
fun soundMovement(startMs: Long, endMs: Long, confidence: Double) =
    Movement(startMs, confidence * (endMs - startMs) / 1000.0, false, MovementSource.MIC)
