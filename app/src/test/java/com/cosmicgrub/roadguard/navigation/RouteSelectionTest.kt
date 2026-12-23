package com.cosmicgrub.roadguard.navigation

import com.cosmicgrub.roadguard.domain.RouteCandidate
import com.cosmicgrub.roadguard.domain.RoutePolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class RouteSelectionTest {
    private fun option(id: String, seconds: Double) =
        RouteOption(RouteCandidate(id, 1.0, seconds, 0, false, 0, 0, 0.0), emptyList(), emptyList(), true)

    @Test fun defaultsToFastestEligibleRoute() {
        assertEquals("b", RouteSelection.select(listOf(option("a", 100.0), option("b", 50.0)), null)?.candidate?.id)
    }

    @Test fun respectsExplicitSelection() {
        assertEquals("a", RouteSelection.select(listOf(option("a", 100.0), option("b", 50.0)), "a")?.candidate?.id)
    }

    @Test fun defaultFollowsThePolicyScore() {
        val risky = option("risky", 400.0).let { it.copy(candidate = it.candidate.copy(weatherRisk = 1.0)) }
        val routes = listOf(risky, option("clean", 600.0))
        assertEquals("clean", RouteSelection.select(routes, null, RoutePolicy())?.candidate?.id)
        assertEquals("risky", RouteSelection.select(routes, null, RoutePolicy(avoidSevereWeather = false))?.candidate?.id)
    }
}
