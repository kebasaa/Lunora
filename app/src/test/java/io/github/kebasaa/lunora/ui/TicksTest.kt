package io.github.kebasaa.lunora.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TicksTest {
    @Test fun sharesRunFromNothingToEverything() =
        assertEquals(listOf(0, 50, 100), ticks(0.0, 1.0, Kind.SHARE).map { Math.round(it * 100).toInt() })

    @Test fun ticksCoverTheValuesAndStayFew() {
        val cases = listOf(
            Triple(0.0, 9.3 * 3600, Kind.DURATION), Triple(81_000.0, 90_500.0, Kind.CLOCK), Triple(0.0, 0.0, Kind.COUNT),
            Triple(12.4, 12.4, Kind.READING), Triple(0.0, 17_432.0, Kind.COUNT), Triple(0.0, 45.0, Kind.DURATION),
        )
        for ((lo, hi, kind) in cases) {
            val t = ticks(lo, hi, kind)
            assertTrue("$t", t.first() <= lo && t.last() >= hi - 1e-6)
            assertTrue("$t", t.size in 2..7)
            assertTrue("$t", t.last() > t.first())
        }
    }
}
