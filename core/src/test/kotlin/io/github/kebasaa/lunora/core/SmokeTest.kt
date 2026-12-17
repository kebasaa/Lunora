package io.github.kebasaa.lunora.core

import org.junit.Assert.assertTrue
import org.junit.Test

class SmokeTest {
    @Test fun versionIsPositive() = assertTrue(Lunora.ANALYSIS_VERSION > 0)
}
