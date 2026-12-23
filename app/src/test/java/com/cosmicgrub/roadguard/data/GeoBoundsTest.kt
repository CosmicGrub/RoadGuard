package com.cosmicgrub.roadguard.data

import org.junit.Assert.*
import org.junit.Test

class GeoBoundsTest {
    @Test fun boundsCoverRouteWithPadding() {
        val b = GeoBounds.around(listOf(GeoPoint(31.0,-97.0), GeoPoint(32.0,-96.0)), 0.1)!!
        assertEquals(30.9, b.south, 0.0001)
        assertEquals(-97.1, b.west, 0.0001)
        assertEquals(32.1, b.north, 0.0001)
        assertEquals(-95.9, b.east, 0.0001)
    }

    @Test fun antimeridianRouteKeepsANarrowCorridor() {
        val b = GeoBounds.around(listOf(GeoPoint(0.0, 179.9), GeoPoint(0.0, -179.9)), 0.1)!!
        assertEquals(179.8, b.west, 0.0001)
        assertEquals(180.2, b.east, 0.0001)
        assertTrue(b.overlaps(GeoBounds(-1.0, -179.95, 1.0, -179.0)))
        assertFalse(b.overlaps(GeoBounds(-1.0, -10.0, 1.0, 10.0)))
    }
}
