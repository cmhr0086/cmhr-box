package com.cmhr.box.core

import org.junit.Assert.*
import org.junit.Test

class UsageInfoTest {
    @Test fun missingTrafficAndRealZeroAreDistinct() {
        assertNull(UsageInfo.parse(null).displayedUsed)
        assertNull(UsageInfo.parse("total=100; download=bad").usageFraction)
        assertNull(UsageInfo.parse("upload=3; download=4").displayedTotal)
        assertEquals(7L, UsageInfo.parse("upload=3; download=4").displayedUsed)
        assertEquals(0L, UsageInfo.parse("download=0; total=12").displayedUsed)
        assertEquals(0.0, UsageInfo.parse("upload=0; total=12").usageFraction!!, 0.0)
        assertNull(UsageInfo.parse("upload=5; total=0").usageFraction)
        assertFalse(UsageInfo.parse("upload=89;total=100").warn)
        assertTrue(UsageInfo.parse("upload=10; download=80; total=100").warn)
        assertEquals(1.0, UsageInfo.parse("download=110; total=100").usageFraction!!, 0.0)
    }

    @Test fun unlimitedValuesAndOmittedExpiryAreKnown() {
        for (header in listOf("expire=0", "expire=-1", "upload=1; download=2; total=0")) {
            val info = UsageInfo.parse(header)
            assertTrue(header, info.expiryKnown)
            assertTrue(info.expire <= 0L)
        }
    }

    @Test fun missingOrMalformedMetadataDoesNotClaimUnlimitedValidity() {
        for (header in listOf(null, "", "nonsense", "upload=1; expire=broken", "expire=-2")) {
            assertFalse(UsageInfo.parse(header).expiryKnown)
        }
    }

    @Test fun finiteExpiryKeepsItsActualTimestamp() {
        val info = UsageInfo.parse("upload=1; expire=1900000000; total=100")
        assertTrue(info.expiryKnown)
        assertEquals(1900000000L, info.expire)
    }
}
