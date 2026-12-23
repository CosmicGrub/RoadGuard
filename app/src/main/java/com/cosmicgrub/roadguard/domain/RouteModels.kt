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
    /** Every reported location; [latitude]/[longitude] is only a representative one. */
    val points: List<GeoPoint> = listOf(GeoPoint(latitude, longitude)),
    /** Ordered road path, for events reported as a line. */
    val path: List<GeoPoint> = emptyList(),
    /** Outer rings, for events reported as an area. */
    val areas: List<List<GeoPoint>> = emptyList(),
    /** How far around [points] the event applies. */
    val reachMeters: Double = 0.0,
    /** The source does not say when the event is in force. */
    val timingUncertain: Boolean = false
)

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
    /** False until road intelligence has actually been consulted; absence of data is not an all-clear. */
    val closuresChecked: Boolean = false,
    val weatherChecked: Boolean = false
)
