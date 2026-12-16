package org.pcc.health

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

fun main() {
    val now = Instant.parse("2026-12-16T12:00:00Z")
    val day = LocalDate.parse("2026-12-16")
    val scope = ActivityScope("fixture-a", "fixture-device", 2, ActivityMetric.STEPS, ZoneId.of("Asia/Kolkata"), day, day)
    fun grant(s: ActivityScope = scope, start: Instant = now.minusSeconds(1), end: Instant = now.plusSeconds(60),
              allowed: Boolean = true, revoked: Boolean = false) = PreviewGrant(s, start, end, allowed, revoked)
    var current: PreviewGrant? = grant()
    var reads = 0
    val gate = ForegroundPreviewConsent(PreviewGrantSource { reads++; current }, Clock.fixed(now, ZoneOffset.UTC))
    fun test(name: String, action: () -> Unit) { action(); println("PASS $name") }
    test("exact local-preview grant and independent lookup on each use") {
        check(gate.allowed(scope) && gate.allowed(scope) && reads == 2)
        current = null
        check(!gate.allowed(scope) && reads == 3)
    }
    test("cross-profile device epoch metric zone and window denied") {
        for (other in listOf(scope.copy(profile = "fixture-b"), scope.copy(device = "other-device"),
            scope.copy(epoch = 3), scope.copy(metric = ActivityMetric.DISTANCE_METRES),
            scope.copy(zone = ZoneId.of("UTC")), scope.copy(firstDay = day.minusDays(1)))) {
            current = grant(other)
            check(!gate.allowed(scope))
        }
    }
    test("revocation denial and expiry checked on fresh authority") {
        current = grant(); check(gate.allowed(scope))
        current = grant(revoked = true); check(!gate.allowed(scope))
        current = grant(allowed = false); check(!gate.allowed(scope))
        current = grant(end = now); check(!gate.allowed(scope))
        current = grant(start = now.plusSeconds(1)); check(!gate.allowed(scope))
        current = grant(start = now, end = now); check(!gate.allowed(scope))
        current = grant(start = now); check(gate.allowed(scope))
    }
    test("authority failure denies and grant is not an upload-consent implementation") {
        val unavailable = ForegroundPreviewConsent(PreviewGrantSource { error("unavailable") }, Clock.fixed(now, ZoneOffset.UTC))
        check(!unavailable.allowed(scope))
        check(!ActivityConsent::class.java.isAssignableFrom(ForegroundPreviewConsent::class.java))
        check(!grant().toString().contains("fixture"))
    }
}
