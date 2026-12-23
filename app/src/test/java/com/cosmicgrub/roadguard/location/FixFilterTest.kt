package com.cosmicgrub.roadguard.location

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FixFilterTest {
    @Test fun networkFillsInUntilGpsHasAFix() {
        val filter = FixFilter()
        assertTrue(filter.accept(fromGps = false, fixMs = 1_000))
        assertTrue(filter.accept(fromGps = true, fixMs = 2_000))
        assertFalse(filter.accept(fromGps = false, fixMs = 3_000))
        assertTrue(filter.accept(fromGps = false, fixMs = 12_000))
    }

    @Test fun staleCachedFixIsRejected() {
        assertTrue(FixFilter.isFresh(5_000))
        assertFalse(FixFilter.isFresh(3_600_000))
    }
}
