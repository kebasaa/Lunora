package io.github.kebasaa.lunora.core.analysis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class AccelTest {
    private val dt = 25L

    @Test fun stillPhoneHasNoMovementAndJoltIsNew() {
        val d = AccelMovementDetector()
        assertEquals(0.0396 * 1.8, d.moveThreshold, 1e-12)
        val r = Random(2)
        var events = 0
        for (i in 0 until 4000) {
            val e = d.push(r.nextDouble(-0.002, 0.002), r.nextDouble(-0.002, 0.002), 1.0, i * dt)
            if (e != null) events++
        }
        assertEquals(0, events)
        val jolt = d.push(0.3, 0.0, 1.0, 4000 * dt)!!
        assertTrue(jolt.isNew)
        assertTrue(!jolt.isDelayed)
        val again = d.push(0.0, 0.0, 1.0, 4001 * dt)!!
        assertTrue(!again.isNew)
        assertEquals(1, d.finish().size)
    }

    @Test fun calibrationUpdateIsBounded() {
        assertEquals(0.02, AccelMovementDetector.updatedCalibration(0.03, 0.02, 3 * 3_600_000L)!!, 0.0)
        assertEquals(0.005, AccelMovementDetector.updatedCalibration(null, 0.001, 3 * 3_600_000L)!!, 0.0)
        assertNull(AccelMovementDetector.updatedCalibration(null, 0.02, 3_600_000L))
    }

    @Test fun soundMovementIntensity() {
        assertEquals(2.4, soundMovement(0, 3000, 0.8).intensity, 1e-9)
    }
}

class TimelineTest {
    private val min = 60_000L
    private val h = 60 * min

    private fun night(): List<Movement> {
        val m = ArrayList<Movement>()
        for (i in 0 until 30) m += Movement(i * min, 2.0)
        var t = 70 * min
        while (t < 7 * h + 20 * min) { m += Movement(t, 1.0); t += 40 * min }
        for (i in 0 until 20) m += Movement(7 * h + 40 * min + i * min, 2.0)
        return m
    }

    @Test fun quietMiddleIsAsleep() {
        val end = 8 * h
        val r = LegacyTimeline.compute(night(), 0, end, soundBased = true)
        val asleep = r.asleep.sumOf { it.second - it.first }
        assertTrue("asleep ${asleep / min} min", asleep in 5 * h..7 * h + 30 * min)
        val onset = r.asleep.first().first
        assertTrue("onset ${onset / min} min", onset in 30 * min..90 * min)
        val segs = r.segments()
        assertEquals(0L, segs.first().startMs)
        assertEquals(end, segs.last().endMs)
        for (i in 1 until segs.size) assertEquals(segs[i - 1].endMs, segs[i].startMs)
    }

    @Test fun accelerometerModeAlsoWorks() {
        val r = LegacyTimeline.compute(night(), 0, 8 * h, soundBased = false)
        assertTrue(r.awake.take(5).all { it })
        assertEquals(1, r.asleep.size)
    }

    /** Awake minutes between falling asleep and getting up. */
    private fun awakeInTheNight(r: LegacyTimeline.Result): Int {
        val a = r.awake.toList()
        return a.subList(a.indexOf(false), a.lastIndexOf(false) + 1).count { it }
    }

    private fun calmNight() = night().filter { it.timeMs < 30 * min || it.timeMs > 7 * h + 30 * min }

    @Test fun aCalmNightHasNoAwakeTime() {
        assertEquals(0, awakeInTheNight(LegacyTimeline.compute(calmNight(), 0, 8 * h, soundBased = true)))
        assertEquals(0, awakeInTheNight(LegacyTimeline.compute(night(), 0, 8 * h, soundBased = true)))
        assertEquals(0, awakeInTheNight(LegacyTimeline.compute(emptyList(), 0, 8 * h, soundBased = true)))
    }

    @Test fun onlyLastingActivityIsAwake() {
        // One long movement and a pair of short ones: restless, not awake.
        val restless = calmNight() + listOf(Movement(3 * h, 12.0), Movement(4 * h, 2.0), Movement(4 * h + min, 2.0))
        assertEquals(0, awakeInTheNight(LegacyTimeline.compute(restless, 0, 8 * h, soundBased = true)))
        // Ten minutes with movement in each: awake, and only then.
        val up = calmNight() + (0 until 10).map { Movement(3 * h + it * min, 4.0) }
        val r = LegacyTimeline.compute(up, 0, 8 * h, soundBased = true)
        assertEquals(10, awakeInTheNight(r))
        assertTrue(r.isAwake(3 * h + 5 * min) && !r.isAwake(3 * h - 5 * min))
    }

    @Test fun weakMovementsOfOlderNightsAreIgnored() {
        val noise = (0 until 3_000).map { Movement(it * 9_000L, 0.3) }
        assertTrue(LegacyTimeline.strong(noise).isEmpty())
        assertEquals(1, LegacyTimeline.strong(listOf(Movement(0, 0.07, source = MovementSource.ACCEL))).size)
    }

    @Test fun theNightEndsWhenTheAlarmRings() {
        val r = LegacyTimeline.compute(calmNight().filter { it.timeMs < h }, 0, 8 * h, soundBased = true, upAt = 7 * h + 50 * min)
        assertEquals(7 * h + 50 * min, r.asleep.last().second)
    }

    @Test fun talkingBeforeSleepIsAwake() {
        val talks = (0 until 40).map { it * min to 5.0 }
        val r = LegacyTimeline.compute(emptyList(), 0, 8 * h, soundBased = true, talks = talks)
        assertEquals(40 * min, r.asleep.first().first)
    }

    @Test fun wavyCurve() {
        assertNull(LegacyTimeline.wavyCurve(emptyList(), 0, 8 * h))
        assertNull(LegacyTimeline.wavyCurve(night(), 0, 5 * min))
        val (ts, f) = LegacyTimeline.wavyCurve(night(), 0, 8 * h)!!
        assertEquals(160, ts.size)
        assertTrue(f.all { it in 0.0..1.2 })
    }
}

class StagerTest {
    private val h = 3_600_000L

    @Test fun constraintsHold() {
        val start = 0L
        val end = 8 * h
        val n = HeuristicStager.epochCount(start, end)
        val r = Random(5)
        val moves = (0 until 200).map { Movement(r.nextLong(0, end), r.nextDouble(0.1, 2.0)) }
        val breathing = (0 until n step 2).map { (it * 30_000L) to (14 + 3 * kotlin.math.sin(it / 7.0) * if (it % 400 < 100) 1.0 else 0.05) }
        val f = HeuristicStager.features(start, end, moves, breathing)
        val awake = BooleanArray(n) { it < 40 || it > n - 20 }
        val st = HeuristicStager.stage(f, awake, onsetEpoch = 40)
        assertEquals(n, st.size)
        for (i in 0 until n) assertEquals("epoch $i", awake[i], st[i] == Stage.AWAKE)
        for (i in 0 until 40 + 120) assertTrue(st[i] != Stage.REM)
        for (i in n - 180 until n) assertTrue(st[i] != Stage.DEEP)
        val segs = HeuristicStager.toSegments(st, start, end)
        for (s in segs) if (s.stage == Stage.DEEP || s.stage == Stage.REM) assertTrue(s.durationMs >= 300_000)
        val curve = StageGraph.curve(segs, moves, start, end)
        assertEquals(n, curve.size)
        assertTrue(curve.all { it in 0.0..3.0 })
        assertEquals(3.0, curve.last(), 1e-9)
    }

    @Test fun summaryLatencyUsesFiveMinuteRule() {
        val m = 60_000L
        val segs = listOf(
            Segment(0, 10 * m, Stage.AWAKE),
            Segment(10 * m, 13 * m, Stage.LIGHT),
            Segment(13 * m, 20 * m, Stage.AWAKE),
            Segment(20 * m, 200 * m, Stage.DEEP),
            Segment(200 * m, 210 * m, Stage.AWAKE),
            Segment(210 * m, 400 * m, Stage.REM),
            Segment(400 * m, 420 * m, Stage.AWAKE),
        )
        val s = SleepSummary.of(segs, 0, 420 * m)
        assertEquals(20 * 60, s.latencyS)
        assertEquals((3 + 180 + 190) * 60, s.timeAsleepS)
        assertEquals(2, s.awakenings)
        assertEquals(400 * m, s.finalAwakeningMs)
        assertNull(SleepSummary.of(listOf(Segment(0, 10 * m, Stage.LIGHT)), 0, 10 * m).latencyS)
    }
}
