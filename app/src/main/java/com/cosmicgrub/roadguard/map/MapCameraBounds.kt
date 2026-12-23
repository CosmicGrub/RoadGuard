package com.cosmicgrub.roadguard.map

import com.cosmicgrub.roadguard.data.GeoPoint
import com.cosmicgrub.roadguard.data.LongitudeInterval

/** [northEast] longitude exceeds 180 when the bounds cross the antimeridian. */
data class GeoBounds(val southWest: GeoPoint, val northEast: GeoPoint)

object MapCameraBounds {
    fun forPoints(points: List<GeoPoint>): GeoBounds? {
        val longitudes = LongitudeInterval.covering(points.map { it.longitude }) ?: return null
        return GeoBounds(
            southWest = GeoPoint(points.minOf { it.latitude }, longitudes.west),
            northEast = GeoPoint(points.maxOf { it.latitude }, longitudes.east)
        )
    }
}
