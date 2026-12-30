package io.github.kebasaa.lunora.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Lunora runs on Android 10, whose Java library lacks some functions of JDK 17. Android lint finds such calls only in
 * `:app`, and the tests run with the library of the JDK, so neither notices them in `:core`.
 */
class OldAndroidTest {
    private val tooNew = Regex(
        """\b(LocalDate|LocalTime)\.(ofInstant|EPOCH)\b|\b(List|Set|Map)\.(of|copyOf|ofEntries)\(|\.to(Days|Hours|Minutes|Seconds|Millis|Nanos)Part\(""",
    )

    @Test fun coreUsesNothingThatAndroid10Lacks() {
        val files = File("src/main/kotlin").walkTopDown().filter { it.extension == "kt" }.toList()
        assertTrue("No sources found in ${File("").absolutePath}", files.isNotEmpty())
        val found = files.flatMap { f ->
            f.readLines().withIndex().filter { tooNew.containsMatchIn(it.value) }.map { "${f.name}:${it.index + 1} ${it.value.trim()}" }
        }
        assertEquals(emptyList<String>(), found)
    }
}
