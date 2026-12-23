package com.cosmicgrub.roadguard.location

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FixFilterTest {
    @Test fun networkFillsInUntilGpsHasAFix() {
        val filter = FixFilter()
        assertTrue(filter.accept(fromGps = false, fixMs = 1_000, accuracyMeters = 900f))
        assertTrue(filter.accept(fromGps = true, fixMs = 2_000, accuracyMeters = 5f))
        assertFalse(filter.accept(fromGps = false, fixMs = 3_000, accuracyMeters = 20f))
        assertTrue(filter.accept(fromGps = false, fixMs = 12_000, accuracyMeters = 20f))
    }

    @Test fun aMuchCoarserNetworkFixDoesNotReplaceARecentGpsFix() {
        val filter = FixFilter()
        filter.accept(fromGps = true, fixMs = 0, accuracyMeters = 5f)
        assertFalse(filter.accept(fromGps = false, fixMs = 15_000, accuracyMeters = 900f))
        assertFalse(filter.accept(fromGps = false, fixMs = 15_000, accuracyMeters = null))
        // By now the car can be anywhere, so even a coarse position beats the old one.
        assertTrue(filter.accept(fromGps = false, fixMs = 121_000, accuracyMeters = 900f))

        filter.accept(fromGps = true, fixMs = 200_000, accuracyMeters = 60f)
        assertTrue(filter.accept(fromGps = false, fixMs = 215_000, accuracyMeters = 150f))
    }

    @Test fun staleCachedFixIsRejected() {
        assertTrue(FixFilter.isFresh(5_000))
        assertFalse(FixFilter.isFresh(3_600_000))
    }
}
