package com.cosmicgrub.roadguard.data

import com.cosmicgrub.roadguard.domain.EventShape
import org.json.JSONArray
import org.json.JSONObject

/** Reads GeoJSON geometry (longitude first) without throwing away its extent. */
internal object GeoJsonGeometry {
    fun shape(geometry: JSONObject?): EventShape? {
        val coordinates = geometry?.optJSONArray("coordinates") ?: return null
        return when (geometry.optString("type")) {
            "Point" -> point(coordinates)?.let { EventShape.Places(listOf(it)) }
            "MultiPoint" -> points(coordinates).takeIf { it.isNotEmpty() }?.let { EventShape.Places(it) }
            "LineString" -> points(coordinates).takeIf { it.isNotEmpty() }?.let { EventShape.Path(it) }
            "Polygon" -> area(listOfNotNull(coordinates.optJSONArray(0)))
            "MultiPolygon" -> area(arrays(coordinates).mapNotNull { it.optJSONArray(0) })
            else -> null
        }
    }

    private fun area(rings: List<JSONArray>): EventShape? =
        rings.map(::points).filter { it.size >= 3 }.takeIf { it.isNotEmpty() }?.let { EventShape.Area(it) }

    private fun arrays(array: JSONArray): List<JSONArray> =
        (0 until array.length()).mapNotNull(array::optJSONArray)

    private fun points(array: JSONArray): List<GeoPoint> = arrays(array).mapNotNull(::point)

    private fun point(array: JSONArray): GeoPoint? {
        val longitude = array.optDouble(0)
        val latitude = array.optDouble(1)
        return if (longitude.isFinite() && latitude.isFinite()) GeoPoint(latitude, longitude) else null
    }
}
