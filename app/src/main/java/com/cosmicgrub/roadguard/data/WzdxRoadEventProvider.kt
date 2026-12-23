package com.cosmicgrub.roadguard.data

import com.cosmicgrub.roadguard.domain.RoadEvent
import kotlin.math.abs
import kotlin.math.ceil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * One agency's feed. [coverage] holds the outlines of the area it reports on (its state or district): a work zone feed
 * says nothing about roads beyond them. Keep the outlines inside the real border; a road outside only shows as unconfirmed.
 */
data class WzdxFeed(val name: String, val url: String, val coverage: List<List<GeoPoint>>) {
    init { require(url.startsWith("https://")) { "WZDx feed must use HTTPS" } }
}

class WzdxRoadEventProvider(
    private val feeds: List<WzdxFeed>,
    private val http: SimpleHttpClient = SimpleHttpClient(),
    private val clock: () -> Long = System::currentTimeMillis
) : BoundedRoadEventProvider {
    override val layers = setOf(RoadEventLayer.CLOSURES)

    override suspend fun snapshot(routes: List<List<GeoPoint>>): RoadEventSnapshot = coroutineScope {
        val bounds = routes.mapNotNull { GeoBounds.around(it) }
        val now = clock()
        val results = feeds.map { feed ->
            async {
                feedOrNull {
                    val json = http.get(feed.url)
                    withContext(Dispatchers.Default) {
                        WzdxParser.events(json, feed.name, now).filter { near(it, bounds) }
                    }
                }
            }
        }.awaitAll()
        RoadEventSnapshot(
            events = results.filterNotNull().flatten(),
            complete = feeds.isNotEmpty() && results.none { it == null },
            uncoveredRoutes = withContext(Dispatchers.Default) { routes.indices.filterNot { covered(routes[it]) }.toSet() }
        )
    }

    /** Checks the route at least every [COVERAGE_STEP_DEGREES], so a long straight cannot cut through a neighbour unnoticed. */
    private fun covered(route: List<GeoPoint>): Boolean {
        val outlines = feeds.flatMap { it.coverage }
        fun known(point: GeoPoint) = outlines.any { ringContains(it, point) }
        return route.isNotEmpty() && known(route.first()) && route.zipWithNext().all { (a, b) ->
            val dLat = b.latitude - a.latitude
            val dLon = longitudeDelta(a.longitude, b.longitude)
            val steps = ceil(maxOf(abs(dLat), abs(dLon)) / COVERAGE_STEP_DEGREES).toInt().coerceAtLeast(1)
            (1..steps).all { known(GeoPoint(a.latitude + dLat * it / steps, a.longitude + dLon * it / steps)) }
        }
    }

    private fun near(event: RoadEvent, bounds: List<GeoBounds>): Boolean {
        val extent = GeoBounds.around(event.points, 0.0) ?: return false
        return bounds.any { it.overlaps(extent) }
    }

    private companion object {
        /** About 1 km. */
        const val COVERAGE_STEP_DEGREES = 0.01
    }
}
