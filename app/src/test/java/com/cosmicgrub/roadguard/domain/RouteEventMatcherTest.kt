package com.cosmicgrub.roadguard.domain

import com.cosmicgrub.roadguard.data.GeoPoint
import org.junit.Assert.*
import org.junit.Test

class RouteEventMatcherTest {
    private fun event(id: String, lat: Double, lon: Double, expires: Long? = null) = RoadEvent(
        id, RoadEventType.CONSTRUCTION, lat, lon, 3, 1.0, "test", 0, 0, expires
    )

    @Test fun matchesNearbyAndRejectsDistantEvents() {
        val route = listOf(GeoPoint(31.0, -97.0), GeoPoint(31.01, -97.0))
        val impacts = RouteEventMatcher.impacts(route, listOf(
            event("near", 31.005, -97.0005),
            event("far", 31.005, -97.1)
        ), corridorMeters = 250.0, nowEpochMs = 1000)
        assertEquals(listOf("near"), impacts.map { it.event.id })
    }

    @Test fun expiredEventsDoNotAffectRoute() {
        val route = listOf(GeoPoint(31.0, -97.0), GeoPoint(31.01, -97.0))
        assertTrue(RouteEventMatcher.impacts(route, listOf(event("old", 31.005, -97.0, 999)), nowEpochMs = 1000).isEmpty())
    }

    private val route = listOf(GeoPoint(31.0, -97.0), GeoPoint(31.02, -97.0))
    private val base = event("e", 31.01, -97.0)

    private fun impact(event: RoadEvent, geometry: List<GeoPoint> = route, now: Long = 1000) =
        RouteEventMatcher.impacts(geometry, listOf(event), nowEpochMs = now).singleOrNull()

    @Test fun eventsThatHaveNotStartedAreIgnored() {
        assertNull(impact(base.copy(firstSeenEpochMs = 5000)))
    }

    @Test fun eventsStartingBeforeArrivalCountAsUncertain() {
        fun during(start: Long) = RouteEventMatcher.impacts(
            route, listOf(base.copy(firstSeenEpochMs = start)), nowEpochMs = 1000, arrivalEpochMs = 5000
        ).singleOrNull()
        assertFalse(during(1000)!!.timingUncertain)
        assertTrue(during(5000)!!.timingUncertain)
        assertNull(during(5001))
    }

    @Test fun anUndatedClosureTurnsUncertainInsteadOfVanishing() {
        val day = 86_400_000L
        val closure = base.copy(type = RoadEventType.ROAD_CLOSURE)
        assertFalse(impact(closure, now = 6 * day)!!.timingUncertain)
        assertTrue(impact(closure, now = 8 * day)!!.timingUncertain)
        assertNull(impact(closure.copy(expiresAtEpochMs = 7 * day), now = 8 * day))
    }

    @Test fun eventsWithoutADeadlineGoStale() {
        val day = 86_400_000L
        assertNotNull(impact(base, now = 6 * day))
        assertNull(impact(base, now = 8 * day))
        assertNull(impact(base.copy(type = RoadEventType.SEVERE_WEATHER), now = day))
        assertNotNull(impact(base.copy(type = RoadEventType.SPEED_CAMERA), now = 400 * day))
    }

    @Test fun longPathIsMatchedAwayFromItsMidpoint() {
        val path = listOf(GeoPoint(31.015, -97.0), GeoPoint(31.03, -97.0), GeoPoint(31.2, -97.0))
        assertTrue(impact(base.copy(latitude = 31.03, points = path, path = path))!!.onRoute)
    }

    @Test fun crossingAndParallelRoadsAreNotTheRoutedRoad() {
        val crossing = listOf(GeoPoint(31.01, -97.01), GeoPoint(31.01, -96.99))
        assertFalse(impact(base.copy(points = crossing, path = crossing))!!.onRoute)
        // About 95 m east of the route.
        val parallel = listOf(GeoPoint(31.0, -96.999), GeoPoint(31.02, -96.999))
        assertFalse(impact(base.copy(points = parallel, path = parallel))!!.onRoute)
    }

    @Test fun areaIsMatchedByCoverageNotByItsCentre() {
        val county = listOf(GeoPoint(30.0, -98.0), GeoPoint(30.0, -90.0), GeoPoint(31.01, -90.0), GeoPoint(31.01, -98.0))
        val alert = base.copy(latitude = 30.5, longitude = -94.0, type = RoadEventType.SNOW, areas = listOf(county))
        assertEquals(0.0, impact(alert)!!.distanceToRouteMeters, 0.0)
        val acrossOnly = listOf(GeoPoint(31.009, -97.5), GeoPoint(31.009, -96.5), GeoPoint(31.011, -96.5), GeoPoint(31.011, -97.5))
        assertEquals(0.0, impact(alert.copy(areas = listOf(acrossOnly)))!!.distanceToRouteMeters, 0.0)
        assertNull(impact(alert.copy(areas = listOf(county.map { it.copy(latitude = it.latitude - 1) }))))
    }

    @Test fun matchesAcrossTheAntimeridian() {
        val pacific = listOf(GeoPoint(0.0, 179.9), GeoPoint(0.0, -179.9))
        assertTrue(impact(event("p", 0.0, -179.95), pacific)!!.onRoute)
        assertNull(impact(event("far", 0.0, 0.0), pacific))
    }
}
