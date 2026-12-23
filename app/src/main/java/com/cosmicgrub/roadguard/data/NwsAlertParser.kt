package com.cosmicgrub.roadguard.data

import com.cosmicgrub.roadguard.domain.EventShape
import com.cosmicgrub.roadguard.domain.RoadEvent
import com.cosmicgrub.roadguard.domain.RoadEventType
import org.json.JSONObject
import java.time.OffsetDateTime

object NwsAlertParser {
    /**
     * Most alerts are issued for forecast zones and carry no geometry. [queriedNear] is the place that was asked
     * about, so such an alert is known to apply there and is kept with that as its extent.
     */
    fun events(
        json: String,
        source: String,
        fetchedAtEpochMs: Long,
        queriedNear: EventShape? = null
    ): List<RoadEvent> {
        val features = JSONObject(json).optJSONArray("features") ?: return emptyList()
        return buildList {
            for (i in 0 until features.length()) {
                val feature = features.optJSONObject(i) ?: continue
                val properties = feature.optJSONObject("properties") ?: continue
                val status = properties.optString("status")
                if (status.equals("Test", true)) continue
                val eventName = properties.optString("event")
                val type = classify(eventName) ?: continue
                val shape = GeoJsonGeometry.shape(feature.optJSONObject("geometry")) ?: queriedNear ?: continue
                val point = shape.points.first()
                val effective = instant(properties.optString("effective"))
                    ?: instant(properties.optString("onset"))
                    ?: fetchedAtEpochMs
                val expires = instant(properties.optString("ends"))
                    ?: instant(properties.optString("expires"))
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
                    shape = shape
                ))
            }
        }
    }

    private fun classify(name: String): RoadEventType? {
        fun has(vararg words: String) = words.any { name.contains(it, ignoreCase = true) }
        return when {
            has("rip current", "surf", "marine", "small craft", "gale", "seas", "hurricane force wind") -> null
            has("flood", "storm surge", "tsunami", "dam break") -> RoadEventType.FLOODING
            has("freezing rain", "freezing drizzle", "freezing fog", "ice storm", "icy") -> RoadEventType.ICE
            has("snow", "blizzard", "winter", "avalanche") -> RoadEventType.SNOW
            has("tornado", "thunderstorm", "hurricane", "tropical", "typhoon", "high wind", "extreme wind",
                "wind advisory", "dust", "dense fog", "dense smoke", "ashfall") -> RoadEventType.SEVERE_WEATHER
            else -> null
        }
    }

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

    private fun instant(value: String): Long? =
        value.takeIf { it.isNotBlank() }?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() }
}
