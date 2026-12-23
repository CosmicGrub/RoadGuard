package com.cosmicgrub.roadguard.navigation

import com.cosmicgrub.roadguard.data.BoundedRoadEventProvider
import com.cosmicgrub.roadguard.data.ExternalNavigationAdapter
import com.cosmicgrub.roadguard.data.IndependentTollRouteProvider
import com.cosmicgrub.roadguard.data.IntelligentNavigationRouteProvider
import com.cosmicgrub.roadguard.data.NavigationRouteProvider
import com.cosmicgrub.roadguard.data.RoadGuardBackendTollEvidence
import com.cosmicgrub.roadguard.data.RoadGuardTollVerifierConfig
import com.cosmicgrub.roadguard.domain.RoutePolicy

class NavigationRuntime(
    provider: ExternalNavigationAdapter,
    tollVerificationEndpoint: String? = null,
    policy: RoutePolicy = RoutePolicy(),
    intelligence: List<BoundedRoadEventProvider> = emptyList()
) {
    // Toll verification wraps road intelligence, which rebuilds the firewall checks it would overwrite.
    private val informed: NavigationRouteProvider = IntelligentNavigationRouteProvider(provider, intelligence)

    private val routing: NavigationRouteProvider =
        if (tollVerificationEndpoint.isNullOrBlank()) informed
        else IndependentTollRouteProvider(
            informed,
            RoadGuardBackendTollEvidence(RoadGuardTollVerifierConfig(tollVerificationEndpoint))
        )

    val controller = NavigationController(
        places = provider,
        routing = routing,
        policy = policy
    )
}
