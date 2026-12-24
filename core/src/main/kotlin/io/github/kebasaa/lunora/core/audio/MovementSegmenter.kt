package io.github.kebasaa.lunora.core.audio

/**
 * Turns frame-wise movement likelihoods into movements (03 §3.2): short pauses belong to the same movement, very short
 * sounds are dropped, and so is anything that only was a change of the background noise.
 */
class MovementSegmenter(private val detector: String = "dsp") {
    private class Frame(val tMs: Long, val p: Double, val rise: Double, val excess: Double, val excessHigh: Double)

    private val open = ArrayList<Frame>()

    /** [tMs] is the frame's start. Returns a finished movement, if any. */
    fun push(p: Double, tMs: Long, rise: Double, excess: Double, excessHigh: Double, jumpFrames: Int = 0): SoundEvent? {
        if (jumpFrames > 0) {
            // The sound that led here was the new background; only what came before it can be a movement.
            val from = tMs - (jumpFrames * FRAME_MS).toLong()
            open.removeAll { it.tMs >= from }
            return close()
        }
        val done = if (open.isNotEmpty() && (tMs - open.last().tMs > MERGE_GAP_MS || tMs - open.first().tMs > MAX_MS)) close() else null
        if (p > 0.5) open += Frame(tMs, p, rise, excess, excessHigh)
        return done
    }

    /** Close an open movement at session end. */
    fun flush(): SoundEvent? = close()

    private fun close(): SoundEvent? {
        val f = ArrayList(open)
        open.clear()
        if (f.size < MIN_FRAMES) return null
        val rises = f.map { it.rise }.sorted()
        // Bedding never sounds the same for seconds; a hum that comes and goes does.
        if (f.size >= STEADY_FRAMES && rises[rises.size * 9 / 10] - rises[rises.size / 10] < DspDetector.STEADY_DB) return null
        val start = f.first().tMs
        val end = f.last().tMs + FRAME_MS.toLong()
        // Pauses count as 0, so confidence × duration is the time spent moving.
        val seconds = f.sumOf { it.p } * MelFrontEnd.EVENT_FRAME_SECONDS
        val excess = f.sumOf { it.excess }
        return SoundEvent(
            SoundClass.MOVEMENT, start, end, seconds * 1000 / (end - start), detector,
            rise = rises[rises.size * 8 / 10], highShare = if (excess > 0) f.sumOf { it.excessHigh } / excess else null,
        )
    }

    companion object {
        private val FRAME_MS = MelFrontEnd.EVENT_FRAME_SECONDS * 1000
        /** About half a second of movement in total. */
        const val MIN_FRAMES = 5
        const val MERGE_GAP_MS = 3_000L
        const val MAX_MS = 60_000L
        private const val STEADY_FRAMES = 22
    }
}
