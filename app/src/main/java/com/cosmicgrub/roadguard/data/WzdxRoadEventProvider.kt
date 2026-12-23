package com.cosmicgrub.roadguard.data

import com.cosmicgrub.roadguard.domain.RoadCondition

/** [coverage] is the area the publisher reports on. Without it the feed can warn, but never clear a route. */
data class WzdxFeed(val name: String, val url: String, val coverage: GeoBounds? = null) {
    init { require(url.startsWith("https://")) { "WZDx feed must use HTTPS" } }
}

class WzdxRoadEventProvider(
    private val feeds: List<WzdxFeed>,
    private val http: SimpleHttpClient = SimpleHttpClient(),
    private val clock: () -> Long = System::currentTimeMillis
) : RouteEventSource {
    override suspend fun report(routes: List<List<GeoPoint>>): RoadEventReport {
        val now = clock()
        val answers = feeds.zip(gather(feeds, feeds.size.coerceAtLeast(1)) { WzdxParser.events(http.get(it.url), it.name, now) })
        val covered = answers.filter { it.second != null }.mapNotNull { it.first.coverage }
        val clear = routes.isNotEmpty() && routes.all { route ->
            route.isNotEmpty() && route.all { point -> covered.any { it.contains(point) } }
        }
        return RoadEventReport(
            events = answers.flatMap { it.second.orEmpty() },
            checked = if (clear) setOf(RoadCondition.CLOSURES, RoadCondition.CONSTRUCTION) else emptySet()
        )
    }
}
