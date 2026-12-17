package io.github.kebasaa.lunora.core.alarm

import kotlin.math.abs
import kotlin.math.sqrt

/** Snooze gestures (05 §6.3). Detectors work on 40 Hz samples in 500 ms buffers. */
class PickupDetector(private val gyro: Boolean) {
    private val xs = ArrayList<Double>(); private val ys = ArrayList<Double>(); private val zs = ArrayList<Double>()

    /** Gyroscope values are rad/s; accelerometer values are m/s². Returns true when a pick-up is detected. */
    fun push(x: Double, y: Double, z: Double): Boolean {
        xs += x; ys += y; zs += z
        if (xs.size < 20) return false
        val hit = if (gyro) {
            val rotX = Math.toDegrees(xs.sum() * 0.025)
            val dy = Math.toDegrees(abs(ys.first() - ys.average()))
            abs(rotX) > 25 && dy > 25
        } else {
            abs(ys.first() - ys.average()) > 2 && abs(zs.first() - zs.average()) > 2
        }
        xs.clear(); ys.clear(); zs.clear()
        return hit
    }
}

/** Double-tap on the phone body: two energy spikes 100..300 ms apart, ignored during the first 2 s and while vibrating. */
class DoubleTapDetector(private val startMs: Long) {
    private var prev: DoubleArray? = null
    private var lastTapMs = Long.MIN_VALUE / 2

    fun push(x: Double, y: Double, z: Double, tMs: Long, vibrating: Boolean): Boolean {
        val p = prev
        prev = doubleArrayOf(x, y, z)
        if (p == null) return false
        val e = sqrt((x - p[0]) * (x - p[0]) + (y - p[1]) * (y - p[1]) + (z - p[2]) * (z - p[2]))
        if (tMs - startMs < 2_000 || vibrating || e < TAP) return false
        val dt = tMs - lastTapMs
        lastTapMs = tMs
        return dt in 100..300
    }

    companion object { const val TAP = 0.5 * 9.80665; const val QUIET = 0.15 * 9.80665 }
}
