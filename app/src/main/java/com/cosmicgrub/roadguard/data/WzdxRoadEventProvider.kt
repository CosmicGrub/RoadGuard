package com.cosmicgrub.roadguard.data

import com.cosmicgrub.roadguard.domain.RoadCondition
import com.cosmicgrub.roadguard.domain.RoadEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** [coverage] is the area the publisher reports on. Without it the feed can warn, but never clear a route. */
data class WzdxFeed(val name: String, val url: String, val coverage: GeoBounds? = null) {
    init { require(url.startsWith("https://")) { "WZDx feed must use HTTPS" } }
}

class WzdxRoadEventProvider(
    private val feeds: List<WzdxFeed>,
    private val http: SimpleHttpClient = SimpleHttpClient(),
    private val clock: () -> Long = System::currentTimeMillis
) : RouteEventSource {
    override suspend fun report(routes: List<List<GeoPoint>>): RoadEventReport = coroutineScope {
        val now = clock()
        val answers = feeds.map { feed -> async { feed to load(feed, now) } }.awaitAll()
        val covered = answers.filter { it.second != null }.mapNotNull { it.first.coverage }
        val clear = routes.isNotEmpty() && routes.all { route ->
            route.isNotEmpty() && route.all { point -> covered.any { it.contains(point) } }
        }
        RoadEventReport(
            events = answers.flatMap { it.second.orEmpty() },
            checked = if (clear) setOf(RoadCondition.CLOSURES, RoadCondition.CONSTRUCTION) else emptySet()
        )
    }

    private suspend fun load(feed: WzdxFeed, now: Long): List<RoadEvent>? = try {
        WzdxParser.events(http.get(feed.url), feed.name, now)
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (failure: Exception) {
        null
    }
}
