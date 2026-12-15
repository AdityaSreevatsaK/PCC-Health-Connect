package org.pcc.health

import java.security.MessageDigest

// Proposal v1 for the device-only ingest DTO. The identity and sequence/revision
// come from trusted enrolled scope and durable admission state, not UI or wire input.
// Zero expectedPriorRevision means explicitly no previous revision; S01 must ratify
// this sentinel and the exact scope, sequence and revision policy before activation.
class ActivityBatchIdentity(val batchId: String, val sequence: Long, val expectedPriorRevision: Long) {
    init {
        require(isActivityId(batchId))
        require(sequence in 1..MAX_WIRE_INTEGER && expectedPriorRevision in 0..MAX_WIRE_INTEGER)
    }
    override fun toString() = "ActivityBatchIdentity(redacted)"
}

interface ActivityBatchIdentitySource {
    // Read trusted prospective identity, sequence and revision for this exact scope.
    // No effect or independent sequence allocation here; the pending journal CAS
    // and server receipt/effect transaction must govern actual admission.
    fun next(scope: ActivityScope): ActivityBatchIdentity
}

class CanonicalActivityCodec(private val identities: ActivityBatchIdentitySource) : ActivityCodec {
    override fun encode(scope: ActivityScope, snapshots: List<DailySnapshot>): ActivityUpload =
        encodeCanonicalActivity(scope, snapshots, identities.next(scope))
}

// Canonical bytes: compact UTF-8 JSON, fixed field order, ASCII strings, integer
// decimal values, null preserved, unique ascending local dates. The digest is over
// the exact body bytes (not a field inside that body). Server recomputation and
// authenticated locator consistency checks are required. No raw cursor or secret.
fun encodeCanonicalActivity(scope: ActivityScope, snapshots: List<DailySnapshot>,
                            identity: ActivityBatchIdentity): ActivityUpload {
    require(snapshots.isNotEmpty() && snapshots.size <= 30)
    // Copy input once so subsequent mapping/validation/serialization use one view.
    val days = snapshots.toList()
    require(days.zipWithNext().all { (a, b) -> a.day < b.day })
    val metric = when (scope.metric) {
        ActivityMetric.STEPS -> "steps"
        ActivityMetric.DISTANCE_METRES -> "distanceMm"
    }
    val maxValue = when (scope.metric) {
        ActivityMetric.STEPS -> MAX_DAILY_STEPS
        ActivityMetric.DISTANCE_METRES -> MAX_DAILY_DISTANCE_MM
    }
    for (day in days) {
        require(day.day in scope.firstDay..scope.lastDay)
        val start = day.day.atStartOfDay(scope.zone).toInstant().toEpochMilli()
        val end = day.day.plusDays(1).atStartOfDay(scope.zone).toInstant().toEpochMilli()
        require(start < end && day.startMillis == start && day.endMillis == end)
        require(start in -MAX_WIRE_INTEGER..MAX_WIRE_INTEGER && end in -MAX_WIRE_INTEGER..MAX_WIRE_INTEGER)
        require(day.value == null || day.value in 0..maxValue)
    }
    // All interpolated strings are bounded, checked ASCII IDs, zone IDs or ISO dates.
    val body = buildString {
        append("{\"version\":1,\"profileId\":\"${scope.profile}\",\"deviceId\":\"${scope.device}\"")
        append(",\"authorityEpoch\":${scope.epoch},\"metric\":\"$metric\",\"zone\":\"${scope.zone.id}\"")
        append(",\"firstDay\":\"${scope.firstDay}\",\"lastDay\":\"${scope.lastDay}\"")
        append(",\"batchId\":\"${identity.batchId}\",\"sequence\":${identity.sequence},\"expectedPriorRevision\":${identity.expectedPriorRevision},\"days\":[")
        days.forEachIndexed { index, day ->
            if (index > 0) append(',')
            append("{\"localDate\":\"${day.day}\",\"startUtcMs\":${day.startMillis},\"endUtcMs\":${day.endMillis},\"value\":${day.value ?: "null"}}")
        }
        append("]}")
    }
    val bytes = body.toByteArray(Charsets.UTF_8)
    require(bytes.size <= 65536)
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {
        (it.toInt() and 0xff).toString(16).padStart(2, '0')
    }
    return ActivityUpload(scope, identity.batchId, digest, body)
}
