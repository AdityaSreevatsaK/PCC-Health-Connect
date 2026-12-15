package org.pcc.health

import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

// Foreground activity service. Ports are trusted, not supplied by UI or wire input.
// This module does not request permissions, access a device, or perform network I/O.
enum class ActivityMetric { STEPS, DISTANCE_METRES }
enum class Coverage { COMPLETE, PARTIAL, UNAVAILABLE }

internal const val MAX_WIRE_INTEGER = 9_007_199_254_740_991L
internal const val MAX_DAILY_STEPS = 1_000_000L
internal const val MAX_DAILY_DISTANCE_MM = 1_000_000_000L
internal fun isActivityId(value: String) = value.matches(Regex("[A-Za-z0-9_-]{1,128}"))

data class ActivityScope(val profile: String, val device: String, val epoch: Long,
                         val metric: ActivityMetric, val zone: ZoneId,
                         val firstDay: LocalDate, val lastDay: LocalDate) {
    init {
        require(isActivityId(profile) && isActivityId(device))
        require(epoch in 1..MAX_WIRE_INTEGER && ChronoUnit.DAYS.between(firstDay, lastDay) in 0L..29L)
        require(firstDay.year in 1900..9999 && lastDay.year in 1900..9999)
        require(zone.id.matches(Regex("[A-Za-z0-9_+./-]{1,128}")) && zone.id in ZoneId.getAvailableZoneIds())
    }
    override fun toString() = "ActivityScope(redacted)"
}

// Aggregate once per local day across sources; do not sum overlapping source totals.
// A null complete aggregate means no observed value, NOT a recorded zero or deletion.
data class DailyAggregate(val day: LocalDate, val coverage: Coverage,
                          val steps: Long? = null, val distanceMetres: Double? = null)
data class DailySnapshot(val day: LocalDate, val startMillis: Long, val endMillis: Long,
                         val value: Long?) // steps count or distance in integer millimetres

fun mapActivity(scope: ActivityScope, rows: List<DailyAggregate>): List<DailySnapshot> {
    require(rows.isNotEmpty() && rows.size <= 30 && rows.map { it.day }.distinct().size == rows.size)
    return rows.sortedBy { it.day }.map { row ->
        require(row.day in scope.firstDay..scope.lastDay && row.coverage == Coverage.COMPLETE)
        val start = row.day.atStartOfDay(scope.zone).toInstant().toEpochMilli()
        val end = row.day.plusDays(1).atStartOfDay(scope.zone).toInstant().toEpochMilli()
        require(start < end)
        val value = when (scope.metric) {
            ActivityMetric.STEPS -> {
                require(row.distanceMetres == null)
                row.steps?.also { require(it in 0..MAX_DAILY_STEPS) }
            }
            ActivityMetric.DISTANCE_METRES -> {
                require(row.steps == null)
                row.distanceMetres?.let {
                    require(it.isFinite() && it >= 0 && it <= 1_000_000.0)
                    Math.round(it * 1000.0).also { mm -> require(mm in 0..MAX_DAILY_DISTANCE_MM) }
                }
            }
        }
        DailySnapshot(row.day, start, end, value)
    }
}

// Source adapter owns Health Connect token capture BEFORE initial scan and must
// reconcile all old/new affected windows before returning Ready. Expired tokens,
// incomplete pages/history or changes outside this bounded scope must return Hold.
// The token is local-only, not part of a service upload or log.
class Cursor(val opaque: String) {
    init { require(opaque.isNotBlank() && opaque.length <= 4096) }
    override fun equals(other: Any?) = other is Cursor && opaque == other.opaque
    override fun hashCode() = opaque.hashCode()
    override fun toString() = "Cursor(redacted)"
}
sealed class ActivityRead {
    class Ready(val rows: List<DailyAggregate>, val next: Cursor) : ActivityRead()
    object Hold : ActivityRead()
}
interface ActivityReader { fun read(scope: ActivityScope, cursor: Cursor?): ActivityRead }
interface ActivityConsent {
    // Must check current provider, metric grant, explicit consent, enrolled device/profile,
    // authority epoch and revocation on every invocation. Unknown is false.
    fun allowed(scope: ActivityScope): Boolean
}

// Codec is the integration seam for S01's canonical scoped digest/receipt contract.
// Its implementation must produce an immutable exact request bound to the scope and ID.
// No local cursor, owner OAuth token or raw activity records may enter the wire body.
class ActivityUpload(val scope: ActivityScope, val batchId: String,
                     val digest: String, val body: String) {
    init {
        require(isActivityId(batchId))
        require(digest.matches(Regex("[0-9a-f]{64}")))
        require(body.isNotBlank() && body.length <= 65536 && body.toByteArray(Charsets.UTF_8).size <= 65536)
    }
    override fun toString() = "ActivityUpload(redacted)"
}
interface ActivityCodec { fun encode(scope: ActivityScope, snapshots: List<DailySnapshot>): ActivityUpload }
data class ActivityReceipt(val scope: ActivityScope, val batchId: String, val digest: String)
sealed class UploadOutcome {
    class Accepted(val receipt: ActivityReceipt) : UploadOutcome()
    object Uncertain : UploadOutcome()
    object Rejected : UploadOutcome()
}
interface ActivityReceiptLookup {
    // Read-only lookup by exact scoped batch ID and digest. Absence is not proof of no effect.
    fun find(upload: ActivityUpload): ActivityReceipt?
}
interface ActivityTransport {
    // Device-authenticated, canonical POST /api/v1/health/ingest when enabled.
    // Accepted requires verified durable atomic receipt/effect, not a bare HTTP 2xx.
    fun send(upload: ActivityUpload): UploadOutcome
}
class PendingActivity(val upload: ActivityUpload, val next: Cursor)
class ActivityCheckpoint(val cursor: Cursor?, val pending: PendingActivity? = null)
interface ActivityJournal {
    // Implement encrypted durable storage, one key per exact scope, atomic CAS.
    // The same snapshot instance/opaque version must be compared; never overwrite
    // another writer or reinitialise a missing/corrupt checkpoint silently.
    fun load(scope: ActivityScope): ActivityCheckpoint?
    fun replace(scope: ActivityScope, expected: ActivityCheckpoint, next: ActivityCheckpoint): Boolean
}
enum class ActivitySyncResult { ACKNOWLEDGED, DENIED, HOLD, PENDING, CONFLICT }

class ActivitySync(private val consent: ActivityConsent, private val reader: ActivityReader,
                   private val codec: ActivityCodec, private val journal: ActivityJournal,
                   private val transport: ActivityTransport) {
    // Ordinary refresh never resends a pending or uncertain request. Reconciliation
    // reads a trusted receipt; no automatic resend or absence-based rearming.
    fun reconcile(scope: ActivityScope, lookup: ActivityReceiptLookup): ActivitySyncResult {
        return try {
            if (!consent.allowed(scope)) return ActivitySyncResult.DENIED
            val before = journal.load(scope) ?: return ActivitySyncResult.HOLD
            val pending = before.pending ?: return ActivitySyncResult.HOLD
            if (pending.upload.scope != scope) return ActivitySyncResult.DENIED
            val receipt = lookup.find(pending.upload) ?: return ActivitySyncResult.PENDING
            acknowledge(scope, before, receipt)
        } catch (_: Exception) { ActivitySyncResult.HOLD }
    }

    private fun acknowledge(scope: ActivityScope, before: ActivityCheckpoint,
                            receipt: ActivityReceipt): ActivitySyncResult {
        val pending = before.pending ?: return ActivitySyncResult.HOLD
        if (pending.upload.scope != scope || receipt.scope != scope ||
            receipt.batchId != pending.upload.batchId || receipt.digest != pending.upload.digest)
            return ActivitySyncResult.PENDING
        if (!consent.allowed(scope)) return ActivitySyncResult.DENIED
        return if (journal.replace(scope, before, ActivityCheckpoint(pending.next)))
            ActivitySyncResult.ACKNOWLEDGED else ActivitySyncResult.CONFLICT
    }

    fun refresh(scope: ActivityScope): ActivitySyncResult {
        return try {
            if (!consent.allowed(scope)) return ActivitySyncResult.DENIED
            val before = journal.load(scope) ?: return ActivitySyncResult.HOLD
            if (before.pending != null) return ActivitySyncResult.PENDING
            val read = reader.read(scope, before.cursor)
            if (read !is ActivityRead.Ready) return ActivitySyncResult.HOLD
            val snapshots = mapActivity(scope, read.rows)
            // Initial bounded scan must cover every day before checkpoint advances.
            if (before.cursor == null && snapshots.size.toLong() != ChronoUnit.DAYS.between(scope.firstDay, scope.lastDay) + 1)
                return ActivitySyncResult.HOLD
            if (!consent.allowed(scope)) return ActivitySyncResult.DENIED
            val upload = codec.encode(scope, snapshots)
            if (upload.scope != scope) return ActivitySyncResult.DENIED
            val pending = ActivityCheckpoint(before.cursor, PendingActivity(upload, read.next))
            if (!journal.replace(scope, before, pending)) return ActivitySyncResult.CONFLICT
            // Durable pending request exists BEFORE any external effect.
            if (!consent.allowed(scope)) return ActivitySyncResult.DENIED
            val outcome = transport.send(upload)
            if (outcome !is UploadOutcome.Accepted) return ActivitySyncResult.PENDING
            acknowledge(scope, pending, outcome.receipt)
        } catch (_: Exception) {
            // Never log potentially identifying data or discard a pending upload.
            ActivitySyncResult.HOLD
        }
    }
}
