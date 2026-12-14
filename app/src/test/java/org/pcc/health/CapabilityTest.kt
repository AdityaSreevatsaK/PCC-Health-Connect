package org.pcc.health

import org.junit.Test
import org.junit.Assert.assertEquals

class CapabilityTest {
    @Test fun failsClosedForEveryCapability() { assertEquals(6, runCapabilityChecks()) }
}
