package com.cosmicgrub.roadguard.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class RouteFirewallTest {
    @Test fun tollCandidateIsBlocked() {
        val route = RouteCandidate("a", 1.0, 1.0, 2, false, 0, 0, 0.0)
        assertEquals(FirewallStatus.BLOCKED, RouteFirewall.inspect(route, RoutePolicy()).first().status)
    }

    @Test fun zeroReportedTollsStillNeedsIndependentVerification() {
        val route = RouteCandidate("a", 1.0, 1.0, 0, false, 0, 0, 0.0)
        assertEquals(FirewallStatus.WARNING, RouteFirewall.inspect(route, RoutePolicy()).first().status)
    }

    @Test fun missingRoadIntelligenceIsNotReportedAsVerified() {
        val route = RouteCandidate("a", 1.0, 1.0, 0, false, 0, 0, 0.0)
        fun status(route: RouteCandidate, label: String) =
            RouteFirewall.inspect(route, RoutePolicy()).single { it.label == label }.status
        assertEquals(FirewallStatus.WARNING, status(route, "Closures"))
        assertEquals(FirewallStatus.WARNING, status(route, "Weather"))
        val checked = route.copy(closuresChecked = true, weatherChecked = true)
        assertEquals(FirewallStatus.VERIFIED, status(checked, "Closures"))
        assertEquals(FirewallStatus.VERIFIED, status(checked, "Weather"))
    }
}
