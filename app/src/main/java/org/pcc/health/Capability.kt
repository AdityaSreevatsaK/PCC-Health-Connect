package org.pcc.health

// Provider availability is not permission, consent, data coverage or sync readiness.
enum class ProviderAvailability(val description: String) {
    UNAVAILABLE("SDK unavailable"),
    UPDATE_REQUIRED("Provider installation or update required"),
    AVAILABLE("SDK available; record access remains disabled"),
    UNKNOWN("Availability unknown; record access remains disabled")
}

data class Capability(val availability: ProviderAvailability) {
    val mayReadRecords: Boolean get() = false
    val mayUpload: Boolean get() = false
}

fun inspectCapability(probe: () -> ProviderAvailability): Capability = try {
    Capability(probe())
} catch (_: RuntimeException) {
    Capability(ProviderAvailability.UNKNOWN)
} catch (_: LinkageError) {
    Capability(ProviderAvailability.UNKNOWN)
}
