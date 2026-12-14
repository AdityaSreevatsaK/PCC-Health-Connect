package org.pcc.health

// This exact test function is shared by the standalone JVM check and the Gradle unit test.
fun runCapabilityChecks(): Int {
    var count = 0
    fun verify(expected: ProviderAvailability, probe: () -> ProviderAvailability) {
        val result = inspectCapability(probe)
        check(result.availability == expected)
        check(!result.mayReadRecords && !result.mayUpload)
        count++
        println("PASS capability: ${expected.name}; read/upload denied")
    }
    for (availability in ProviderAvailability.entries) verify(availability) { availability }
    verify(ProviderAvailability.UNKNOWN) { throw SecurityException("synthetic") }
    verify(ProviderAvailability.UNKNOWN) { throw NoClassDefFoundError("synthetic") }
    return count
}
fun main() { println("${runCapabilityChecks()} checks passed (pure JVM only)") }
