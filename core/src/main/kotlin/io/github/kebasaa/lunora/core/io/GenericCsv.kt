package io.github.kebasaa.lunora.core.io

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * Generic CSV import from other sleep apps (07 §5.4): BOM and separator detection, a column mapping
 * (start, end, quality at minimum), tolerant date and number parsing. Rows that can't be read are counted, not fatal.
 */
object GenericCsv {
    data class Table(val header: List<String>, val rows: List<List<String>>, val separator: Char)
    data class Mapping(val start: Int, val end: Int, val quality: Int?)
    data class Night(val startMs: Long, val endMs: Long, val quality: Double?)
    data class Result(val nights: List<Night>, val skipped: Int)

    fun parse(text: String): Table {
        val t = text.removePrefix("﻿").replace("\r\n", "\n").replace('\r', '\n')
        val first = t.lineSequence().firstOrNull { it.isNotBlank() } ?: return Table(emptyList(), emptyList(), ',')
        val sep = listOf(';', ',', '\t').maxBy { c -> splitLine(first, c).size }
        val lines = records(t, sep).filter { r -> r.any { it.isNotBlank() } }
        return Table(lines.firstOrNull().orEmpty().map { it.trim() }, lines.drop(1), sep)
    }

    /** Splits text into records, honouring quotes (also across line breaks). */
    private fun records(t: String, sep: Char): List<List<String>> {
        val out = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < t.length) {
            val ch = t[i]
            when {
                quoted && ch == '"' && i + 1 < t.length && t[i + 1] == '"' -> { cell.append('"'); i++ }
                ch == '"' -> quoted = !quoted
                !quoted && ch == sep -> { row.add(cell.toString()); cell.clear() }
                !quoted && ch == '\n' -> { row.add(cell.toString()); cell.clear(); out.add(row); row = ArrayList() }
                else -> cell.append(ch)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) { row.add(cell.toString()); out.add(row) }
        return out
    }

    private fun splitLine(line: String, sep: Char) = records(line, sep).firstOrNull().orEmpty()

    /** Guesses the mapping from header names; null if start or end can't be found. */
    fun guess(header: List<String>): Mapping? {
        fun find(vararg keys: String) = header.indexOfFirst { h -> keys.any { h.lowercase().contains(it) } }.takeIf { it >= 0 }
        val start = find("start", "bed", "from", "begin", "sleep time") ?: return null
        val end = header.indices.firstOrNull { it != start && listOf("end", "wake", "to", "stop", "rise").any { k -> header[it].lowercase().contains(k) } }
            ?: return null
        val q = header.indices.firstOrNull { it != start && it != end && listOf("quality", "score", "rating", "sq").any { k -> header[it].lowercase().contains(k) } }
        return Mapping(start, end, q)
    }

    private val formats = listOf(
        "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy/MM/dd HH:mm", "dd.MM.yyyy HH:mm:ss", "dd.MM.yyyy HH:mm", "d.M.yyyy H:mm",
        "dd/MM/yyyy HH:mm", "MM/dd/yyyy HH:mm", "MM/dd/yyyy h:mm a", "dd. MM. yyyy H:mm",
    ).map { DateTimeFormatter.ofPattern(it, java.util.Locale.ROOT) }

    /** Date-time in many common spellings; numbers are epoch seconds or milliseconds. */
    fun time(raw: String, zone: ZoneId): Long? {
        val s = raw.trim().trim('"')
        if (s.isEmpty()) return null
        s.toLongOrNull()?.let { return if (it > 100_000_000_000L) it else it * 1000 }
        runCatching { return Instant.parse(s).toEpochMilli() }
        runCatching { return OffsetDateTime.parse(s).toInstant().toEpochMilli() }
        runCatching { return ZonedDateTime.parse(s).toInstant().toEpochMilli() }
        runCatching { return LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli() }
        for (f in formats) runCatching { return LocalDateTime.parse(s, f).atZone(zone).toInstant().toEpochMilli() }
        runCatching { return LocalDate.parse(s).atStartOfDay(zone).toInstant().toEpochMilli() }
        return null
    }

    /** Quality as 0..1: accepts "82", "82 %", "0.82" and "82,5". */
    fun quality(raw: String): Double? {
        val v = raw.trim().removeSuffix("%").trim().replace(',', '.').toDoubleOrNull() ?: return null
        val q = if (v > 1.0) v / 100.0 else v
        return q.takeIf { it in 0.0..1.0 }
    }

    fun read(t: Table, m: Mapping, zone: ZoneId): Result {
        var skipped = 0
        val nights = t.rows.mapNotNull { r ->
            val s = r.getOrNull(m.start)?.let { time(it, zone) }
            var e = r.getOrNull(m.end)?.let { time(it, zone) }
            // An end given as a time before the start belongs to the next day.
            if (s != null && e != null && e <= s && e > s - 86_400_000) e += 86_400_000
            if (s == null || e == null || e - s < 15 * 60_000 || e - s > 24 * 3_600_000) { skipped++; return@mapNotNull null }
            Night(s, e, m.quality?.let { r.getOrNull(it) }?.let(::quality))
        }
        return Result(nights.distinctBy { it.startMs }.sortedBy { it.startMs }, skipped)
    }
}
