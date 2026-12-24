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

    @Test fun correctionsWinTheLastOneFirst() {
        val r = LegacyTimeline.compute(calmNight(), 0, 8 * h, soundBased = true)
        val c = r.corrected(listOf(
            LegacyTimeline.Correction(2 * h, 3 * h, asleep = false),
            LegacyTimeline.Correction(2 * h + 30 * min, 3 * h, asleep = true),
            LegacyTimeline.Correction(7 * h + 30 * min, 9 * h, asleep = false), // past the end
        ))
        assertTrue(c.isAwake(2 * h) && c.isAwake(2 * h + 29 * min) && !c.isAwake(2 * h + 30 * min))
        assertEquals(30, awakeInTheNight(c))
        assertEquals(7 * h + 30 * min, c.asleep.last().second)
        assertEquals("the night itself is unchanged", 0, awakeInTheNight(r))
        assertEquals(8 * h, c.segments().sumOf { it.durationMs })
    }

    @Test fun wavyCurve() {
        assertNull(LegacyTimeline.wavyCurve(emptyList(), 0, 8 * h))
        assertNull(LegacyTimeline.wavyCurve(night(), 0, 5 * min))
        val (ts, f) = LegacyTimeline.wavyCurve(night(), 0, 8 * h)!!
        assertEquals(160, ts.size)
        assertTrue(f.all { it in 0.0..1.2 })
    }
}

class TwoSleepersTest {
    private val min = 60_000L
    private val h = 60 * min

    private fun near(t: Long, seconds: Double, r: Random) = Movement(t, seconds, rise = 26 + r.nextDouble(-4.0, 4.0), highShare = 0.45 + r.nextDouble(-0.1, 0.1))
    private fun far(t: Long, seconds: Double, r: Random) = Movement(t, seconds, rise = 11 + r.nextDouble(-4.0, 4.0), highShare = 0.25 + r.nextDouble(-0.1, 0.1))

    private fun awakeAt(t: Long, movements: List<Movement>): Boolean {
        val g = TwoSleepers.find(movements)
        val m = if (g == null) movements else TwoSleepers.weigh(movements, g)
        return LegacyTimeline.compute(m, 0, 8 * h, soundBased = true, twoPeople = g != null).isAwake(t)
    }

    @Test fun oneNightOneSleeper() {
        val r = Random(3)
        // Loudness all over the place, brightness without relation to it.
        val one = (0 until 150).map { Movement(it * 3 * min, 2.0, rise = 18 + (r.nextDouble() + r.nextDouble() - 1) * 14, highShare = r.nextDouble(0.2, 0.6)) }
        assertNull(TwoSleepers.find(one))
        assertNull("too few", TwoSleepers.find((0 until 10).flatMap { listOf(near(it * min, 2.0, r), far(it * min, 2.0, r)) }))
        assertNull("no loudness stored", TwoSleepers.find((0 until 100).map { Movement(it * min, 2.0) }))
        // Louder and quieter, but equally bright: not a matter of distance.
        assertNull(TwoSleepers.find((0 until 50).flatMap { listOf(near(it * min, 2.0, r), far(it * min, 2.0, r).copy(highShare = 0.45)) }))
    }

    @Test fun theFarSideCountsLess() {
        val r = Random(4)
        val g = TwoSleepers.find((0 until 40).flatMap { listOf(near(it * min, 2.0, r), far(it * min, 2.0, r)) })!!
        assertEquals(1.0, g.weight(near(0, 2.0, r)), 0.0)
        assertEquals(TwoSleepers.FAR_WEIGHT, g.weight(far(0, 2.0, r)), 0.0)
        assertEquals("motion sensor: always the user", 1.0, g.weight(Movement(0, 0.1, source = MovementSource.ACCEL)), 0.0)
    }

    @Test fun onlyLoudMovementsMeanAwake() {
        val r = Random(5)
        // A few loud movements over the night, and an hour of quiet ones from 5:00.
        val few = (1..15).map { near(it * 27 * min, 2.0, r) }
        val hour = (0 until 60).map { 5 * h + it * min }
        assertTrue(!awakeAt(5 * h + 30 * min, few + hour.map { far(it, 8.0, r) }))
        // The same hour, but loud, in a night with quiet ones too.
        val quiet = (1..40).map { far(it * 7 * min + 20_000, 2.0, r) }
        assertTrue(awakeAt(5 * h + 30 * min, few + quiet + hour.map { near(it, 8.0, r) }))
    }
}

class StagerTest {
    private val h = 3_600_000L

    private val start = 0L
    private val end = 8 * h
    private val n = HeuristicStager.epochCount(start, end)
    private val awake = BooleanArray(n) { it < 40 || it >= n - 20 }

    private fun stages(moves: List<Movement>, breathing: List<Pair<Long, Double?>> = emptyList()) =
        HeuristicStager.stage(HeuristicStager.features(start, end, moves, breathing), awake, onsetEpoch = 40)

    /** [perHour] movements at random times. */
    private fun moves(perHour: Int, seed: Int): List<Movement> {
        val r = Random(seed)
        return (0 until perHour * 8).map { Movement(r.nextLong(start, end), r.nextDouble(1.0, 4.0)) }
    }

    private fun Array<Stage>.minutes(s: Stage) = count { it == s } / 2

    @Test fun constraintsHold() {
        val moves = moves(8, 5)
        val breathing = (0 until n).map { it * 30_000L to 14 + 3 * kotlin.math.sin(it / 7.0) * if (it % 400 < 100) 1.0 else 0.05 }
        for (st in listOf(stages(moves), stages(moves, breathing), stages(emptyList()), stages(moves(40, 1)))) {
            assertEquals(n, st.size)
            for (i in 0 until n) assertEquals("epoch $i", awake[i], st[i] == Stage.AWAKE)
            for (i in 0 until 40 + 120) assertTrue(st[i] != Stage.REM)
            val segs = HeuristicStager.toSegments(st, start, end)
            for (s in segs) if (s.stage == Stage.DEEP || s.stage == Stage.REM) assertTrue(s.durationMs >= 300_000)
            val curve = StageGraph.curve(segs, moves, start, end)
            assertEquals(n, curve.size)
            assertTrue(curve.all { it in 0.0..3.0 })
            assertEquals(3.0, curve.last(), 1e-9)
        }
    }

    @Test fun withoutBreathingDeepSleepIsMostlyEarlyAndRemLate() {
        val nights = (1..6).map { stages(moves(6, it)) }
        fun share(s: Stage, epochs: IntRange) = nights.sumOf { st -> epochs.count { st[it] == s } }
        assertTrue(share(Stage.DEEP, 0 until n / 2) > 2 * share(Stage.DEEP, n / 2 until n))
        assertTrue(share(Stage.REM, n / 2 until n) > share(Stage.REM, 0 until n / 2))
        for (st in nights) assertTrue("deep ${st.minutes(Stage.DEEP)} min", st.minutes(Stage.DEEP) in 15..200)
    }

    @Test fun aRestlessNightHasLittleDeepSleep() {
        val calm = stages(moves(4, 3)).minutes(Stage.DEEP)
        val restless = stages(moves(40, 3)).minutes(Stage.DEEP)
        assertTrue("calm $calm restless $restless", restless < calm / 3)
    }

    @Test fun evenBreathingSpeaksForDeepSleep() {
        val moves = moves(6, 2)
        val r = Random(1)
        val even = stages(moves, (0 until n).map { it * 30_000L to 14 + r.nextDouble(-0.3, 0.3) })
        val uneven = stages(moves, (0 until n).map { it * 30_000L to 14 + r.nextDouble(-4.0, 4.0) })
        assertTrue(even.minutes(Stage.DEEP) > uneven.minutes(Stage.DEEP))
        assertTrue(even.minutes(Stage.REM) < uneven.minutes(Stage.REM))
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
