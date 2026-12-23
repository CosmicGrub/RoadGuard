package com.cosmicgrub.roadguard.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteFirewallTest {
    @Test fun tollCandidateIsBlocked() {
        val route = RouteCandidate("a", 1.0, 1.0, 2, false, 0, 0, 0.0)
        assertEquals(FirewallStatus.BLOCKED, RouteFirewall.inspect(route, RoutePolicy()).first().status)
    }

    @Test fun conditionsNobodyCheckedAreNeverVerified() {
        val route = RouteCandidate("a", 1.0, 1.0, 0, false, 0, 0, 0.0)
        assertTrue(RouteFirewall.inspect(route, RoutePolicy()).none { it.status == FirewallStatus.VERIFIED })
        val checked = RouteFirewall.inspect(route.copy(checked = setOf(RoadCondition.WEATHER)), RoutePolicy())
        assertEquals(listOf("Weather"), checked.filter { it.status == FirewallStatus.VERIFIED }.map { it.label })
    }

    @Test fun zeroReportedTollsStillNeedsIndependentVerification() {
        val route = RouteCandidate("a", 1.0, 1.0, 0, false, 0, 0, 0.0)
        assertEquals(FirewallStatus.WARNING, RouteFirewall.inspect(route, RoutePolicy()).first().status)
    }
}
