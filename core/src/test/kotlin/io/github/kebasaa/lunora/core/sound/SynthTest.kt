package io.github.kebasaa.lunora.core.sound

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class SynthTest {
    private val tones = Synth.Tone.entries.associateWith { Synth.alarm(it) }

    @Test fun alarmTonesAreLoudButNeverClip() = tones.forEach { (name, pcm) ->
        assertEquals("$name", 0.9f, pcm.maxOf { abs(it) }, 1e-3f)
        assertTrue("$name", sqrt(pcm.sumOf { it.toDouble() * it } / pcm.size) > 0.15)
    }

    @Test fun alarmTonesHaveNoSilentStretch() = tones.forEach { (name, pcm) ->
        for (second in 0 until pcm.size / Synth.RATE) {
            assertTrue("$name, second $second", (0 until Synth.RATE).any { abs(pcm[second * Synth.RATE + it]) > 0.1f })
        }
    }

    @Test fun alarmTonesLoopWithoutAClick() = tones.forEach { (name, pcm) ->
        assertTrue("$name", abs(pcm.last() - pcm.first()) < 0.05f)
    }
}
