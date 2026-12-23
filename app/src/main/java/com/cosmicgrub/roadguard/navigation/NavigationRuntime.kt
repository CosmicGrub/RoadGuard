package com.cosmicgrub.roadguard.navigation

import com.cosmicgrub.roadguard.data.ExternalNavigationAdapter
import com.cosmicgrub.roadguard.data.IndependentTollRouteProvider
import com.cosmicgrub.roadguard.data.IntelligentNavigationRouteProvider
import com.cosmicgrub.roadguard.data.NavigationRouteProvider
import com.cosmicgrub.roadguard.data.NwsRoadEventProvider
import com.cosmicgrub.roadguard.data.RoadGuardBackendTollEvidence
import com.cosmicgrub.roadguard.data.RoadGuardTollVerifierConfig
import com.cosmicgrub.roadguard.data.RouteEventSource
import com.cosmicgrub.roadguard.data.WzdxFeed
import com.cosmicgrub.roadguard.data.WzdxRoadEventProvider

class NavigationRuntime(
    provider: ExternalNavigationAdapter,
    tollVerificationEndpoint: String? = null,
    tollAccessTokenProvider: suspend () -> String? = { null },
    workZoneFeeds: List<WzdxFeed> = emptyList(),
    eventSources: List<RouteEventSource> =
        listOf(NwsRoadEventProvider()) + listOfNotNull(
            workZoneFeeds.takeIf { it.isNotEmpty() }?.let { WzdxRoadEventProvider(it) }
        )
) {
    private val informed = IntelligentNavigationRouteProvider(provider, eventSources)

    // Toll evidence goes last: the step above rebuilds the firewall checks it updates.
    private val routing: NavigationRouteProvider =
        if (tollVerificationEndpoint.isNullOrBlank()) informed
        else IndependentTollRouteProvider(
            informed,
            RoadGuardBackendTollEvidence(RoadGuardTollVerifierConfig(tollVerificationEndpoint, tollAccessTokenProvider))
        )

    val controller = NavigationController(places = provider, routing = routing)
}
