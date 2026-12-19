package org.pcc.health

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.CancellationException
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.startCoroutine
import kotlin.coroutines.suspendCoroutine

// Exercises the actual reader guard with a held provider permission lookup.
// No SDK, Health Connect provider, enrolment, real data or upload is involved.
private class MutablePreviewClock(var now: Instant) : Clock() {
    override fun getZone() = ZoneId.of("UTC")
    override fun withZone(zone: ZoneId) = Clock.fixed(now, zone)
    override fun instant() = now
}
private class HeldPermission {
    var pending: Continuation<Boolean>? = null
    var outcome: Result<Boolean>? = null
    suspend fun read(): Boolean = suspendCoroutine { pending = it }
    fun start(block: suspend () -> Boolean) = block.startCoroutine(object : Continuation<Boolean> {
        override val context = EmptyCoroutineContext
        override fun resumeWith(result: Result<Boolean>) { outcome = result }
    })
    fun release(value: Boolean) { check(outcome == null); pending!!.resume(value) }
}
fun main() {
    val instant = Instant.parse("2026-12-19T12:00:00Z")
    val day = LocalDate.parse("2026-12-19")
    val scope = ActivityScope("fixture-a", "fixture-device", 2, ActivityMetric.STEPS, ZoneId.of("Asia/Kolkata"), day, day)
    fun grant(s: ActivityScope = scope, revoked: Boolean = false) = PreviewGrant(s, instant.minusSeconds(1), instant.plusSeconds(10), true, revoked)
    val clock = MutablePreviewClock(instant)
    var current: PreviewGrant? = grant()
    var foreground = true
    var reads = 0
    val gate = ForegroundPreviewConsent(PreviewGrantSource { reads++; current }, clock)
    fun reset() { current = grant(); foreground = true; clock.now = instant; reads = 0 }
    fun held(): HeldPermission = HeldPermission().also { h -> h.start { gate.allowedWithPermission(scope, { foreground }, h::read) } }
    fun test(name: String, action: () -> Unit) { reset(); action(); println("PASS $name") }
    test("baseline stale consent after awaited permission reproduced") {
        val h = HeldPermission(); h.start { foreground && gate.allowed(scope) && h.read() }
        check(h.pending != null); current = grant(revoked = true); h.release(true)
        check(h.outcome!!.getOrThrow() && reads == 1)
    }
    test("exact current grant permits only after second independent lookup") {
        val h = held(); check(reads == 1); h.release(true)
        check(h.outcome!!.getOrThrow() && reads == 2)
    }
    test("revocation or scope replacement while provider waits denies") {
        for (replacement in listOf(null, grant(revoked = true), grant(scope.copy(profile = "fixture-b")), grant(scope.copy(epoch = 3)))) {
            reset(); val h = held(); current = replacement; h.release(true)
            check(!h.outcome!!.getOrThrow() && reads == 2)
        }
    }
    test("backgrounding or expiry during provider wait denies") {
        var h = held(); foreground = false; h.release(true); check(!h.outcome!!.getOrThrow())
        reset(); h = held(); clock.now = instant.plusSeconds(10); h.release(true); check(!h.outcome!!.getOrThrow())
    }
    test("initial denial does not invoke provider; denied permission is not released") {
        current = null; var h = held(); check(h.pending == null && !h.outcome!!.getOrThrow())
        reset(); h = held(); h.release(false); check(!h.outcome!!.getOrThrow())
    }
    test("provider cancellation propagates, never releases an affirmative result") {
        val h = held(); h.pending!!.resumeWithException(CancellationException("fixture"))
        check(h.outcome!!.exceptionOrNull() is CancellationException)
    }
}
