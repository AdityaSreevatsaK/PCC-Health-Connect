package org.pcc.health

import java.time.LocalDate
import java.time.ZoneId

fun activitySyncChecks() {
    val day = LocalDate.parse("2026-03-08")
    val scope = ActivityScope("fixture-a", "fixture-device", 1, ActivityMetric.STEPS, ZoneId.of("America/New_York"), day, day)
    val rows = listOf(DailyAggregate(day, Coverage.COMPLETE, steps = 0))
    val next = Cursor("fixture-cursor")
    val digest = "a".repeat(64)
    val mapped = mapActivity(scope, rows).single()
    check(mapped.value == 0L && mapped.endMillis - mapped.startMillis == 23 * 3600_000L)
    check(mapActivity(scope, listOf(DailyAggregate(day, Coverage.COMPLETE))).single().value == null)
    val distanceScope = scope.copy(metric = ActivityMetric.DISTANCE_METRES)
    check(mapActivity(distanceScope, listOf(DailyAggregate(day, Coverage.COMPLETE, distanceMetres = 12.345))).single().value == 12345L)
    check(runCatching { mapActivity(scope, rows + rows) }.isFailure)
    check(runCatching { mapActivity(scope, listOf(DailyAggregate(day, Coverage.PARTIAL, steps = 3))) }.isFailure)
    check(runCatching { mapActivity(distanceScope, listOf(DailyAggregate(day, Coverage.COMPLETE, distanceMetres = Double.NaN))) }.isFailure)
    check(runCatching { ActivityUpload(scope, "fixture", digest, "é".repeat(32769)) }.isFailure)
    println("PASS mapping: DST, zero/missing, millimetres, duplicates, coverage, finite values, UTF-8 bound")
    class Journal : ActivityJournal {
        var state: ActivityCheckpoint? = ActivityCheckpoint(null)
        var denyWrite = false
        override fun load(scope: ActivityScope) = state
        override fun replace(scope: ActivityScope, expected: ActivityCheckpoint, next: ActivityCheckpoint): Boolean {
            if (denyWrite || state !== expected) return false
            state = next
            return true
        }
    }
    class Fixture {
        val journal = Journal()
        var consentChecks = 0
        var revokeAt = Int.MAX_VALUE
        var reads = 0
        var sends = 0
        var source: ActivityRead = ActivityRead.Ready(rows, next)
        var encodeScope = scope
        var outcome: UploadOutcome = UploadOutcome.Accepted(ActivityReceipt(scope, "fixture-batch", digest))
        val service = ActivitySync(object : ActivityConsent {
            override fun allowed(scope: ActivityScope) = ++consentChecks < revokeAt
        }, object : ActivityReader {
            override fun read(scope: ActivityScope, cursor: Cursor?): ActivityRead { reads++; return source }
        }, object : ActivityCodec {
            override fun encode(scope: ActivityScope, snapshots: List<DailySnapshot>) = ActivityUpload(encodeScope, "fixture-batch", digest, "fixture-only")
        }, journal, object : ActivityTransport {
            override fun send(upload: ActivityUpload): UploadOutcome {
                sends++
                check(journal.state?.pending?.upload === upload && journal.state?.cursor == null)
                return outcome
            }
        })
    }
    fun case(name: String, test: Fixture.() -> Unit) { Fixture().test(); println("PASS $name") }
    case("matching receipt commits cursor") { check(service.refresh(scope) == ActivitySyncResult.ACKNOWLEDGED && journal.state?.cursor == next && journal.state?.pending == null && sends == 1) }
    case("revoked before read") { revokeAt = 1; check(service.refresh(scope) == ActivitySyncResult.DENIED && reads == 0 && sends == 0) }
    case("revoked after read") { revokeAt = 2; check(service.refresh(scope) == ActivitySyncResult.DENIED && sends == 0 && journal.state?.pending == null) }
    case("revoked after staging") { revokeAt = 3; check(service.refresh(scope) == ActivitySyncResult.DENIED && sends == 0 && journal.state?.pending != null) }
    case("revoked after receipt") { revokeAt = 4; check(service.refresh(scope) == ActivitySyncResult.DENIED && sends == 1 && journal.state?.cursor == null && journal.state?.pending != null) }
    case("uncertainty preserved, refresh cannot resend") { outcome = UploadOutcome.Uncertain; check(service.refresh(scope) == ActivitySyncResult.PENDING && service.refresh(scope) == ActivitySyncResult.PENDING && sends == 1 && journal.state?.cursor == null) }
    case("trusted receipt reconciles without sending again") {
        outcome = UploadOutcome.Uncertain
        check(service.refresh(scope) == ActivitySyncResult.PENDING)
        check(service.reconcile(scope, object : ActivityReceiptLookup {
            override fun find(upload: ActivityUpload) = ActivityReceipt(scope, upload.batchId, upload.digest)
        }) == ActivitySyncResult.ACKNOWLEDGED && sends == 1 && journal.state?.cursor == next)
    }
    case("absent receipt never rearms") {
        outcome = UploadOutcome.Uncertain
        check(service.refresh(scope) == ActivitySyncResult.PENDING)
        check(service.reconcile(scope, object : ActivityReceiptLookup {
            override fun find(upload: ActivityUpload): ActivityReceipt? = null
        }) == ActivitySyncResult.PENDING && service.refresh(scope) == ActivitySyncResult.PENDING && sends == 1)
    }
    case("foreign receipt held") { outcome = UploadOutcome.Accepted(ActivityReceipt(scope.copy(profile = "fixture-b"), "fixture-batch", digest)); check(service.refresh(scope) == ActivitySyncResult.PENDING && journal.state?.cursor == null) }
    case("changed digest held") { outcome = UploadOutcome.Accepted(ActivityReceipt(scope, "fixture-batch", "b".repeat(64))); check(service.refresh(scope) == ActivitySyncResult.PENDING && journal.state?.cursor == null) }
    case("source hold preserves cursor") { source = ActivityRead.Hold; check(service.refresh(scope) == ActivitySyncResult.HOLD && sends == 0 && journal.state?.cursor == null) }
    case("journal conflict prevents send") { journal.denyWrite = true; check(service.refresh(scope) == ActivitySyncResult.CONFLICT && sends == 0) }
    case("foreign encoded scope denied") { encodeScope = scope.copy(profile = "fixture-b"); check(service.refresh(scope) == ActivitySyncResult.DENIED && sends == 0) }
    case("missing journal fails closed") { journal.state = null; check(service.refresh(scope) == ActivitySyncResult.HOLD && reads == 0) }
}

fun main() = activitySyncChecks()
