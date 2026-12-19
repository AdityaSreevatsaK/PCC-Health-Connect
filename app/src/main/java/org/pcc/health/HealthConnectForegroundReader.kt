package org.pcc.health

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Clock
import java.util.concurrent.CancellationException

// This reader is deliberately NOT ActivityReader: the aggregate preview cannot
// prove change-token completeness or deletion coverage. It never stages uploads.
class LocalActivityPreviewRow(val interval: PreviewInterval, val value: Long?) {
    override fun toString() = "LocalActivityPreviewRow(redacted)"
}
class LocalActivityPreview(val scope: ActivityScope, val rows: List<LocalActivityPreviewRow>) {
    override fun toString() = "LocalActivityPreview(redacted)"
}
class HealthConnectForegroundReader(private val context: Context,
                                    private val consent: ForegroundPreviewConsent,
                                    private val isForeground: () -> Boolean,
                                    private val clock: Clock) {
    companion object {
        fun readPermission(metric: ActivityMetric): String = when (metric) {
            ActivityMetric.STEPS -> HealthPermission.getReadPermission(StepsRecord::class)
            ActivityMetric.DISTANCE_METRES -> HealthPermission.getReadPermission(DistanceRecord::class)
        }
        // The trusted Activity may launch this contract with the one explicitly
        // selected read permission only, after separate profile/device consent.
        fun requestPermissionContract() = PermissionController.createRequestPermissionResultContract()
    }
    // Returns unavailable on denial, missing platform or invalid interval.
    // Null values in returned rows are unobserved, not zero. Partial today is
    // labelled; even closed days are not a completeness attestation.
    suspend fun read(scope: ActivityScope): LocalActivityPreview? {
        try {
            if (!isForeground() || !consent.allowed(scope)) return null
            val windows = previewIntervals(scope.zone, scope.firstDay, scope.lastDay, clock.instant())
            if (HealthConnectClient.getSdkStatus(context) != HealthConnectClient.SDK_AVAILABLE) return null
            val client = HealthConnectClient.getOrCreate(context)
            val permission = readPermission(scope.metric)
            suspend fun allowed(): Boolean = consent.allowedWithPermission(scope, isForeground) {
                permission in client.permissionController.getGrantedPermissions()
            }
            val rows = ArrayList<LocalActivityPreviewRow>(windows.size)
            for (window in windows) {
                if (!allowed()) return null
                val filter = TimeRangeFilter.between(window.start, window.end)
                val value = when (scope.metric) {
                    ActivityMetric.STEPS -> client.aggregate(AggregateRequest(
                        metrics = setOf(StepsRecord.COUNT_TOTAL), timeRangeFilter = filter
                    ))[StepsRecord.COUNT_TOTAL]?.also { require(it in 0..MAX_DAILY_STEPS) }
                    ActivityMetric.DISTANCE_METRES -> client.aggregate(AggregateRequest(
                        metrics = setOf(DistanceRecord.DISTANCE_TOTAL), timeRangeFilter = filter
                    ))[DistanceRecord.DISTANCE_TOTAL]?.inMeters?.let { metres ->
                        require(metres.isFinite() && metres in 0.0..1_000_000.0)
                        Math.round(metres * 1000.0).also { require(it in 0..MAX_DAILY_DISTANCE_MM) }
                    }
                }
                if (!allowed()) return null
                rows.add(LocalActivityPreviewRow(window, value))
            }
            return if (allowed()) LocalActivityPreview(scope, rows.toList()) else null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return null
        }
    }
}
