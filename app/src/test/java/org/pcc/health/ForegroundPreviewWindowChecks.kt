package org.pcc.health

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

fun main() {
    val ny = ZoneId.of("America/New_York")
    val first = LocalDate.parse("2026-03-08")
    val today = first.plusDays(1)
    val now = Instant.parse("2026-03-09T15:00:00Z")
    fun test(name: String, f: () -> Unit) { f(); println("PASS $name") }
    fun rejects(f: () -> Unit) { check(runCatching(f).isFailure) }
    test("DST and partial today use exact instants") {
        val rows = previewIntervals(ny, first, today, now)
        check(rows.size == 2 && Duration.between(rows[0].start, rows[0].end).toHours() == 23L)
        check(!rows[0].partial && rows[1].partial && rows[1].end == now)
        check(rows[0].end == rows[1].start)
    }
    test("future, stale, reversed and overlong windows rejected") {
        rejects { previewIntervals(ny, today, today.plusDays(1), now) }
        rejects { previewIntervals(ny, today.minusDays(7), today, now) }
        rejects { previewIntervals(ny, today, first, now) }
        rejects { previewIntervals(ny, today.minusDays(8), today.minusDays(7), now) }
    }
    test("midnight and skipped day do not manufacture observations") {
        rejects { previewIntervals(ny, today, today, today.atStartOfDay(ny).toInstant()) }
        val apia = ZoneId.of("Pacific/Apia")
        val skipped = LocalDate.parse("2011-12-30")
        rejects { previewIntervals(apia, skipped, skipped, Instant.parse("2011-12-31T12:00:00Z")) }
    }
}
