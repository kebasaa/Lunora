package io.github.kebasaa.lunora.core.audio

/**
 * Scores one YAMNet input window: [WINDOW_SAMPLES] samples of 16 kHz mono audio in [-1, 1],
 * returning one score per class-map entry (521). Implemented on Android by the TFLite interpreter.
 */
fun interface YamnetScorer {
    fun score(window: FloatArray): FloatArray
}

/**
 * The open sound classifier (03 §3.5 A) behind [ChunkClassifier]: resample a 10 s chunk to 16 kHz,
 * score 0.96 s windows every 0.48 s, map the AudioSet scores to categories and spread them onto the
 * 92.70 ms event grid. Calibration and fusion with the DSP detector happen in [ScoreFusion].
 */
class YamnetClassifier(
    private val scorer: YamnetScorer,
    private val map: YamnetMap,
    captureRate: Int = NightPipeline.SAMPLE_RATE,
) : ChunkClassifier {
    private val resampler = Resampler(captureRate, SAMPLE_RATE)

    override fun classify(audio: FloatArray, frames: Int): Map<SoundClass, DoubleArray> {
        val pcm = resampler.process(audio)
        val windows = windowStarts(pcm.size).map { start ->
            val w = FloatArray(WINDOW_SAMPLES)
            System.arraycopy(pcm, start, w, 0, minOf(WINDOW_SAMPLES, pcm.size - start))
            map.map(scorer.score(w))
        }
        if (windows.isEmpty()) return emptyMap()
        return windows[0].keys.associateWith { c ->
            YamnetGrid.toFrames(DoubleArray(windows.size) { windows[it].getValue(c) }, frames)
        }
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        /** 0.975 s: YAMNet's 0.96 s patch of 10 ms frames plus the 25 ms STFT window. */
        const val WINDOW_SAMPLES = 15_600
        const val HOP_SAMPLES = 7_680
        const val WINDOW_SECONDS = 0.96
        const val HOP_SECONDS = 0.48

        /** Window start offsets for [n] samples: full windows every hop; one zero-padded window if [n] is shorter. */
        fun windowStarts(n: Int): List<Int> = when {
            n <= 0 -> emptyList()
            n < WINDOW_SAMPLES -> listOf(0)
            else -> (0..(n - WINDOW_SAMPLES) / HOP_SAMPLES).map { it * HOP_SAMPLES }
        }
    }
}

/** Spreads per-window scores (0.96 s windows, 0.48 s hop) onto the 92.70 ms event grid (03 §3.5 A). */
object YamnetGrid {
    /**
     * For each frame, average the windows that cover its centre. Frames past the last window (the
     * chunk tail YAMNet's framing leaves uncovered) take the nearest window.
     */
    fun toFrames(
        windowScores: DoubleArray,
        frames: Int,
        frameSeconds: Double = MelFrontEnd.EVENT_FRAME_SECONDS,
        hopSeconds: Double = YamnetClassifier.HOP_SECONDS,
        windowSeconds: Double = YamnetClassifier.WINDOW_SECONDS,
    ): DoubleArray {
        val n = windowScores.size
        if (n == 0) return DoubleArray(frames)
        return DoubleArray(frames) { i ->
            val c = (i + 0.5) * frameSeconds
            // Windows k with k·hop <= c < k·hop + win.
            val hi = minOf(n - 1, (c / hopSeconds).toInt())
            var lo = hi
            while (lo > 0 && (lo - 1) * hopSeconds + windowSeconds > c) lo--
            if (hi * hopSeconds + windowSeconds <= c) {
                windowScores[hi] // beyond the last window
            } else {
                var s = 0.0
                var k = 0
                for (w in lo..hi) if (w * hopSeconds <= c && c < w * hopSeconds + windowSeconds) { s += windowScores[w]; k++ }
                if (k == 0) windowScores[hi] else s / k
            }
        }
    }
}

/**
 * Combines the DSP detector with the classifier's per-frame scores (03 §3.5): per-category affine
 * calibration `p' = clamp(a·p + b, 0, 1)` on classifier scores, movement = max(DSP, classifier),
 * snoring = max(Y', 0.5·DSP + 0.5·Y'). Without a classifier, only the DSP movement and snore tracks exist.
 */
object ScoreFusion {
    fun fuse(
        frames: Int,
        dspMovement: DoubleArray,
        dspSnore: DoubleArray,
        classifier: Map<SoundClass, DoubleArray>?,
        calibration: Map<SoundClass, Pair<Double, Double>> = emptyMap(),
    ): Map<SoundClass, DoubleArray> {
        fun cal(c: SoundClass, p: Double): Double {
            val (a, b) = calibration[c] ?: (1.0 to 0.0)
            return (a * p + b).coerceIn(0.0, 1.0)
        }
        fun ml(c: SoundClass, i: Int): Double? = classifier?.get(c)?.let { cal(c, it.getOrElse(i) { 0.0 }) }

        val out = LinkedHashMap<SoundClass, DoubleArray>()
        out[SoundClass.MOVEMENT] = DoubleArray(frames) { i -> maxOf(dspMovement[i], ml(SoundClass.MOVEMENT, i) ?: 0.0) }
        out[SoundClass.SNORING] = DoubleArray(frames) { i ->
            val y = ml(SoundClass.SNORING, i)
            if (y == null) dspSnore[i] else maxOf(y, 0.5 * dspSnore[i] + 0.5 * y)
        }
        classifier?.keys?.forEach { c ->
            if (c != SoundClass.MOVEMENT && c != SoundClass.SNORING) out[c] = DoubleArray(frames) { i -> ml(c, i)!! }
        }
        return out
    }
}
