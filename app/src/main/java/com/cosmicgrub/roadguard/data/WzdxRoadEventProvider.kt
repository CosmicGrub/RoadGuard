package com.cosmicgrub.roadguard.data

import com.cosmicgrub.roadguard.domain.RoadEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

data class WzdxFeed(val name: String, val url: String) {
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
            complete = feeds.isNotEmpty() && results.none { it == null }
        )
    }

    private fun near(event: RoadEvent, bounds: List<GeoBounds>): Boolean {
        val extent = GeoBounds.around(event.points, 0.0) ?: return false
        return bounds.any { it.overlaps(extent) }
    }
}
