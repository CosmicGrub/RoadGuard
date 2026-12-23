package com.cosmicgrub.roadguard.domain

import com.cosmicgrub.roadguard.data.GeoPoint

data class RouteIntelligenceSummary(
    val closureCount: Int,
    val constructionCount: Int,
    val severeWeatherCount: Int,
    val weatherRisk: Double,
    /** Closures touching the route that may or may not block it. */
    val unclearClosureCount: Int = 0
)

object RouteIntelligence {
    fun summarize(geometry: List<GeoPoint>, events: List<RoadEvent>, nowEpochMs: Long): RouteIntelligenceSummary {
        val impacts = RouteEventMatcher.impacts(geometry, events, nowEpochMs = nowEpochMs)
        val (blocking, others) = impacts.map { it.event }.filter { it.type == RoadEventType.ROAD_CLOSURE }.partition {
            it.confidence >= MIN_CLOSURE_CONFIDENCE && RouteEventMatcher.isOnRoute(it.shape, geometry)
        }
        // A line shows which road is closed. Loose points do not, and neither does a doubtful report.
        val unclear = others.count {
            if (it.shape is EventShape.Places) RouteEventMatcher.touchesRoute(it.shape, geometry)
            else RouteEventMatcher.isOnRoute(it.shape, geometry)
        }
        val construction = impacts.count { it.event.type == RoadEventType.CONSTRUCTION || it.event.type == RoadEventType.LANE_CLOSURE }
        val weather = impacts.filter { it.event.type in WEATHER_TYPES }
        val risk = weather.maxOfOrNull {
            (it.event.severity.coerceIn(0, 5) / 5.0) * it.event.confidence.coerceIn(0.0, 1.0)
        } ?: 0.0
        return RouteIntelligenceSummary(blocking.size, construction, weather.size, risk, unclear)
    }

    fun apply(candidate: RouteCandidate, summary: RouteIntelligenceSummary, checked: Set<RoadCondition> = emptySet()): RouteCandidate =
        candidate.copy(
            hasClosure = candidate.hasClosure || summary.closureCount > 0,
            constructionDelaySeconds = candidate.constructionDelaySeconds + summary.constructionCount * 120,
            weatherRisk = maxOf(candidate.weatherRisk, summary.weatherRisk),
            checked = candidate.checked +
                if (summary.unclearClosureCount > 0) checked - RoadCondition.CLOSURES else checked
        )

    /** A closure removes a route outright, so a barely credible report must not trigger it. */
    private const val MIN_CLOSURE_CONFIDENCE = 0.5

    private val WEATHER_TYPES = setOf(
        RoadEventType.FLOODING, RoadEventType.SNOW, RoadEventType.ICE, RoadEventType.SEVERE_WEATHER
    )
}
