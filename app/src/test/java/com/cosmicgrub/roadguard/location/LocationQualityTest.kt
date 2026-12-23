package com.cosmicgrub.roadguard.location

import com.cosmicgrub.roadguard.data.GeoPoint
import org.junit.Assert.*
import org.junit.Test

class LocationQualityTest {
    private fun fix(atMs: Long, accuracy: Float) =
        DriverLocation(GeoPoint(31.0, -97.0), accuracy, timestampEpochMs = atMs)

    @Test fun oldOrVagueCachedFixIsRejected() {
        assertTrue(LocationQuality.isUsableCached(fix(1_000_000, 20f), 1_060_000))
        assertFalse(LocationQuality.isUsableCached(fix(1_000_000, 20f), 1_200_000))
        assertFalse(LocationQuality.isUsableCached(fix(1_000_000, 5_000f), 1_000_001))
    }

    @Test fun networkFixTakesOverOnlyWhenGpsGoesQuiet() {
        val gps = fix(100_000, 5f)
        assertFalse(LocationQuality.prefer(gps, fix(101_000, 40f)))
        assertTrue(LocationQuality.prefer(gps, fix(101_000, 6f)))
        assertTrue(LocationQuality.prefer(gps, fix(131_000, 40f)))
        assertFalse("wall clocks disagree", LocationQuality.prefer(gps.copy(timestampEpochMs = 0), fix(101_000, 40f)))
        assertFalse(LocationQuality.prefer(gps, fix(99_000, 1f)))
        assertTrue(LocationQuality.prefer(null, fix(1, 900f)))
    }
}
