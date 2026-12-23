package com.cosmicgrub.roadguard.domain

import com.cosmicgrub.roadguard.data.GeoPoint

data class RouteIntelligenceSummary(
    val closureCount: Int,
    val constructionCount: Int,
    val severeWeatherCount: Int,
    val weatherRisk: Double
)

object RouteIntelligence {
    fun summarize(geometry: List<GeoPoint>, events: List<RoadEvent>, nowEpochMs: Long): RouteIntelligenceSummary {
        val impacts = RouteEventMatcher.impacts(geometry, events, nowEpochMs = nowEpochMs)
        val closures = impacts.count {
            it.event.type == RoadEventType.ROAD_CLOSURE &&
                it.event.confidence >= MIN_CLOSURE_CONFIDENCE &&
                RouteEventMatcher.isOnRoute(it.event.shape, geometry)
        }
        val construction = impacts.count { it.event.type == RoadEventType.CONSTRUCTION || it.event.type == RoadEventType.LANE_CLOSURE }
        val weather = impacts.filter { it.event.type in WEATHER_TYPES }
        val risk = weather.maxOfOrNull {
            (it.event.severity.coerceIn(0, 5) / 5.0) * it.event.confidence.coerceIn(0.0, 1.0)
        } ?: 0.0
        return RouteIntelligenceSummary(closures, construction, weather.size, risk)
    }

    fun apply(candidate: RouteCandidate, summary: RouteIntelligenceSummary, checked: Set<RoadCondition> = emptySet()): RouteCandidate =
        candidate.copy(
            hasClosure = candidate.hasClosure || summary.closureCount > 0,
            constructionDelaySeconds = candidate.constructionDelaySeconds + summary.constructionCount * 120,
            weatherRisk = maxOf(candidate.weatherRisk, summary.weatherRisk),
            checked = candidate.checked + checked
        )

    /** A closure removes a route outright, so a barely credible report must not trigger it. */
    private const val MIN_CLOSURE_CONFIDENCE = 0.5

    private val WEATHER_TYPES = setOf(
        RoadEventType.FLOODING, RoadEventType.SNOW, RoadEventType.ICE, RoadEventType.SEVERE_WEATHER
    )
}
