package com.cosmicgrub.roadguard.data

import com.cosmicgrub.roadguard.domain.RoadEvent
import com.cosmicgrub.roadguard.domain.RoadEventType
import com.cosmicgrub.roadguard.domain.defaultLifetimeMs
import org.json.JSONObject
import java.time.OffsetDateTime

/** Reads WZDx 4.x work zone feeds: https://github.com/usdot-jpo-ode/wzdx */
object WzdxParser {
    private val inactiveStatuses = setOf("planned", "pending", "completed", "cancelled")

    fun events(json: String, source: String, fetchedAtEpochMs: Long): List<RoadEvent> {
        val features = JSONObject(json).optJSONArray("features") ?: return emptyList()
        return buildList {
            for (i in 0 until features.length()) {
                val feature = features.optJSONObject(i) ?: continue
                val properties = feature.optJSONObject("properties") ?: continue
                val core = properties.optJSONObject("core_details") ?: properties
                if (text(properties, core, "event_status").lowercase() in inactiveStatuses) continue
                // A detour feature is the open road traffic is sent onto, not the closed one.
                if (text(core, properties, "event_type").equals("detour", true)) continue
                val start = instant(text(properties, core, "start_date")) ?: fetchedAtEpochMs
                if (start > fetchedAtEpochMs) continue
                val shape = GeoJsonGeometry.shape(feature.optJSONObject("geometry")) ?: continue
                val type = classify(text(properties, core, "vehicle_impact"))
                val anchor = shape.points[shape.points.size / 2]
                add(RoadEvent(
                    id = feature.optString("id", core.optString("id", "wzdx-$i")),
                    type = type,
                    latitude = anchor.latitude,
                    longitude = anchor.longitude,
                    severity = severity(type),
                    confidence = 0.9,
                    source = source,
                    firstSeenEpochMs = start,
                    lastVerifiedEpochMs = (instant(text(core, properties, "update_date")) ?: fetchedAtEpochMs)
                        .coerceAtMost(fetchedAtEpochMs),
                    // Without an end date it lasts as long as the feed lists it, however old its last edit is.
                    expiresAtEpochMs = instant(text(properties, core, "end_date"))
                        ?: (fetchedAtEpochMs + type.defaultLifetimeMs),
                    shape = shape
                ))
            }
        }
    }

    private fun classify(vehicleImpact: String): RoadEventType = when {
        vehicleImpact == "all-lanes-closed" -> RoadEventType.ROAD_CLOSURE
        vehicleImpact.startsWith("some-lanes-closed") || vehicleImpact == "alternating-one-way" ->
            RoadEventType.LANE_CLOSURE
        else -> RoadEventType.CONSTRUCTION
    }

    private fun severity(type: RoadEventType) = when (type) {
        RoadEventType.ROAD_CLOSURE -> 5
        RoadEventType.LANE_CLOSURE -> 4
        else -> 3
    }

    /** Feeds on older versions keep some fields in the other object, so look in both. */
    private fun text(first: JSONObject, second: JSONObject, name: String): String =
        first.optString(name).ifBlank { second.optString(name) }

    private fun instant(value: String): Long? =
        value.takeIf { it.isNotBlank() }
            ?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() }
}
