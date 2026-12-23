package com.cosmicgrub.roadguard.domain

import com.cosmicgrub.roadguard.data.GeoPoint
import com.cosmicgrub.roadguard.domain.EventShape.*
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

    private val northbound = listOf(GeoPoint(31.0, -97.0), GeoPoint(31.05, -97.0))
    private val hour = 3_600_000L

    private fun near(shape: EventShape) =
        RouteEventMatcher.impacts(northbound, listOf(event("e", 0.0, 0.0).copy(shape = shape)), nowEpochMs = 1000).size == 1

    @Test fun reportWithoutAnEndTimeAgesOut() {
        val crash = event("c", 31.005, -97.0).copy(type = RoadEventType.CRASH)
        assertEquals(1, RouteEventMatcher.impacts(northbound, listOf(crash), nowEpochMs = hour).size)
        assertTrue(RouteEventMatcher.impacts(northbound, listOf(crash), nowEpochMs = 3 * hour).isEmpty())
    }

    @Test fun eventThatHasNotStartedDoesNotAffectRoute() {
        val later = event("l", 31.005, -97.0).copy(firstSeenEpochMs = hour)
        assertTrue(RouteEventMatcher.impacts(northbound, listOf(later), nowEpochMs = 1000).isEmpty())
        val justIssued = later.copy(firstSeenEpochMs = 120_000)
        assertEquals(1, RouteEventMatcher.impacts(northbound, listOf(justIssued), nowEpochMs = 1000).size)
    }

    @Test fun areaMatchesWhenRouteIsInsideOrCrossesIt() {
        fun box(south: Double, north: Double, west: Double, east: Double) = Area(listOf(listOf(
            GeoPoint(south, west), GeoPoint(south, east), GeoPoint(north, east), GeoPoint(north, west), GeoPoint(south, west)
        )))
        assertTrue("county-sized polygon around the route", near(box(30.0, 32.0, -98.0, -96.0)))
        assertTrue("strip with no route vertex inside", near(box(31.02, 31.03, -97.5, -96.5)))
        assertFalse("elsewhere", near(box(31.02, 31.03, -96.9, -96.5)))
    }

    @Test fun closureMustFollowTheRoute() {
        fun on(vararg points: GeoPoint) = RouteEventMatcher.isOnRoute(Path(points.toList()), northbound)
        assertTrue("same road, same way", on(GeoPoint(31.01, -97.0), GeoPoint(31.02, -97.0)))
        assertFalse("opposite carriageway", on(GeoPoint(31.02, -97.0001), GeoPoint(31.01, -97.0001)))
        assertFalse("cross street", on(GeoPoint(31.01, -97.01), GeoPoint(31.01, -96.99)))
        assertFalse("parallel road 100 m away", on(GeoPoint(31.01, -97.00105), GeoPoint(31.02, -97.00105)))
    }

    @Test fun closureEndsMustBeReachedInOrder() {
        val start = GeoPoint(31.01, -97.0)
        val end = GeoPoint(31.02, -97.0)
        assertTrue(RouteEventMatcher.isOnRoute(Places(listOf(start, end)), northbound))
        assertFalse(RouteEventMatcher.isOnRoute(Places(listOf(end, start)), northbound))
    }

    @Test fun matchesAcrossTheAntimeridian() {
        val route = listOf(GeoPoint(0.0, 179.99), GeoPoint(0.0, -179.99))
        assertEquals(1, RouteEventMatcher.impacts(route, listOf(event("e", 0.0, -179.999)), nowEpochMs = 1000).size)
    }
}
