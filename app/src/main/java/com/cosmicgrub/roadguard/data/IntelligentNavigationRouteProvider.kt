package com.cosmicgrub.roadguard.data

import com.cosmicgrub.roadguard.domain.RouteFirewall
import com.cosmicgrub.roadguard.domain.RouteIntelligence
import com.cosmicgrub.roadguard.domain.RoutePolicy
import com.cosmicgrub.roadguard.navigation.RouteOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

class IntelligentNavigationRouteProvider(
    private val routing: NavigationRouteProvider,
    private val intelligence: List<BoundedRoadEventProvider>,
    private val clock: () -> Long = System::currentTimeMillis
) : NavigationRouteProvider {
    override suspend fun routes(origin: GeoPoint, destination: GeoPoint, policy: RoutePolicy): List<RouteOption> {
        val options = routing.routes(origin, destination, policy)
        val geometries = options.map { it.geometry }.filter { it.isNotEmpty() }
        if (geometries.isEmpty() || intelligence.isEmpty()) return options

        // One snapshot per provider serves every alternative; providers bound their own latency.
        val snapshots = coroutineScope {
            intelligence.map { provider ->
                async { provider to (feedOrNull(PROVIDER_DEADLINE_MS) { provider.snapshot(geometries) } ?: UNAVAILABLE) }
            }.awaitAll()
        }
        fun checked(layer: RoadEventLayer) =
            snapshots.filter { (provider, _) -> layer in provider.layers }
                .let { covering -> covering.isNotEmpty() && covering.all { (_, snapshot) -> snapshot.complete } }

        val closuresChecked = checked(RoadEventLayer.CLOSURES)
        val weatherChecked = checked(RoadEventLayer.WEATHER)
        val events = snapshots.flatMap { (_, snapshot) -> snapshot.events }
            .groupBy { it.source + ":" + it.id }
            .map { (_, observations) -> observations.maxBy { it.lastVerifiedEpochMs } }
        val now = clock()
        return withContext(Dispatchers.Default) {
            options.map { option ->
                if (option.geometry.isEmpty()) return@map option
                val tripSeconds = option.candidate.durationSeconds + option.candidate.trafficDelaySeconds
                val summary = RouteIntelligence.summarize(option.geometry, events, now, now + (tripSeconds * 1000).toLong())
                val candidate = RouteIntelligence.apply(
                    option.candidate.copy(closuresChecked = closuresChecked, weatherChecked = weatherChecked),
                    summary
                )
                option.copy(candidate = candidate, firewall = RouteFirewall.inspect(candidate, policy))
            }
        }
    }

    private companion object {
        const val PROVIDER_DEADLINE_MS = FEED_DEADLINE_MS + 5_000L
        val UNAVAILABLE = RoadEventSnapshot(emptyList(), complete = false)
    }
}
