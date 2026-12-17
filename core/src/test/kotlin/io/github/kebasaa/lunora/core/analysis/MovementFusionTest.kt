package io.github.kebasaa.lunora.core.analysis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MovementFusionTest {
    private fun mic(t: Long, i: Double) = Movement(t, i, false, MovementSource.MIC)
    private fun acc(t: Long, i: Double) = Movement(t, i, false, MovementSource.ACCEL)

    @Test fun rescalesAccelToSoundMedian() {
        val m = listOf(mic(0, 2.0), mic(100_000, 4.0), mic(200_000, 6.0))
        val a = listOf(acc(500_000, 0.02), acc(600_000, 0.04), acc(700_000, 0.06))
        assertEquals(100.0, MovementFusion.scale(m, a), 1e-9)
        val out = MovementFusion.merge(m, a)
        assertEquals(6, out.size)
        assertEquals(listOf(2.0, 4.0, 6.0), out.filter { it.source == MovementSource.ACCEL }.map { it.intensity })
    }

    @Test fun foldsHeardAndFeltIntoOne() {
        val m = listOf(mic(0, 2.0), mic(1_000_000, 2.0))
        val a = listOf(acc(4_000, 0.5), acc(1_020_000, 0.5), acc(2_000_000, 0.5))
        val out = MovementFusion.merge(m, a)
        // 4 s after a sound movement: same movement. 20 s and far away: separate.
        assertEquals(4, out.size)
        assertEquals(MovementSource.MIC, out[0].source)
        assertEquals(listOf(0L, 1_000_000L, 1_020_000L, 2_000_000L), out.map { it.timeMs })
    }

    @Test fun strongerFeltMovementRaisesIntensity() {
        val m = listOf(mic(0, 1.0), mic(100_000, 1.0), mic(200_000, 1.0))
        val a = listOf(acc(2_000, 3.0), acc(300_000, 1.0), acc(400_000, 1.0))
        val out = MovementFusion.merge(m, a)
        assertEquals(3.0, out.first().intensity, 1e-9)
        assertEquals(MovementSource.MIC, out.first().source)
    }

    @Test fun singleSourceNightsAreUnchanged() {
        val m = listOf(mic(5, 1.0), mic(1, 2.0))
        assertEquals(listOf(1L, 5L), MovementFusion.fuse(m).map { it.timeMs })
        val a = listOf(acc(3, 0.1))
        assertEquals(a, MovementFusion.fuse(a))
        assertEquals(1.0, MovementFusion.scale(emptyList(), a), 1e-9)
    }

    @Test fun liveMergerCountsOnce() {
        val l = LiveMovementMerger()
        assertTrue(l.accept(0, MovementSource.MIC))
        assertFalse(l.accept(3_000, MovementSource.ACCEL))
        assertTrue(l.accept(5_000, MovementSource.MIC))
        assertTrue(l.accept(30_000, MovementSource.ACCEL))
        assertFalse(l.accept(31_000, MovementSource.MIC))
    }
}
