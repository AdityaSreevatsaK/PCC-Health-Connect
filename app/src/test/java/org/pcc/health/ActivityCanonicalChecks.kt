package org.pcc.health

import java.time.LocalDate
import java.time.ZoneId

fun main() {
    val first = LocalDate.parse("2026-03-08")
    val last = first.plusDays(1)
    val scope = ActivityScope("fixture-a", "fixture-device", 1L, ActivityMetric.STEPS, ZoneId.of("America/New_York"), first, last)
    val input = listOf(DailyAggregate(first, Coverage.COMPLETE, steps = 0), DailyAggregate(last, Coverage.COMPLETE))
    val days = mapActivity(scope, input)
    val identity = ActivityBatchIdentity("fixture-batch", 1, 0)
    val payload = encodeCanonicalActivity(scope, days, identity)
    val expected = """{"version":1,"profileId":"fixture-a","deviceId":"fixture-device","authorityEpoch":1,"metric":"steps","zone":"America/New_York","firstDay":"2026-03-08","lastDay":"2026-03-09","batchId":"fixture-batch","sequence":1,"expectedPriorRevision":0,"days":[{"localDate":"2026-03-08","startUtcMs":1772946000000,"endUtcMs":1773028800000,"value":0},{"localDate":"2026-03-09","startUtcMs":1773028800000,"endUtcMs":1773115200000,"value":null}]}"""
    fun rejects(f: () -> Unit) { check(runCatching(f).isFailure) }
    fun test(name: String, f: () -> Unit) { f(); println("PASS $name") }
    test("canonical exact bytes, deterministic digest and DST/null/zero") {
        check(payload.body == expected)
        check(payload.digest == "3244f72fe1e0d3eecbaf92bbec11b0b30d20088fabedd955384627b7b6be503a")
        check(encodeCanonicalActivity(scope, days.toList(), identity).digest == payload.digest)
        check(payload.scope == scope && payload.batchId == identity.batchId)
    }
    test("shared step bound before pending staging") {
        check(mapActivity(scope, listOf(DailyAggregate(first, Coverage.COMPLETE, steps = 1_000_000))).single().value == 1_000_000L)
        rejects { mapActivity(scope, listOf(DailyAggregate(first, Coverage.COMPLETE, steps = 1_000_001))) }
        rejects { mapActivity(scope, listOf(DailyAggregate(first, Coverage.COMPLETE, steps = Long.MAX_VALUE))) }
    }
    test("scope rejects unsafe IDs, epochs and zone") {
        rejects { scope.copy(profile = "fixture a") }; rejects { scope.copy(device = "fixture\u0000x") }
        rejects { scope.copy(epoch = 0) }; rejects { scope.copy(epoch = MAX_WIRE_INTEGER + 1) }
        rejects { scope.copy(zone = ZoneId.of("+05:30")) }
        rejects { scope.copy(firstDay = LocalDate.of(0, 1, 1), lastDay = LocalDate.of(0, 1, 1)) }
    }
    test("shared 1900 date floor rejects old scopes before staging") {
        val minimum = LocalDate.of(1900, 1, 1)
        val below = minimum.minusDays(1)
        rejects { scope.copy(firstDay = below, lastDay = below) }
        rejects { scope.copy(firstDay = below, lastDay = minimum) }
        val atFloor = scope.copy(firstDay = minimum, lastDay = minimum)
        check(mapActivity(atFloor, listOf(DailyAggregate(minimum, Coverage.COMPLETE, steps = 0))).single().value == 0L)
    }
    test("identity rejects invalid ID and unsafe integers") {
        rejects { ActivityBatchIdentity("bad\"id", 1, 0) }; rejects { ActivityBatchIdentity("fixture", 0, 0) }
        rejects { ActivityBatchIdentity("fixture", MAX_WIRE_INTEGER + 1, 0) }
        rejects { ActivityBatchIdentity("fixture", 1, -1) }; rejects { ActivityBatchIdentity("fixture", 1, MAX_WIRE_INTEGER + 1) }
    }
    test("encoder rejects duplicate, unsorted and outside-scope days") {
        rejects { encodeCanonicalActivity(scope, listOf(days[0], days[0]), identity) }
        rejects { encodeCanonicalActivity(scope, days.reversed(), identity) }
        rejects { encodeCanonicalActivity(scope, listOf(days[0].copy(day = last.plusDays(1))), identity) }
        rejects { encodeCanonicalActivity(scope, emptyList(), identity) }
    }
    test("encoder rechecks UTC interval and metric bound") {
        rejects { encodeCanonicalActivity(scope, listOf(days[0].copy(startMillis = days[0].startMillis + 1)), identity) }
        rejects { encodeCanonicalActivity(scope, listOf(days[0].copy(endMillis = days[0].endMillis - 1)), identity) }
        rejects { encodeCanonicalActivity(scope, listOf(days[0].copy(value = 1_000_001)), identity) }
        rejects { encodeCanonicalActivity(scope, listOf(days[0].copy(value = -1)), identity) }
    }
    test("distance millimetres exact bound and distinct metric binding") {
        val distance = scope.copy(metric = ActivityMetric.DISTANCE_METRES)
        val max = mapActivity(distance, listOf(DailyAggregate(first, Coverage.COMPLETE, distanceMetres = 1_000_000.0)))
        check(max.single().value == 1_000_000_000L)
        check(encodeCanonicalActivity(distance, max, identity).body.contains("\"metric\":\"distanceMm\""))
        rejects { encodeCanonicalActivity(distance, listOf(max.single().copy(value = 1_000_000_001L)), identity) }
    }
    test("scope, sequence, prior revision, batch ID bind digest") {
        for (changed in listOf(scope.copy(profile = "fixture-b"), scope.copy(device = "fixture-other"), scope.copy(epoch = 2)))
            check(encodeCanonicalActivity(changed, days, identity).digest != payload.digest)
        for (changed in listOf(ActivityBatchIdentity("fixture-batch-2", 1, 0), ActivityBatchIdentity("fixture-batch", 2, 0), ActivityBatchIdentity("fixture-batch", 1, 1)))
            check(encodeCanonicalActivity(scope, days, changed).digest != payload.digest)
    }
    test("out-of-policy source never stages or uploads") {
        var writes = 0
        var encodes = 0
        var sends = 0
        val checkpoint = ActivityCheckpoint(null)
        val service = ActivitySync(object : ActivityConsent {
            override fun allowed(scope: ActivityScope) = true
        }, object : ActivityReader {
            override fun read(scope: ActivityScope, cursor: Cursor?) = ActivityRead.Ready(
                listOf(DailyAggregate(first, Coverage.COMPLETE, steps = 1_000_001)), Cursor("fixture-cursor"))
        }, object : ActivityCodec {
            override fun encode(scope: ActivityScope, snapshots: List<DailySnapshot>): ActivityUpload {
                encodes++
                error("unexpected encode")
            }
        }, object : ActivityJournal {
            override fun load(scope: ActivityScope) = checkpoint
            override fun replace(scope: ActivityScope, expected: ActivityCheckpoint, next: ActivityCheckpoint): Boolean {
                writes++
                return false
            }
        }, object : ActivityTransport {
            override fun send(upload: ActivityUpload): UploadOutcome { sends++; return UploadOutcome.Uncertain }
        })
        check(service.refresh(scope) == ActivitySyncResult.HOLD && writes == 0 && encodes == 0 && sends == 0)
    }
    test("trusted identity source invokes exact scoped codec, no secret or cursor") {
        var calls = 0
        val expectedScope = scope
        val codec = CanonicalActivityCodec(object : ActivityBatchIdentitySource {
            override fun next(scope: ActivityScope): ActivityBatchIdentity { check(scope == expectedScope); calls++; return identity }
        })
        val encoded = codec.encode(scope, days)
        check(calls == 1 && encoded.body == payload.body && encoded.digest == payload.digest)
        check(!encoded.body.contains("cursor") && !encoded.body.contains("token") && !encoded.toString().contains("fixture"))
    }
}
