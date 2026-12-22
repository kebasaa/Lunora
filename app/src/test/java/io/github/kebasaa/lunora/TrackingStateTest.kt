package io.github.kebasaa.lunora

import io.github.kebasaa.lunora.tracking.TrackingState
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class TrackingStateTest {
    @Test fun theSoundTrailKeepsTheLatestLevelsInOrder() {
        val t = TrackingState()
        t.heard(1f); t.heard(2f)
        assertArrayEquals(floatArrayOf(1f, 2f), t.sound.value, 0f)
        for (i in 3..100) t.heard(i.toFloat())
        assertEquals(TrackingState.SOUND_TRAIL, t.sound.value.size)
        assertEquals(100f, t.sound.value.last(), 0f)
        assertEquals(101f - TrackingState.SOUND_TRAIL, t.sound.value.first(), 0f)
        t.set(null)
        assertEquals(0, t.sound.value.size)
    }
}
