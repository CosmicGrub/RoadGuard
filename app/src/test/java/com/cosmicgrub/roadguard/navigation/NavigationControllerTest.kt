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
        assertEquals(0, NavigationController(places, routing).route(point, point, RoutePolicy()).size)
    }

    private fun controller(vararg candidates: RouteCandidate) = NavigationController(places, object : NavigationRouteProvider {
        override suspend fun routes(origin: GeoPoint, destination: GeoPoint, policy: RoutePolicy) = candidates.map {
            RouteOption(it, listOf(origin, destination), RouteFirewall.inspect(it, policy), zeroTollVerified = false)
        }
    })

    private val safe = RouteCandidate("safe", 1000.0, 600.0, 0, false, 0, 0, 0.0)
    private val stormy = safe.copy(id = "stormy", durationSeconds = 500.0, weatherRisk = 1.0)

    @Test fun switchesDecideTheOrder() = runBlocking {
        val on = RoutePolicy(tollsAllowed = true)
        val both = controller(stormy, safe)
        assertEquals("safe", both.route(point, point, on).first().candidate.id)
        assertEquals("stormy", both.route(point, point, on.copy(avoidSevereWeather = false)).first().candidate.id)
    }

    @Test fun allowingTollsShowsUnverifiedRoutes() = runBlocking {
        assertEquals(1, controller(safe).route(point, point, RoutePolicy(tollsAllowed = true)).size)
        assertEquals(0, controller(safe).route(point, point, RoutePolicy(tollsAllowed = false)).size)
    }
}
