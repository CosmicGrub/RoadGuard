package com.cosmicgrub.roadguard.domain

import com.cosmicgrub.roadguard.data.GeoPoint

enum class RoadEventType {
    CRASH, CONSTRUCTION, ROAD_CLOSURE, LANE_CLOSURE, POLICE_REPORTED,
    FLOODING, SNOW, ICE, SEVERE_WEATHER, DISABLED_VEHICLE, DEBRIS,
    PUBLIC_ALPR, SPEED_CAMERA, RED_LIGHT_CAMERA, TOLL_POINT
}

data class RoadEvent(
    val id: String,
    val type: RoadEventType,
    val latitude: Double,
    val longitude: Double,
    val severity: Int,
    val confidence: Double,
    val source: String,
    val firstSeenEpochMs: Long,
    val lastVerifiedEpochMs: Long,
    val expiresAtEpochMs: Long? = null,
    val shape: EventShape = EventShape.Places(listOf(GeoPoint(latitude, longitude)))
) {
    /** Feeds may omit an end time; an event without one must still age out. */
    fun activeUntilEpochMs(): Long = expiresAtEpochMs ?: (lastVerifiedEpochMs + type.defaultLifetimeMs)

    /** A phone clock that runs slow must not hide a warning that was just issued. */
    fun isActiveAt(epochMs: Long): Boolean = firstSeenEpochMs <= epochMs + CLOCK_SKEW_MS && epochMs < activeUntilEpochMs()
}

private const val MINUTE_MS = 60_000L
private const val CLOCK_SKEW_MS = 5 * MINUTE_MS
private const val HOUR_MS = 60 * MINUTE_MS

/** How long a report stays believable when its source gives no end time. */
val RoadEventType.defaultLifetimeMs: Long
    get() = when (this) {
        RoadEventType.POLICE_REPORTED -> 45 * MINUTE_MS
        RoadEventType.CRASH, RoadEventType.DISABLED_VEHICLE, RoadEventType.DEBRIS -> 2 * HOUR_MS
        RoadEventType.FLOODING, RoadEventType.SNOW, RoadEventType.ICE, RoadEventType.SEVERE_WEATHER -> 6 * HOUR_MS
        RoadEventType.CONSTRUCTION, RoadEventType.ROAD_CLOSURE, RoadEventType.LANE_CLOSURE -> 14 * 24 * HOUR_MS
        RoadEventType.PUBLIC_ALPR, RoadEventType.SPEED_CAMERA, RoadEventType.RED_LIGHT_CAMERA,
        RoadEventType.TOLL_POINT -> 365 * 24 * HOUR_MS
    }

/** Something a road event source can vouch for along a route. */
enum class RoadCondition { CLOSURES, CONSTRUCTION, WEATHER }

data class RoutePolicy(
    val tollsAllowed: Boolean = false,
    val avoidSevereWeather: Boolean = true,
    val avoidConstruction: Boolean = true,
    val avoidClosures: Boolean = true,
    val trafficWeight: Double = 1.0,
    val weatherWeight: Double = 1.5,
    val constructionWeight: Double = 1.2
)

data class RouteCandidate(
    val id: String,
    val distanceMeters: Double,
    val durationSeconds: Double,
    val tollSegments: Int,
    val hasClosure: Boolean,
    val constructionDelaySeconds: Int,
    val trafficDelaySeconds: Int,
    val weatherRisk: Double,
    /** Conditions a source has actually checked. Anything missing here is unknown, not clear. */
    val checked: Set<RoadCondition> = emptySet()
)
