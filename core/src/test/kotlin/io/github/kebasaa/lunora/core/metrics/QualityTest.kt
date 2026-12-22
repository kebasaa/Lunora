package io.github.kebasaa.lunora.core.metrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** A night only gets a score if its movements per hour are known, and it counts once towards "usual". */
class QualityTest {
    private val start = 1_773_097_200_000L
    private fun night(mph: Double?) = NightRecord("n", start, start + 8 * 3_600_000L, "UTC", movementsPerHour = mph)
    private val usual = Metrics.Baseline(3, 10.0, 12.0)

    @Test fun scoreNeedsMovementsPerHour() {
        assertNull(Metrics.compute(night(null), emptyList(), 20, usual, emptyList()).sleepQuality)
        val r = Metrics.compute(night(9.0), emptyList(), 20, usual, emptyList())
        assertNotNull(r.sleepQuality)
        assertEquals(4, r.newBaseline.n)
    }

    @Test fun analysingAgainDoesNotCountTwice() {
        val r = Metrics.compute(night(9.0), emptyList(), 20, usual, emptyList(), alreadyCounted = true)
        assertNotNull(r.sleepQuality)
        assertEquals(usual, r.newBaseline)
    }
}
