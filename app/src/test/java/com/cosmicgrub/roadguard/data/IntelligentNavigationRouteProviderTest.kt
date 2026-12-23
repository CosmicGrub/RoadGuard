package com.cosmicgrub.roadguard.data

import com.cosmicgrub.roadguard.domain.*
import com.cosmicgrub.roadguard.navigation.RouteOption
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class IntelligentNavigationRouteProviderTest {
    private val policy = RoutePolicy(tollsAllowed = true)

    @Test fun closureEnrichesRouteAndRebuildsFirewall() = runBlocking {
        val base = object : NavigationRouteProvider {
            override suspend fun routes(origin: GeoPoint, destination: GeoPoint, policy: RoutePolicy) = listOf(
                RouteOption(
                    RouteCandidate("r", 1000.0, 60.0, 0, false, 0, 0, 0.0),
                    listOf(GeoPoint(31.0,-97.0), GeoPoint(31.01,-97.0)),
                    emptyList(), true
                )
            )
        }
        val events = object : BoundedRoadEventProvider {
            override val layers = setOf(RoadEventLayer.CLOSURES)
            override suspend fun snapshot(routes: List<List<GeoPoint>>) = RoadEventSnapshot(listOf(
                RoadEvent("c", RoadEventType.ROAD_CLOSURE,31.005,-97.0,5,1.0,"DOT",0,1000,null)
            ), complete = true)
        }
        val route = IntelligentNavigationRouteProvider(base,listOf(events)){1000}
            .routes(GeoPoint(31.0,-97.0),GeoPoint(31.01,-97.0),policy).single()
        assertTrue(route.candidate.hasClosure)
        assertTrue(route.firewall.any { it.label == "Closures" && it.status == FirewallStatus.BLOCKED })
    }

    @Test fun providerFailureDoesNotEraseRoute() = runBlocking {
        val candidate = RouteCandidate("r",1000.0,60.0,0,false,0,0,0.0)
        val base = object : NavigationRouteProvider {
            override suspend fun routes(origin: GeoPoint,destination: GeoPoint,policy: RoutePolicy) =
                listOf(RouteOption(candidate,listOf(origin,destination),emptyList(),true))
        }
        val failed = object : BoundedRoadEventProvider {
            override val layers = setOf(RoadEventLayer.CLOSURES)
            override suspend fun snapshot(routes: List<List<GeoPoint>>): RoadEventSnapshot = error("feed unavailable")
        }
        val route = IntelligentNavigationRouteProvider(base,listOf(failed)){1000}
            .routes(GeoPoint(31.0,-97.0),GeoPoint(31.01,-97.0),policy).single()
        assertEquals(candidate, route.candidate)
        assertEquals(FirewallStatus.WARNING, route.firewall.single { it.label == "Closures" }.status)
    }

    private val line = listOf(GeoPoint(31.0, -97.0), GeoPoint(31.01, -97.0))

    private fun routing(count: Int) = object : NavigationRouteProvider {
        override suspend fun routes(origin: GeoPoint, destination: GeoPoint, policy: RoutePolicy) = List(count) {
            RouteOption(RouteCandidate("r$it", 1000.0, 60.0, 0, false, 0, 0, 0.0), line, emptyList(), true)
        }
    }

    private class Feed(private val result: RoadEventSnapshot) : BoundedRoadEventProvider {
        var calls = 0
        override val layers = setOf(RoadEventLayer.CLOSURES)
        override suspend fun snapshot(routes: List<List<GeoPoint>>) = result.also { calls++ }
    }

    private fun closure(verifiedAt: Long, expires: Long?) =
        RoadEvent("c", RoadEventType.ROAD_CLOSURE, 31.005, -97.0, 5, 1.0, "DOT", 0, verifiedAt, expires)

    @Test fun onlyACompleteLookupVerifiesClosures() = runBlocking {
        fun status(complete: Boolean) = runBlocking {
            IntelligentNavigationRouteProvider(routing(1), listOf(Feed(RoadEventSnapshot(emptyList(), complete)))) { 1000 }
                .routes(line[0], line[1], policy).single().firewall.single { it.label == "Closures" }.status
        }
        assertEquals(FirewallStatus.VERIFIED, status(true))
        assertEquals(FirewallStatus.WARNING, status(false))
    }

    @Test fun aClosureStartingDuringTheDriveIsUnconfirmedNotClear() = runBlocking {
        fun status(startsAt: Long) = runBlocking {
            val closure = closure(verifiedAt = 1000, expires = null).copy(firstSeenEpochMs = startsAt)
            IntelligentNavigationRouteProvider(routing(1), listOf(Feed(RoadEventSnapshot(listOf(closure), true)))) { 1000 }
                .routes(line[0], line[1], policy).single().firewall.single { it.label == "Closures" }.status
        }
        // The drive takes 60 s.
        assertEquals(FirewallStatus.BLOCKED, status(1000))
        assertEquals(FirewallStatus.WARNING, status(31_000))
        assertEquals(FirewallStatus.VERIFIED, status(62_000))
    }

    @Test fun aRouteTheSourceDoesNotCoverIsUnconfirmed() = runBlocking {
        val feed = Feed(RoadEventSnapshot(emptyList(), complete = true, uncoveredRoutes = setOf(1)))
        val statuses = IntelligentNavigationRouteProvider(routing(2), listOf(feed)) { 1000 }
            .routes(line[0], line[1], policy).map { route -> route.firewall.single { it.label == "Closures" }.status }
        assertEquals(listOf(FirewallStatus.VERIFIED, FirewallStatus.WARNING), statuses)
    }

    @Test fun oneSnapshotServesEveryAlternative() = runBlocking {
        val feed = Feed(RoadEventSnapshot(emptyList(), true))
        val routes = IntelligentNavigationRouteProvider(routing(4), listOf(feed)) { 1000 }.routes(line[0], line[1], policy)
        assertEquals(4, routes.size)
        assertEquals(1, feed.calls)
    }

    @Test fun freshestDuplicateObservationWins() = runBlocking {
        val stale = Feed(RoadEventSnapshot(listOf(closure(100, expires = 500)), true))
        val current = Feed(RoadEventSnapshot(listOf(closure(900, expires = 5000)), true))
        val route = IntelligentNavigationRouteProvider(routing(1), listOf(stale, current)) { 1000 }
            .routes(line[0], line[1], policy).single()
        assertTrue(route.candidate.hasClosure)
    }
}
