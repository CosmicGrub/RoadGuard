package com.cosmicgrub.roadguard.data

import com.cosmicgrub.roadguard.domain.RouteFirewall
import com.cosmicgrub.roadguard.domain.RouteIntelligence
import com.cosmicgrub.roadguard.domain.RoutePolicy
import com.cosmicgrub.roadguard.navigation.RouteOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Adds road events to each route. A source that fails or is slow leaves its conditions unchecked. */
class IntelligentNavigationRouteProvider(
    private val routing: NavigationRouteProvider,
    private val sources: List<RouteEventSource>,
    private val timeoutMs: Long = SOURCE_DEADLINE_MS + 3_000,
    private val clock: () -> Long = System::currentTimeMillis
) : NavigationRouteProvider {
    override suspend fun routes(origin: GeoPoint, destination: GeoPoint, policy: RoutePolicy): List<RouteOption> {
        val options = routing.routes(origin, destination, policy)
        val geometries = options.map { it.geometry }.filter { it.size >= 2 }
        val asked = sources.filter { policy.avoidSevereWeather || !it.weatherOnly }
        if (geometries.isEmpty() || asked.isEmpty()) return options

        val reports = coroutineScope { asked.map { async { ask(it, geometries) } }.awaitAll() }
        val events = reports.flatMap { it.events }
            .groupBy { it.source + ":" + it.id }.values
            .map { duplicates -> duplicates.maxBy { it.lastVerifiedEpochMs } }
        val checked = reports.flatMap { it.checked }.toSet()
        val now = clock()

        return withContext(Dispatchers.Default) {
            options.map { option ->
                if (option.geometry.size < 2) return@map option
                val summary = RouteIntelligence.summarize(option.geometry, events, now)
                val candidate = RouteIntelligence.apply(option.candidate, summary, checked)
                option.copy(candidate = candidate, firewall = RouteFirewall.inspect(candidate, policy))
            }
        }
    }

    private suspend fun ask(source: RouteEventSource, routes: List<List<GeoPoint>>): RoadEventReport = try {
        withTimeoutOrNull(timeoutMs) { source.report(routes) }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (failure: Exception) {
        null
    } ?: RoadEventReport(emptyList())
}
