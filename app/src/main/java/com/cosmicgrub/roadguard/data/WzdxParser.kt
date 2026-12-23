package com.cosmicgrub.roadguard.data

import com.cosmicgrub.roadguard.domain.RoadEvent
import com.cosmicgrub.roadguard.domain.RoadEventType
import org.json.JSONArray
import org.json.JSONObject

object WzdxParser {
    fun events(json: String, source: String, fetchedAtEpochMs: Long): List<RoadEvent> {
        // Throws when there is no feature list: that is a broken answer, not an empty road.
        val features = JSONObject(json).getJSONArray("features")
        return buildList {
            for (i in 0 until features.length()) {
                val feature = features.optJSONObject(i) ?: continue
                val properties = feature.optJSONObject("properties") ?: continue
                val core = properties.optJSONObject("core_details") ?: properties
                val status = core.optString("event_status", properties.optString("event_status"))
                if (status.equals("completed", true) || status.equals("cancelled", true)) continue
                // Feeds are slow to flip the status, so a planned event counts by its dates, not by its status.
                val planned = status.equals("planned", true) || status.equals("pending", true)
                val start = date(properties, core, "start_date")
                val geometry = feature.optJSONObject("geometry") ?: continue
                val coordinates = coordinates(geometry)
                val point = coordinates.getOrNull(coordinates.size / 2) ?: continue
                val id = feature.optString("id", core.optString("id", "wzdx-$i"))
                val type = classify(properties, core)
                add(RoadEvent(
                    id = id,
                    type = type,
                    latitude = point.latitude,
                    longitude = point.longitude,
                    severity = severity(type),
                    confidence = 0.9,
                    source = source,
                    firstSeenEpochMs = start ?: fetchedAtEpochMs,
                    lastVerifiedEpochMs = feedInstant(core.optString("update_date")) ?: fetchedAtEpochMs,
                    expiresAtEpochMs = date(properties, core, "end_date"),
                    points = coordinates,
                    path = if (geometry.optString("type") == "LineString") coordinates else emptyList(),
                    timingUncertain = planned && start == null
                ))
            }
        }
    }

    /** WZDx 4.x puts dates next to core_details; earlier feeds put them inside it. */
    private fun date(properties: JSONObject, core: JSONObject, name: String): Long? =
        feedInstant(properties.optString(name)) ?: feedInstant(core.optString(name))

    private fun classify(properties: JSONObject, core: JSONObject): RoadEventType {
        // A detour feature describes the open road traffic is sent onto, so it is not a closure.
        val eventType = core.optString("event_type", properties.optString("road_event_type"))
        if (eventType.equals("detour", true)) return RoadEventType.CONSTRUCTION
        val impact = properties.optString("vehicle_impact").lowercase()
        return when {
            impact == "all-lanes-closed" -> RoadEventType.ROAD_CLOSURE
            impact.startsWith("some-lanes-closed") || impact == "alternating-one-way" -> RoadEventType.LANE_CLOSURE
            impact.isNotEmpty() && impact != "unknown" -> RoadEventType.CONSTRUCTION
            core.optString("description").contains("closed", true) -> RoadEventType.ROAD_CLOSURE
            else -> RoadEventType.CONSTRUCTION
        }
    }

    private fun severity(type: RoadEventType) = when (type) {
        RoadEventType.ROAD_CLOSURE -> 5
        RoadEventType.LANE_CLOSURE -> 4
        else -> 3
    }

    private fun coordinates(geometry: JSONObject): List<GeoPoint> {
        val coords = geometry.optJSONArray("coordinates") ?: return emptyList()
        return when (geometry.optString("type")) {
            "Point" -> listOfNotNull(position(coords))
            "LineString", "MultiPoint" -> (0 until coords.length()).mapNotNull { position(coords.optJSONArray(it)) }
            else -> emptyList()
        }
    }

    private fun position(value: JSONArray?): GeoPoint? {
        if (value == null || value.length() < 2) return null
        return GeoPoint(value.optDouble(1), value.optDouble(0)).takeIf { it.latitude.isFinite() && it.longitude.isFinite() }
    }
}
