package io.github.kebasaa.lunora.core.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/** The class map shipped with the app's model (app/src/main/assets/yamnet), passed in by core/build.gradle.kts. */
private val shippedNames: List<String> by lazy {
    val dir = System.getProperty("lunora.yamnetDir") ?: "../app/src/main/assets/yamnet"
    YamnetMap.parseClassMap(File(dir, "yamnet_class_map.csv").readText())
}

private fun scores(vararg set: Pair<String, Float>): FloatArray {
    val s = FloatArray(shippedNames.size)
    for ((n, v) in set) s[shippedNames.indexOf(n).also { require(it >= 0) { n } }] = v
    return s
}

class YamnetMapTest {
    private val map = YamnetMap(shippedNames)

    @Test fun classMapParsesWithQuotedNames() {
        assertEquals(521, shippedNames.size)
        assertEquals("Speech", shippedNames[0])
        assertEquals("Child speech, kid speaking", shippedNames[1])
        assertEquals("Snoring", shippedNames[38])
        assertEquals("Cough", shippedNames[42])
    }

    @Test fun parseRejectsOtherFiles() {
        assertThrows(IllegalArgumentException::class.java) { YamnetMap.parseClassMap("a,b,c\n0,x,y\n") }
        assertThrows(IllegalArgumentException::class.java) { YamnetMap.parseClassMap("index,mid,display_name\n1,/m/x,Speech\n") }
    }

    @Test fun everySpecClassResolvesAgainstShippedMap() {
        // Spot-check the spec table (03 §3.5 A) by name.
        fun names(c: SoundClass) = map.indicesOf(c).map { shippedNames[it] }.toSet()
        assertEquals(setOf("Snoring", "Snort"), names(SoundClass.SNORING))
        assertEquals(setOf("Cough"), names(SoundClass.COUGHING))
        assertEquals(setOf("Speech", "Conversation", "Narration, monologue", "Whispering"), names(SoundClass.TALKING))
        assertEquals(setOf("Baby cry, infant cry", "Crying, sobbing", "Whimper"), names(SoundClass.BABY))
        assertEquals(setOf("Breathing", "Gasp", "Wheeze", "Pant"), names(SoundClass.BREATHING))
        assertEquals(setOf("Sneeze"), names(SoundClass.SNEEZING))
        assertEquals(setOf("Throat clearing"), names(SoundClass.THROAT_CLEARING))
        assertEquals(setOf("Hum", "Mains hum", "Static", "Buzz"), names(SoundClass.ELECTRIC))
        assertEquals(setOf("Vehicle", "Car", "Traffic noise, roadway noise"), names(SoundClass.TRAFFIC))
        assertEquals(setOf("Water", "Rain", "Wind"), names(SoundClass.WATER_WIND))
        assertEquals(setOf("Stomach rumble", "Burping, eructation", "Fart"), names(SoundClass.DIGESTIVE))
        assertEquals(setOf("Rustle"), names(SoundClass.MOVEMENT))
        // Group maxima over AudioSet subtrees.
        val music = names(SoundClass.MUSIC)
        assertTrue("Music" in music && "Guitar" in music && "Scary music" in music && "Wind" !in music)
        val animals = names(SoundClass.ANIMALS)
        assertTrue(listOf("Dog", "Bark", "Cat", "Meow", "Bird", "Chirp, tweet").all { it in animals })
        assertFalse("Horse" in animals)
        // Not produced by YAMNet.
        assertEquals(0, map.indicesOf(SoundClass.SLEEP_TALKING).size)
    }

    @Test fun groupsAreDisjointAndOtherTakesTheRest() {
        val all = SoundClass.entries.filter { it != SoundClass.OTHER }.flatMap { map.indicesOf(it).asList() }
        assertEquals(all.size, all.toSet().size)
        val other = map.indicesOf(SoundClass.OTHER).map { shippedNames[it] }.toSet()
        assertTrue("Doorbell" in other && "Laughter" in other)
        assertFalse("Silence" in other || "Inside, small room" in other || "Snoring" in other)
    }

    @Test fun categoryIsMaxOverItsGroup() {
        val m = map.map(scores("Speech" to 0.3f, "Whispering" to 0.7f, "Snort" to 0.2f, "Snoring" to 0.4f, "Bark" to 0.6f))
        assertEquals(0.7, m.getValue(SoundClass.TALKING), 1e-6)
        assertEquals(0.4, m.getValue(SoundClass.SNORING), 1e-6)
        assertEquals(0.6, m.getValue(SoundClass.ANIMALS), 1e-6)
        assertEquals(0.0, m.getValue(SoundClass.COUGHING), 1e-6)
        assertEquals(0.0, m.getValue(SoundClass.OTHER), 1e-6)
    }

    @Test fun otherOnlyWhenNoCategoryFired() {
        assertEquals(0.8, map.map(scores("Doorbell" to 0.8f, "Cough" to 0.3f)).getValue(SoundClass.OTHER), 1e-6)
        assertEquals(0.0, map.map(scores("Doorbell" to 0.8f, "Cough" to 0.5f)).getValue(SoundClass.OTHER), 1e-6)
        assertEquals(0.0, map.map(scores("Doorbell" to 0.5f)).getValue(SoundClass.OTHER), 1e-6) // must exceed 0.5
        assertEquals(0.0, map.map(scores("Silence" to 0.99f)).getValue(SoundClass.OTHER), 1e-6)
    }

    @Test fun missingOrRenamedClassFailsLoudly() {
        val renamed = shippedNames.map { if (it == "Snoring") "Snore" else it }
        val e = assertThrows(IllegalArgumentException::class.java) { YamnetMap(renamed) }
        assertTrue(e.message!!.contains("Snoring"))
        assertThrows(IllegalArgumentException::class.java) { map.map(FloatArray(10)) }
    }
}

class YamnetGridTest {
    private val f = MelFrontEnd.EVENT_FRAME_SECONDS

    @Test fun framesAverageTheWindowsCoveringTheirCentre() {
        // Windows: [0, .96) = 0, [.48, 1.44) = 1, [.96, 1.92) = 0.
        val p = YamnetGrid.toFrames(doubleArrayOf(0.0, 1.0, 0.0), 30)
        for (i in 0 until 30) {
            val c = (i + 0.5) * f
            val expected = when {
                c < 0.48 -> 0.0 // only window 0
                c < 1.44 -> 0.5 // two windows, one of them window 1
                else -> 0.0     // window 2 alone, then the tail beyond it
            }
            assertEquals("frame $i (centre $c)", expected, p[i], 1e-12)
        }
    }

    @Test fun tailBeyondLastWindowTakesNearest() {
        val p = YamnetGrid.toFrames(doubleArrayOf(0.2, 0.9), 108)
        assertEquals(0.9, p[107], 1e-12)
        assertEquals(0.2, p[0], 1e-12)
    }

    @Test fun noWindowsGiveZeros() {
        assertArrayEquals(DoubleArray(5), YamnetGrid.toFrames(DoubleArray(0), 5), 0.0)
    }
}

class ResamplerTest {
    private val rs = Resampler(44_100, 16_000)

    private fun sine(hz: Double, n: Int) = FloatArray(n) { sin(2 * PI * hz * it / 44_100).toFloat() }
    private fun rms(x: FloatArray, from: Int, to: Int) = sqrt((from until to).sumOf { x[it].toDouble() * x[it] } / (to - from))

    @Test fun lengthFollowsTheRatio() {
        assertEquals(16_000, rs.outputLength(44_100))
        val chunk = MelFrontEnd.CHUNK_MEL_FRAMES * MelFrontEnd.HOP + MelFrontEnd.N_FFT - MelFrontEnd.HOP
        assertEquals(chunk.toLong() * 160 / 441, rs.outputLength(chunk).toLong())
    }

    @Test fun passbandKeptStopbandRemoved() {
        val n = 44_100
        val pass = rs.process(sine(1_000.0, n))
        assertEquals(1 / sqrt(2.0), rms(pass, 500, pass.size - 500), 0.01)
        // 12 kHz would alias to 4 kHz at 16 kHz; it must be filtered out.
        val stop = rs.process(sine(12_000.0, n))
        assertTrue("alias rms ${rms(stop, 500, stop.size - 500)}", rms(stop, 500, stop.size - 500) < 0.005)
    }

    @Test fun dcIsUnityAndPhaseIsAligned() {
        val out = rs.process(FloatArray(4_410) { 0.25f })
        for (i in 100 until out.size - 100) assertEquals(0.25, out[i].toDouble(), 1e-4)
        // A 50 Hz sine keeps its timing: output sample j is input time j/16000 s.
        val s = rs.process(sine(50.0, 44_100))
        for (j in 1_000 until 1_100) assertEquals(sin(2 * PI * 50 * j / 16_000), s[j].toDouble(), 2e-3)
    }
}

class YamnetClassifierTest {
    private val frames = MelFrontEnd.EVENT_FRAMES_PER_CHUNK
    private val chunkSamples = MelFrontEnd.CHUNK_MEL_FRAMES * MelFrontEnd.HOP + MelFrontEnd.N_FFT

    @Test fun windowsCoverTheChunk() {
        val starts = YamnetClassifier.windowStarts(Resampler(44_100, 16_000).outputLength(chunkSamples))
        assertEquals(19, starts.size)
        assertEquals(0, starts.first())
        assertEquals(18 * YamnetClassifier.HOP_SAMPLES, starts.last())
        assertEquals(listOf(0), YamnetClassifier.windowStarts(1_000))
        assertTrue(YamnetClassifier.windowStarts(0).isEmpty())
    }

    @Test fun loudSecondHalfIsLabelledOnTheGrid() {
        // Fake model: "Snoring" scores the window's RMS (×2), "Speech" stays low.
        val snore = shippedNames.indexOf("Snoring")
        var calls = 0
        val clf = YamnetClassifier({ w ->
            calls++
            assertEquals(YamnetClassifier.WINDOW_SAMPLES, w.size)
            FloatArray(shippedNames.size).also { it[snore] = (2 * sqrt(w.sumOf { v -> v.toDouble() * v } / w.size)).toFloat().coerceAtMost(1f) }
        }, YamnetMap(shippedNames))
        val half = chunkSamples / 2
        val audio = FloatArray(chunkSamples) { if (it < half) 0f else 0.5f * sin(2 * PI * 120 * it / 44_100).toFloat() }
        val out = clf.classify(audio, frames)
        assertEquals(19, calls)
        val p = out.getValue(SoundClass.SNORING)
        assertEquals(frames, p.size)
        assertTrue("start ${p[2]}", p[2] < 0.05)
        assertTrue("end ${p[frames - 3]}", p[frames - 3] > 0.6)
        assertTrue(out.getValue(SoundClass.TALKING).all { it == 0.0 })
        assertEquals(0.0, out.getValue(SoundClass.OTHER).max(), 0.0)
    }
}

class ScoreFusionTest {
    private val n = 4
    private val move = doubleArrayOf(0.1, 0.9, 0.0, 0.3)
    private val snore = doubleArrayOf(0.8, 0.2, 0.0, 1.0)

    @Test fun dspOnlyWithoutClassifier() {
        val f = ScoreFusion.fuse(n, move, snore, null)
        assertEquals(setOf(SoundClass.MOVEMENT, SoundClass.SNORING), f.keys)
        assertArrayEquals(move, f.getValue(SoundClass.MOVEMENT), 0.0)
        assertArrayEquals(snore, f.getValue(SoundClass.SNORING), 0.0)
    }

    @Test fun movementIsMaxOfBoth() {
        val ml = mapOf(SoundClass.MOVEMENT to doubleArrayOf(0.5, 0.1, 0.0, 0.2))
        assertArrayEquals(doubleArrayOf(0.5, 0.9, 0.0, 0.3), ScoreFusion.fuse(n, move, snore, ml).getValue(SoundClass.MOVEMENT), 1e-12)
    }

    @Test fun snoringFollowsTheFusionFormula() {
        val y = doubleArrayOf(0.2, 0.4, 0.0, 0.8)
        val f = ScoreFusion.fuse(n, move, snore, mapOf(SoundClass.SNORING to y)).getValue(SoundClass.SNORING)
        // max(Y, 0.5·dsp + 0.5·Y), and the classifier's score isn't raised.
        assertArrayEquals(doubleArrayOf(0.5, 0.4, 0.0, 0.9), f, 1e-12)
    }

    @Test fun dspAloneCannotPushSnoringOverThreshold() {
        // With a classifier present, DSP can at most average with YAMNet's score.
        val f = ScoreFusion.fuse(1, doubleArrayOf(0.0), doubleArrayOf(1.0), mapOf(SoundClass.SNORING to doubleArrayOf(0.0)))
        assertEquals(0.5, f.getValue(SoundClass.SNORING)[0], 1e-12)
    }

    @Test fun otherClassesAreCalibratedAndClamped() {
        val ml = mapOf(SoundClass.TALKING to doubleArrayOf(0.2, 0.6, 1.0, 0.0), SoundClass.COUGHING to doubleArrayOf(0.5, 0.5))
        val cal = mapOf(SoundClass.TALKING to (2.0 to -0.1))
        val f = ScoreFusion.fuse(n, move, snore, ml, cal)
        assertArrayEquals(doubleArrayOf(0.3, 1.0, 1.0, 0.0), f.getValue(SoundClass.TALKING), 1e-12)
        assertArrayEquals(doubleArrayOf(0.5, 0.5, 0.0, 0.0), f.getValue(SoundClass.COUGHING), 1e-12) // short array padded with 0
        // A classifier map without snoring leaves the DSP snore track as is.
        assertArrayEquals(snore, f.getValue(SoundClass.SNORING), 0.0)
    }
}

class PipelineClassifierTest {
    private fun run(classifier: ChunkClassifier?): List<SoundEvent> {
        val events = ArrayList<SoundEvent>()
        val pipe = NightPipeline(0, 7.19, object : PipelineListener {
            override fun onSoundEvent(e: SoundEvent) { events += e }
        }, classifier = classifier, clipsAllowed = { false })
        val frame = FloatArray(4410) { (sin(it * 0.37) * 1e-3).toFloat() }
        for (f in 0 until 250) pipe.frame(frame, frame.size, f * 100L, f * 100L + 100)
        pipe.finish(25_000)
        return events
    }

    @Test fun classifierTalkingBecomesEventsTaggedYamnet() {
        var calls = 0
        val events = run { _, frames ->
            calls++
            mapOf(SoundClass.TALKING to DoubleArray(frames) { if (it in 20..40) 0.9 else 0.0 })
        }
        assertEquals(3, calls) // two full chunks plus the partial one at finish
        val talk = events.filter { it.cls == SoundClass.TALKING }
        assertEquals(3, talk.size) // frames 20..40 of each chunk, the partial one included
        assertTrue(talk.all { it.detector == "yamnet" && abs(it.durationS - 21 * MelFrontEnd.EVENT_FRAME_SECONDS) < 0.2 })
    }

    /** Snores found when noise bursts of a second start at [burstsAt], and the classifier calls [snoring] frames snoring. */
    private fun snores(burstsAt: List<Int>, snoring: (loud: Boolean, frame: Int) -> Boolean = { loud, _ -> loud }): List<SoundEvent> {
        val events = ArrayList<SoundEvent>()
        val pipe = NightPipeline(0, 7.19, object : PipelineListener {
            override fun onSoundEvent(e: SoundEvent) { if (e.cls == SoundClass.SNORING) events += e }
        }, classifier = { audio, frames ->
            val per = MelFrontEnd.HOP * MelFrontEnd.MEL_PER_EVENT_FRAME
            mapOf(SoundClass.SNORING to DoubleArray(frames) { i ->
                val loud = (i * per until minOf(audio.size, (i + 1) * per)).any { abs(audio[it]) > 0.02f }
                if (snoring(loud, i)) 0.9 else 0.0
            })
        }, clipsAllowed = { false })
        val r = kotlin.random.Random(3)
        for (f in 0 until 600) {
            val amp = if (f / 10 in burstsAt) 0.1 else 0.001
            pipe.frame(FloatArray(4410) { (r.nextDouble(-1.0, 1.0) * amp).toFloat() }, 4410, f * 100L, f * 100L + 100)
        }
        pipe.finish(60_000)
        return events
    }

    @Test fun onlyRhythmicSnoresCount() {
        assertEquals(3, snores(listOf(31, 35, 39)).size)
        assertEquals(5, snores(listOf(23, 27, 31, 35, 39)).size)
        assertEquals(0, snores(listOf(31)).size)
        assertEquals(0, snores(listOf(31, 35)).size)
        assertEquals("no rhythm", 0, snores(listOf(21, 24, 31, 50)).size)
    }

    @Test fun noiseAloneIsNoSnoring() {
        assertEquals(0, snores(emptyList()).size)
        // Even if the classifier hears something every few seconds: nothing stands out.
        assertEquals(0, snores(emptyList()) { _, i -> i % 40 < 12 }.size)
    }

    @Test fun failingClassifierFallsBackToDsp() {
        val events = run { _, _ -> error("model crashed") }
        // The night goes on; no classifier-only event appears.
        assertNull(events.firstOrNull { it.detector == "yamnet" })
    }

    @Test fun detectorLabels() {
        assertEquals("dsp", NightPipeline.detectorOf(SoundClass.SNORING, false))
        assertEquals("yamnet+dsp", NightPipeline.detectorOf(SoundClass.MOVEMENT, true))
        assertEquals("yamnet+dsp-v2", NightPipeline.detectorOf(SoundClass.SNORING, true))
        assertEquals("yamnet", NightPipeline.detectorOf(SoundClass.COUGHING, true))
    }
}
