package com.cosmicgrub.roadguard.domain

import com.cosmicgrub.roadguard.data.GeoPoint

data class RouteIntelligenceSummary(
    val closureCount: Int,
    val constructionCount: Int,
    val severeWeatherCount: Int,
    val weatherRisk: Double,
    /** Closure reports near the route that are too uncertain, in place or in time, to block it. */
    val unconfirmedClosureCount: Int = 0
)

object RouteIntelligence {
    fun summarize(
        geometry: List<GeoPoint>,
        events: List<RoadEvent>,
        nowEpochMs: Long,
        arrivalEpochMs: Long = nowEpochMs
    ): RouteIntelligenceSummary {
        val impacts = RouteEventMatcher.impacts(geometry, events, nowEpochMs = nowEpochMs, arrivalEpochMs = arrivalEpochMs)
        val (closures, unconfirmed) = impacts.filter { it.event.type == RoadEventType.ROAD_CLOSURE }
            .partition { it.onRoute && !it.timingUncertain && it.event.confidence >= MIN_CLOSURE_CONFIDENCE }
        val construction = impacts.count { it.event.type == RoadEventType.CONSTRUCTION || it.event.type == RoadEventType.LANE_CLOSURE }
        val weather = impacts.filter { it.event.type in WEATHER_TYPES }
        val risk = weather.maxOfOrNull {
            (it.event.severity.coerceIn(0, 5) / 5.0) * it.event.confidence.coerceIn(0.0, 1.0)
        } ?: 0.0
        return RouteIntelligenceSummary(closures.size, construction, weather.size, risk, unconfirmed.size)
    }

    fun apply(candidate: RouteCandidate, summary: RouteIntelligenceSummary): RouteCandidate =
        candidate.copy(
            hasClosure = candidate.hasClosure || summary.closureCount > 0,
            constructionDelaySeconds = candidate.constructionDelaySeconds + summary.constructionCount * 120,
            weatherRisk = maxOf(candidate.weatherRisk, summary.weatherRisk),
            closuresChecked = candidate.closuresChecked && summary.unconfirmedClosureCount == 0
        )

    private const val MIN_CLOSURE_CONFIDENCE = 0.5
    private val WEATHER_TYPES = setOf(
        RoadEventType.FLOODING, RoadEventType.SNOW, RoadEventType.ICE, RoadEventType.SEVERE_WEATHER
    )
}
