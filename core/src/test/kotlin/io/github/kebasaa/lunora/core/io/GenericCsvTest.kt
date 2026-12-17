package io.github.kebasaa.lunora.core.io

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class GenericCsvTest {
    private val zone = ZoneId.of("Europe/Zurich")
    private fun ms(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()

    @Test fun semicolonWithBomAndQuotes() {
        val text = "﻿Id;Start;End;\"Sleep quality\";Comment\r\n" +
            "1;10.03.2026 23:10;11.03.2026 06:55;82 %;\"tired; late\"\r\n" +
            "2;11.03.2026 22:40;12.03.2026 07:05;0,9;\"multi\nline\"\r\n" +
            "3;broken;12.03.2026 07:05;50;x\r\n"
        val t = GenericCsv.parse(text)
        assertEquals(';', t.separator)
        assertEquals(3, t.rows.size)
        val m = GenericCsv.guess(t.header)!!
        assertEquals(GenericCsv.Mapping(1, 2, 3), m)
        val r = GenericCsv.read(t, m, zone)
        assertEquals(2, r.nights.size); assertEquals(1, r.skipped)
        assertEquals(ms("2026-03-10T23:10"), r.nights[0].startMs)
        assertEquals(0.82, r.nights[0].quality!!, 1e-9)
        assertEquals(0.9, r.nights[1].quality!!, 1e-9)
    }

    @Test fun commaIsoAndEpoch() {
        val text = "bedtime,wake up,score\n2026-03-10T23:00:00Z,2026-03-11T07:00:00Z,75\n1773270000,1773298800,\n"
        val t = GenericCsv.parse(text)
        assertEquals(',', t.separator)
        val r = GenericCsv.read(t, GenericCsv.guess(t.header)!!, zone)
        assertEquals(2, r.nights.size)
        assertEquals(8 * 3_600_000L, r.nights[0].endMs - r.nights[0].startMs)
        assertNull(r.nights[1].quality)
    }

    @Test fun endBeforeStartRollsOver() {
        val t = GenericCsv.parse("start,end\n2026-03-10 23:00,2026-03-10 07:00\n")
        val n = GenericCsv.read(t, GenericCsv.Mapping(0, 1, null), zone).nights.single()
        assertEquals(8 * 3_600_000L, n.endMs - n.startMs)
    }

    @Test fun qualityForms() {
        assertEquals(0.5, GenericCsv.quality("50")!!, 1e-9)
        assertEquals(0.5, GenericCsv.quality("0.5")!!, 1e-9)
        assertNull(GenericCsv.quality("150"))
        assertNull(GenericCsv.quality("n/a"))
    }
}
