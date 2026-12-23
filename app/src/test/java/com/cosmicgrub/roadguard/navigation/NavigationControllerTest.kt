package com.cosmicgrub.roadguard.navigation

import com.cosmicgrub.roadguard.data.*
import com.cosmicgrub.roadguard.domain.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class NavigationControllerTest {
    private val point = GeoPoint(31.0, -97.0)
    private val places = object : PlaceSearchProvider {
        override suspend fun search(query: String, near: GeoPoint?) =
            listOf(PlaceSuggestion("1", query, "result", point))
    }

    @Test fun rejectsRouteWithoutIndependentZeroTollVerification() = runBlocking {
        val routing = object : NavigationRouteProvider {
            override suspend fun routes(origin: GeoPoint, destination: GeoPoint, policy: RoutePolicy) =
                listOf(RouteOption(
                    RouteCandidate("fast", 1000.0, 60.0, 0, false, 0, 0, 0.0),
                    listOf(origin, destination),
                    RouteFirewall.inspect(RouteCandidate("fast", 1000.0, 60.0, 0, false, 0, 0, 0.0), policy),
                    zeroTollVerified = false
                ))
        }
        assertEquals(0, NavigationController(places, routing).route(point, point).size)
    }

    @Test fun ranksRoutesByPolicyScore() = runBlocking {
        fun option(id: String, seconds: Double, weather: Double) =
            RouteOption(RouteCandidate(id, 1.0, seconds, 0, false, 0, 0, weather), listOf(point), emptyList(), true)
        val routing = object : NavigationRouteProvider {
            override suspend fun routes(origin: GeoPoint, destination: GeoPoint, policy: RoutePolicy) =
                listOf(option("risky", 400.0, 1.0), option("clean", 600.0, 0.0))
        }
        assertEquals(listOf("clean", "risky"), NavigationController(places, routing).route(point, point).map { it.candidate.id })
    }
}
