package com.cosmicgrub.roadguard.data

import com.cosmicgrub.roadguard.domain.*
import com.cosmicgrub.roadguard.navigation.RouteOption
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class IntelligentNavigationRouteProviderTest {
    private val from = GeoPoint(31.0, -97.0)
    private val to = GeoPoint(31.01, -97.0)
    private val policy = RoutePolicy(tollsAllowed = true)
    private val base = object : NavigationRouteProvider {
        override suspend fun routes(origin: GeoPoint, destination: GeoPoint, policy: RoutePolicy) = listOf(
            RouteOption(RouteCandidate("r", 1000.0, 60.0, 0, false, 0, 0, 0.0), listOf(origin, destination), emptyList(), true)
        )
    }

    private fun source(answer: suspend () -> RoadEventReport) = object : RouteEventSource {
        override suspend fun report(routes: List<List<GeoPoint>>) = answer()
    }

    private suspend fun route(vararg sources: RouteEventSource) =
        IntelligentNavigationRouteProvider(base, sources.toList()) { 1000 }.routes(from, to, policy).single()

    private fun RouteOption.status(label: String) = firewall.single { it.label == label }.status

    private fun closure(type: RoadEventType = RoadEventType.ROAD_CLOSURE, verified: Long = 0) =
        RoadEvent("c", type, 31.005, -97.0, 5, 1.0, "DOT", 0, verified, null)

    @Test fun closureEnrichesRouteAndRebuildsFirewall() = runTest {
        val route = route(source { RoadEventReport(listOf(closure())) })
        assertTrue(route.candidate.hasClosure)
        assertEquals(FirewallStatus.BLOCKED, route.status("Closures"))
    }

    @Test fun answeredSourceVerifiesOnlyWhatItCovers() = runTest {
        val route = route(source { RoadEventReport(emptyList(), setOf(RoadCondition.WEATHER)) })
        assertEquals(FirewallStatus.VERIFIED, route.status("Weather"))
        assertEquals(FirewallStatus.NOT_CHECKED, route.status("Closures"))
    }

    @Test fun failedSourceKeepsRouteButVerifiesNothing() = runTest {
        val route = route(source { error("feed unavailable") })
        assertFalse(route.candidate.hasClosure)
        assertTrue(route.firewall.none { it.status == FirewallStatus.VERIFIED })
    }

    @Test fun hangingSourceDoesNotHoldBackTheOthers() = runTest {
        val route = route(source { awaitCancellation() }, source { RoadEventReport(listOf(closure())) })
        assertTrue(route.candidate.hasClosure)
        assertEquals(FirewallStatus.NOT_CHECKED, route.status("Weather"))
    }

    @Test fun weatherServiceIsNotSentTheRouteWhenWeatherIsOff() = runTest {
        var requests = 0
        val http = object : SimpleHttpClient() {
            override suspend fun get(url: String, headers: Map<String, String>): String {
                requests++
                return """{"features":[]}"""
            }
        }
        val provider = IntelligentNavigationRouteProvider(base, listOf(NwsRoadEventProvider(http))) { 1000 }
        provider.routes(from, to, policy.copy(avoidSevereWeather = false))
        assertEquals(0, requests)
        provider.routes(from, to, policy.copy(avoidSevereWeather = true))
        assertTrue(requests > 0)
    }

    @Test fun newestCopyOfADuplicateWins() = runTest {
        val old = closure(verified = 1)
        val reopened = closure(RoadEventType.CONSTRUCTION, verified = 2)
        assertFalse(route(source { RoadEventReport(listOf(old, reopened)) }).candidate.hasClosure)
    }
}
