package com.cosmicgrub.roadguard.data

import com.cosmicgrub.roadguard.domain.RoadEvent
import com.cosmicgrub.roadguard.domain.RoadEventType
import org.json.JSONArray
import org.json.JSONObject

object NwsAlertParser {
    /**
     * Zone-based alerts carry no geometry. They apply where they were queried, so they are placed
     * at [queriedPoint] and reach [zoneReachMeters] around it.
     */
    fun events(
        json: String,
        source: String,
        fetchedAtEpochMs: Long,
        queriedPoint: GeoPoint? = null,
        zoneReachMeters: Double = 0.0
    ): List<RoadEvent> {
        // Throws when there is no feature list: that is a broken answer, not an empty road.
        val features = JSONObject(json).getJSONArray("features")
        return buildList {
            for (i in 0 until features.length()) {
                val feature = features.optJSONObject(i) ?: continue
                val properties = feature.optJSONObject("properties") ?: continue
                val status = properties.optString("status")
                if (status.equals("Test", true)) continue
                val eventName = properties.optString("event")
                val type = classify(eventName) ?: continue
                val shape = shape(feature.optJSONObject("geometry"))
                val point = shape.firstOrNull()?.firstOrNull() ?: queriedPoint ?: continue
                val effective = feedInstant(properties.optString("effective"))
                    ?: feedInstant(properties.optString("onset"))
                    ?: fetchedAtEpochMs
                val expires = feedInstant(properties.optString("expires"))
                    ?: feedInstant(properties.optString("ends"))
                add(RoadEvent(
                    id = properties.optString("id", feature.optString("id", "nws-$i")),
                    type = type,
                    latitude = point.latitude,
                    longitude = point.longitude,
                    severity = severity(properties.optString("severity")),
                    confidence = certainty(properties.optString("certainty")),
                    source = source,
                    firstSeenEpochMs = effective,
                    lastVerifiedEpochMs = fetchedAtEpochMs,
                    expiresAtEpochMs = expires,
                    areas = shape.filter { it.size >= 3 },
                    reachMeters = if (shape.isEmpty()) zoneReachMeters else 0.0
                ))
            }
        }
    }

    private fun classify(name: String): RoadEventType? = when {
        name.contains("flood", true) -> RoadEventType.FLOODING
        name.contains("ice", true) || name.contains("freezing", true) -> RoadEventType.ICE
        name.contains("snow", true) || name.contains("blizzard", true) || name.contains("winter", true) -> RoadEventType.SNOW
        name.contains("tornado", true) || name.contains("thunderstorm", true) ||
            name.contains("hurricane", true) || name.contains("tropical", true) ||
            name.contains("wind", true) || LOW_VISIBILITY_OR_SURGE.any { name.contains(it, true) } -> RoadEventType.SEVERE_WEATHER
        else -> null
    }

    private val LOW_VISIBILITY_OR_SURGE =
        listOf("dust", "dense fog", "dense smoke", "ashfall", "storm surge", "tsunami", "avalanche")

    private fun severity(value: String): Int = when (value.lowercase()) {
        "extreme" -> 5
        "severe" -> 4
        "moderate" -> 3
        "minor" -> 2
        else -> 1
    }

    private fun certainty(value: String): Double = when (value.lowercase()) {
        "observed" -> 1.0
        "likely" -> 0.9
        "possible" -> 0.65
        "unlikely" -> 0.35
        else -> 0.5
    }

    /** Outer rings of the alert area, or a single-point list for point geometry. */
    private fun shape(geometry: JSONObject?): List<List<GeoPoint>> {
        val coords = geometry?.optJSONArray("coordinates") ?: return emptyList()
        return when (geometry.optString("type")) {
            "Point" -> listOf(listOfNotNull(position(coords)))
            "Polygon" -> listOf(ring(coords))
            "MultiPolygon" -> (0 until coords.length()).map { ring(coords.optJSONArray(it)) }
            else -> emptyList()
        }.filter { it.isNotEmpty() }
    }

    private fun ring(polygon: JSONArray?): List<GeoPoint> {
        val outer = polygon?.optJSONArray(0) ?: return emptyList()
        return (0 until outer.length()).mapNotNull { position(outer.optJSONArray(it)) }
    }

    private fun position(value: JSONArray?): GeoPoint? =
        value?.takeIf { it.length() >= 2 }?.let { GeoPoint(it.optDouble(1), it.optDouble(0)) }
}
