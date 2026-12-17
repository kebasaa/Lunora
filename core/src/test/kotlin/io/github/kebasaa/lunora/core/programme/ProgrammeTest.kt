package io.github.kebasaa.lunora.core.programme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ProgrammeTest {
    private val pack = """
        {"format":1,"id":"test","title":"T","collections":[{"id":"c","title":"C","programmes":[
          {"id":"p","title":"P","modules":[
            {"id":"a","type":"text","title":"A","body":"Hello"},
            {"id":"b","type":"audio","title":"B","media":["builtin:PINK"]},
            {"id":"c","type":"question","title":"C","body":"How?","options":["Good","Bad"]}
          ]}]}]}
    """.trimIndent()

    @Test fun parsesAndPlaysInOrder() {
        val p = Programmes.parse(pack).collections[0].programmes[0]
        var pr = Progress()
        assertTrue(pr.isUnlocked(p, "a", true))
        assertFalse(pr.isUnlocked(p, "b", true))
        assertTrue(pr.isUnlocked(p, "b", false))
        assertEquals(pr, pr.complete(p, "c", true))
        pr = pr.complete(p, "a", true).complete(p, "b", true)
        assertEquals("c", pr.next(p)!!.id)
        pr = pr.complete(p, "c", true, "Good")
        assertNull(pr.next(p))
        assertEquals(1.0, pr.fraction(p), 1e-9)
        assertEquals("Good", pr.answers["c"])
    }

    @Test fun rejectsBadPacks() {
        fun bad(s: String) = runCatching { Programmes.parse(s) }.isFailure
        assertTrue(bad("{}"))
        assertTrue(bad(pack.replace("builtin:PINK", "../evil.mp3")))
        assertTrue(bad(pack.replace("\"options\":[\"Good\",\"Bad\"]", "\"options\":[\"Good\"]")))
        assertTrue(bad(pack.replace("\"id\":\"b\"", "\"id\":\"a\"")))
        assertTrue(bad(pack.replace("\"format\":1", "\"format\":9")))
    }

    @Test fun bundledSamplePackIsValid() {
        val f = listOf("../app/src/main/assets/programmes/wind-down/pack.json", "app/src/main/assets/programmes/wind-down/pack.json")
            .map(::File).first { it.exists() }
        val p = Programmes.parse(f.readText())
        assertTrue(p.licence.contains("CC0"))
        assertTrue(p.collections.flatMap { it.programmes }.flatMap { it.modules }.size >= 5)
    }
}
