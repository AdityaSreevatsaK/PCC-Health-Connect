package org.pcc.health

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

// Local preview only. An observed interval is not a complete sync snapshot.
class PreviewInterval(val day: LocalDate, val start: Instant, val end: Instant, val partial: Boolean) {
    override fun toString() = "PreviewInterval(redacted)"
}
fun previewIntervals(zone: ZoneId, first: LocalDate, last: LocalDate, now: Instant): List<PreviewInterval> {
    val today = now.atZone(zone).toLocalDate()
    require(first.year in 1900..9999 && last.year in 1900..9999)
    require(ChronoUnit.DAYS.between(first, last) in 0L..6L)
    require(first >= today.minusDays(6) && last <= today)
    return (0L..ChronoUnit.DAYS.between(first, last)).map { offset ->
        val day = first.plusDays(offset)
        val start = day.atStartOfDay(zone).toInstant()
        val fullEnd = day.plusDays(1).atStartOfDay(zone).toInstant()
        val end = minOf(now, fullEnd)
        require(start < end) // midnight/no elapsed time or a skipped date is unavailable
        PreviewInterval(day, start, end, end < fullEnd)
    }
}
