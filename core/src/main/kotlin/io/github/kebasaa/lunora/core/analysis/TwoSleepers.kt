package io.github.kebasaa.lunora.core.analysis

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Works out by itself whether two people were heard in bed. The phone lies on its owner's side, so the other person's
 * movements are quieter and, with distance, duller. Only if a night's movements fall into two clearly separate groups of
 * this kind does the quieter one count less. Otherwise the night is treated as one person's.
 *
 * It can't be exact: a big movement on the far side can sound like a small one nearby.
 */
object TwoSleepers {
    /** What a movement from the far side still counts. */
    const val FAR_WEIGHT = 0.2

    private const val MIN_MOVEMENTS = 40
    private const val MIN_GROUP = 6
    private const val MIN_GROUP_SHARE = 0.1
    /** Two groups must explain this much of the differences in loudness. One person's mostly explain less than 0.75. */
    private const val MIN_EXPLAINED = 0.8
    private const val MIN_QUIETER_DB = 8.0
    private const val MIN_DULLER = 0.08

    class Groups(private val rise: Double, private val riseStep: Double, private val high: Double, private val highStep: Double) {
        /** Whether a movement sounds like the far side, going by loudness and dullness together. */
        fun isFar(m: Movement): Boolean =
            m.rise != null && m.highShare != null && (m.rise - rise) / riseStep + (m.highShare - high) / highStep < 0

        fun weight(m: Movement): Double = if (isFar(m)) FAR_WEIGHT else 1.0
    }

    /** The two groups, or null if this sounds like one person or loudness wasn't stored. */
    fun find(movements: List<Movement>): Groups? {
        val s = movements.filter { it.source == MovementSource.MIC && it.rise != null && it.highShare != null }.sortedBy { it.rise!! }
        val n = s.size
        if (n < MIN_MOVEMENTS) return null
        val rises = s.map { it.rise!! }
        val mean = rises.average()
        val all = rises.sumOf { (it - mean) * (it - mean) }
        val least = max(MIN_GROUP, ceil(n * MIN_GROUP_SHARE).toInt())
        var cut = 0
        var between = 0.0
        var sum = 0.0
        for (k in 1..n - least) {
            sum += rises[k - 1]
            if (k < least) continue
            val d = (mean * n - sum) / (n - k) - sum / k
            val b = k.toDouble() * (n - k) / n * d * d
            if (b > between) { between = b; cut = k }
        }
        if (cut == 0 || between < MIN_EXPLAINED * all) return null
        val far = s.subList(0, cut)
        val near = s.subList(cut, n)
        val farRise = far.map { it.rise!! }.average()
        val nearRise = near.map { it.rise!! }.average()
        val farHigh = far.map { it.highShare!! }.average()
        val nearHigh = near.map { it.highShare!! }.average()
        val error = sqrt(squaredError(far.map { it.highShare!! }) + squaredError(near.map { it.highShare!! }))
        if (nearRise - farRise < MIN_QUIETER_DB || nearHigh - farHigh < max(MIN_DULLER, 3 * error)) return null
        return Groups((farRise + nearRise) / 2, nearRise - farRise, (farHigh + nearHigh) / 2, nearHigh - farHigh)
    }

    /** Movements with those of the far side reduced. */
    fun weigh(movements: List<Movement>, groups: Groups): List<Movement> = movements.map { it.copy(intensity = it.intensity * groups.weight(it)) }

    /** Squared standard error of the mean. */
    private fun squaredError(x: List<Double>): Double {
        val m = x.average()
        return x.sumOf { (it - m) * (it - m) } / x.size / x.size
    }
}
