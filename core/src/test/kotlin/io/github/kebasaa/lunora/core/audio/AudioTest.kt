package io.github.kebasaa.lunora.core.audio

import io.github.kebasaa.lunora.core.alarm.MovementEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

class FrontEndTest {
    @Test fun fftFindsSineBin() {
        val n = 1024
        val fft = Fft(n)
        val re = DoubleArray(n) { sin(2 * PI * 37 * it / n) }
        val im = DoubleArray(n)
        fft.transform(re, im)
        val mags = DoubleArray(n / 2) { re[it] * re[it] + im[it] * im[it] }
        assertEquals(37, mags.indices.maxBy { mags[it] })
    }

    @Test fun melFramesAndLevels() {
        val fe = MelFrontEnd()
        val frames = ArrayList<MelFrame>()
        val r = Random(1)
        val quiet = FloatArray(44_100) { (r.nextDouble(-1.0, 1.0) * 0.001).toFloat() }
        val loud = FloatArray(44_100) { (r.nextDouble(-1.0, 1.0) * 0.3).toFloat() }
        fe.process(quiet) { frames += it }
        val nQuiet = frames.size
        fe.process(loud) { frames += it }
        // One frame per hop once the reflect padding is in place.
        assertEquals(44_100 / MelFrontEnd.HOP, nQuiet, 2)
        val q = frames.subList(5, nQuiet - 5).map { it.splDb }.average()
        val l = frames.subList(nQuiet + 10, frames.size).map { it.splDb }.average()
        assertTrue("loud $l should exceed quiet $q by > 40 dB", l - q > 40)
    }

    @Test fun silenceIsMinus100() {
        val fe = MelFrontEnd()
        var last: MelFrame? = null
        fe.process(FloatArray(8192)) { last = it }
        assertEquals(-100f, last!!.logMel[10])
        assertEquals(0f, last!!.splDb)
    }

    @Test fun slaneyMelScaleRoundTrips() {
        for (f in listOf(100.0, 999.0, 1000.0, 5000.0, 22050.0)) assertEquals(f, MelFrontEnd.melToHz(MelFrontEnd.hzToMel(f)), 1e-6)
        assertEquals(15.0, MelFrontEnd.hzToMel(1000.0), 1e-9)
    }

    private fun assertEquals(expected: Int, actual: Int, tol: Int) = assertTrue("$actual vs $expected", abs(expected - actual) <= tol)
}

class EventLogicTest {
    @Test fun trackerNeedsTwoFramesEachWay() {
        val t = EventTracker(SoundClass.SNORING)
        val p = listOf(0.2, 0.6, 0.4, 0.7, 0.8, 0.9, 0.4, 0.6, 0.3, 0.2, 0.1)
        val out = p.mapIndexedNotNull { i, v -> t.push(v, i * 100L) }
        assertEquals(1, out.size)
        val e = out[0]
        assertEquals(400L, e.startMs)
        assertEquals(900L, e.endMs)
        assertEquals((0.7 + 0.8 + 0.9 + 0.4 + 0.6 + 0.3) / 6, e.meanConf, 1e-9)
    }

    @Test fun chunkEventsMajorityAndGate() {
        val p = doubleArrayOf(0.0, 0.9, 0.0, 0.9, 0.9, 0.9, 0.0, 0.0)
        val ev = ChunkEvents.extract(SoundClass.TALKING, p, 0, 100.0)
        assertEquals(1, ev.size)
        assertEquals(200L, ev[0].startMs)
        assertTrue(ChunkEvents.extract(SoundClass.SNORING, p, 0, 100.0, weak = 0.4).isEmpty())
    }

    @Test fun movementRoutingNeedsOneSecondGap() {
        val r = EventRouter()
        assertTrue(r.route(SoundEvent(SoundClass.MOVEMENT, 0, 1000, 0.8)))
        assertTrue(!r.route(SoundEvent(SoundClass.MOVEMENT, 1200, 1900, 0.8)))
        assertTrue(r.route(SoundEvent(SoundClass.MOVEMENT, 1500, 2100, 0.8)))
        assertEquals(2, r.counts[SoundClass.MOVEMENT])
    }

    @Test fun scoreIsConfidenceTimesDuration() {
        assertEquals(2.4, SoundEvent(SoundClass.MOVEMENT, 0, 3000, 0.8).score, 1e-9)
    }

    @Test fun snoreEpisodesNeedThreeAndCountFinal() {
        fun s(a: Long) = SoundEvent(SoundClass.SNORING, a, a + 1500, 0.7)
        val ev = listOf(s(0), s(5_000), s(12_000), s(60_000), s(65_000), s(200_000), s(205_000), s(209_000))
        val sum = SnoreEpisodes.compute(ev)
        assertEquals(2, sum.episodes.size)
        assertEquals(13 + 10, sum.snoreSeconds)
        assertEquals(0, SnoreEpisodes.compute(ev.map { it.copy(meanConf = 0.5) }).episodes.size)
        // Scores stored by version 0.1 were raised by half.
        assertEquals(0, SnoreEpisodes.compute(ev.map { it.copy(detector = "yamnet+dsp") }).episodes.size)
        assertEquals(2, SnoreEpisodes.compute(ev.map { it.copy(detector = "yamnet+dsp", meanConf = 0.95) }).episodes.size)
    }

    @Test fun clipHelpers() {
        val x = FloatArray(44_100) { if (it < 4410) 0.5f else 0.05f }
        val w = ClipAudio.waveform(x)
        assertEquals(10, w.size)
        assertEquals(127, w[0].toInt())
        assertEquals(12, w[1].toInt())
        assertEquals(2f, ClipAudio.playbackGain(x))
        assertEquals(100f, ClipAudio.playbackGain(FloatArray(10) { 0.001f }))
        assertEquals(0, ClipAudio.cropStart(20_000, 441_000 * 2))
        assertEquals(100_000 - 44_100, ClipAudio.cropStart(100_000, 441_000 * 2))
    }

    @Test fun clipSelectorCapsAtThreePerCategory() {
        val sel = ClipSelector { 0.0 }
        fun talk(h: Double) = SoundEvent(SoundClass.TALKING, 0, 1000, h)
        assertNotNull(sel.batch(listOf(talk(1.0))))
        assertNotNull(sel.batch(listOf(talk(2.0))))
        assertNotNull(sel.batch(listOf(talk(3.0))))
        assertNull(sel.batch(listOf(talk(0.995))))
        val p = sel.batch(listOf(talk(5.0)))!!
        assertEquals(1.0, p.replaces!!.score, 1e-9)
        assertNull(sel.batch(listOf(talk(0.5)))) // below clip threshold 0.99
        sel.batch(listOf(SoundEvent(SoundClass.SNORING, 0, 2000, 0.9)))
        assertEquals("random", sel.endBlock()!!.rule)
        assertNull(sel.endBlock())
    }

    @Test fun levelStatsMedianAndLoud() {
        val ls = LevelStats(framesPerBlock = 32)
        var b: LevelStats.Block? = null
        for (i in 0 until 32) b = ls.push(i.toFloat(), 1000)
        assertEquals(16.0, b!!.median, 0.0)
        assertEquals(31.0, b.loud, 0.0)
        assertEquals(2.0, LevelStats.bedroomNoise(listOf(1.0, 2.0, 30.0))!!, 0.0)
    }

    @Test fun aMicrophoneThatNeverDeliversIsNoticed() {
        val h = AudioHealth()
        assertNull(h.noFrames(60_000))
        h.begin(60_000)
        assertNull(h.noFrames(80_000))
        assertEquals(AudioHealth.State.MISSING_INPUT, h.noFrames(91_000))
        assertEquals(60_000L, h.unhealthySinceMs)
    }

    @Test fun liveLevelsArriveWithinASecond() {
        val seen = ArrayList<Float>()
        val pipe = NightPipeline(0, 7.19, object : PipelineListener { override fun onLevel(db: Float) { seen += db } }, clipsAllowed = { false })
        val r = Random(5)
        fun second(from: Long, amp: Double) = repeat(10) { f ->
            pipe.frame(FloatArray(4410) { (r.nextDouble(-1.0, 1.0) * amp).toFloat() }, 4410, from + f * 100L, from + f * 100L + 100)
        }
        second(0, 0.001)
        assertTrue(seen.size in 9..11)
        val quiet = seen.last()
        second(1000, 0.1)
        assertTrue(quiet > 0 && seen.last() > quiet + 30)
    }

    @Test fun flatLineDetected() {
        val h = AudioHealth()
        var state: AudioHealth.State? = null
        for (i in 0 until 12) h.frame(FloatArray(4410), 4410, i * 100L, (i + 1) * 100L)?.let { state = it }
        assertEquals(AudioHealth.State.FLAT_LINE, state)
        // A frame after a 18.8 s gap: the gap is counted as missing input, and the input is healthy again.
        assertEquals(AudioHealth.State.HEALTHY, h.frame(FloatArray(4410) { it * 1e-5f }, 4410, 20_000, 20_100))
        assertEquals(18.8, h.missingSeconds, 1e-9)
        assertTrue(h.transitions >= 3)
    }
}

class BreathingTest {
    private val fs = MelFrontEnd.EVENT_FRAME_SECONDS

    @Test fun recoversFifteenBpm() {
        val env = DoubleArray(647) { 1 + sin(2 * PI * (15.0 / 60) * it * fs) }
        val e = BreathingRate.estimate(env)
        assertEquals(15.0, e.bpm!!, 0.5)
        assertTrue(e.confidence > 0.6)
    }

    /** A minute of breaths at [bpm], each a little different, in noise. */
    private fun breaths(bpm: Double, r: Random): DoubleArray {
        var phase = r.nextDouble()
        var speed = 1.0
        return DoubleArray(647) { i ->
            if (i % 40 == 0) speed = 1 + r.nextDouble(-0.08, 0.08)
            phase += bpm / 60 * fs * speed
            3 * maxOf(0.0, sin(2 * PI * phase)) + r.nextDouble(-1.0, 1.0)
        }
    }

    @Test fun breathingInNoiseIsFound() {
        val r = Random(4)
        for (bpm in 12..18) {
            val found = (0 until 10).map { BreathingRate.estimate(breaths(bpm.toDouble(), r)) }
                .count { it.confidence >= BreathingRate.MIN_CONFIDENCE && abs(it.bpm!! / bpm - 1) < 0.1 }
            assertTrue("$bpm/min found $found of 10 times", found >= 8)
        }
    }

    @Test fun noiseHasLowConfidence() {
        val r = Random(3)
        fun clear(env: () -> DoubleArray) = (0 until 300).count { BreathingRate.estimate(env()).confidence >= BreathingRate.MIN_CONFIDENCE }
        assertEquals(0, clear { DoubleArray(647) { r.nextDouble() } })
        // Noise that wanders slowly, and noise on a background that gets louder or jumps.
        assertTrue(clear { var v = 0.0; DoubleArray(647) { v = 0.9 * v + r.nextDouble(-1.0, 1.0); v } } <= 6)
        assertEquals(0, clear { DoubleArray(647) { it * 0.01 + r.nextDouble() } })
        assertEquals(0, clear { DoubleArray(647) { (if (it > 300) 6 else 0) + r.nextDouble() } })
    }

    @Test fun aSingleClearEstimateIsNotBelieved() {
        fun night(vararg bpm: Double) = bpm.mapIndexed { i, b -> i * 30_000L to BreathingRate.Estimate(b, 0.5) }
        assertTrue(BreathingRate.accept(night(8.0, 14.0, 30.0, 20.0, 11.0)).all { it.second == null })
        assertEquals(listOf(14.0, 14.5, null, 14.2, 13.8), BreathingRate.accept(night(14.0, 14.5, 30.0, 14.2, 13.8)).map { it.second })
        assertTrue(BreathingRate.accept(night(14.0, 14.0, 14.0, 14.0).map { (t, e) -> t to e.copy(confidence = 0.2) }).all { it.second == null })
        assertNull(BreathingRate.summary(BreathingRate.accept(night(8.0, 14.0))))
    }

    @Test fun movementBlocksEstimate() {
        assertNull(BreathingRate.estimate(DoubleArray(647) { sin(it * 0.1) }, movementFraction = 0.5).bpm)
    }

    @Test fun summaryOfAcceptedRates() {
        val s = BreathingRate.summary(listOf(0L to 12.0, 30_000L to 14.0, 60_000L to null))!!
        assertEquals(13.0, s.medianBpm, 1e-9)
        assertEquals(2.0 / 3, s.trackedRatio, 1e-9)
    }
}

class NightPipelineTest {
    /** Movements found in [seconds] of sound; [level] gives the loudness of the white noise at each time. */
    private fun movements(seconds: Int, seed: Int = 11, level: (Double) -> Double): List<SoundEvent> {
        val found = ArrayList<SoundEvent>()
        val pipe = NightPipeline(0, 7.19, object : PipelineListener {
            override fun onMovement(e: MovementEvent, sound: SoundEvent) { found += sound }
        }, clipsAllowed = { false })
        val r = Random(seed)
        val frame = FloatArray(4410)
        for (f in 0 until seconds * 10) {
            for (i in frame.indices) frame[i] = (r.nextDouble(-1.0, 1.0) * level(f / 10.0 + i / 44_100.0)).toFloat()
            pipe.frame(frame, frame.size, f * 100L, f * 100L + 100)
        }
        pipe.finish(seconds * 1000L)
        return found
    }

    @Test fun noiseAloneIsNoMovement() = assertEquals(0, movements(150) { 0.001 }.size)

    @Test fun aNewBackgroundIsNoMovement() {
        assertEquals(0, movements(150) { t -> if (t < 60) 0.001 else 0.004 }.size)
        assertEquals(0, movements(150) { t -> if (t < 60) 0.004 else 0.001 }.size)
        // Slowly rising, four times as loud after two and a half minutes.
        assertEquals(0, movements(150) { t -> 0.001 * (1 + 3 * t / 150) }.size)
    }

    @Test fun movementsAreStillFoundAfterTheBackgroundChanged() {
        val m = movements(150) { t -> if (t in 100.0..101.0) 0.1 else if (t < 60) 0.001 else 0.004 }
        assertEquals(1, m.size)
        assertEquals(100_000.0, m[0].startMs.toDouble(), 300.0)
    }

    @Test fun shortSoundsAreDroppedAndBurstsMerged() {
        val m = movements(120) { t ->
            when {
                t in 50.0..50.2 -> 0.1 // a click
                t in 70.0..71.0 || t in 73.0..74.0 -> 0.1 // one movement with a pause
                else -> 0.001
            }
        }
        assertEquals(1, m.size)
        assertEquals(4.0, m[0].durationS, 0.3)
        assertEquals("time spent moving, without the pause", 2.0, m[0].score, 0.3)
        assertTrue(m[0].rise!! > 20)
    }

    @Test fun aHumThatComesAndGoesIsNoMovement() = assertEquals(0, movements(120) { t -> if (t in 60.0..64.0) 0.004 else 0.001 }.size)

    @Test fun rustleBurstsBecomeMovements() {
        val moves = ArrayList<MovementEvent>()
        val pipe = NightPipeline(0, 7.19, object : PipelineListener {
            override fun onMovement(e: MovementEvent, sound: SoundEvent) { moves += e }
        }, clipsAllowed = { false })
        val r = Random(7)
        val frame = FloatArray(4410)
        val seconds = 150
        var bursts = 0
        for (f in 0 until seconds * 10) {
            val tS = f / 10.0
            val burst = tS >= 20 && (tS.toInt() - 20) % 30 == 0
            if (burst && f % 10 == 0) bursts++
            for (i in frame.indices) frame[i] = (r.nextDouble(-1.0, 1.0) * if (burst) 0.3 else 0.001).toFloat()
            pipe.frame(frame, frame.size, f * 100L, f * 100L + 100)
        }
        pipe.finish(seconds * 1000L)
        assertTrue("bursts=$bursts moves=${moves.size}", moves.size in (bursts - 1)..bursts)
        for (m in moves) assertTrue(m.intensity > 0.3)
    }
}
