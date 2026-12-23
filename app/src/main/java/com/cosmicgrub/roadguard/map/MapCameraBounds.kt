package com.cosmicgrub.roadguard.map

import com.cosmicgrub.roadguard.data.GeoPoint
import com.cosmicgrub.roadguard.data.Longitudes

/** The east edge may exceed 180 so that a route across the antimeridian stays one narrow box. */
data class GeoBounds(val southWest: GeoPoint, val northEast: GeoPoint)

object MapCameraBounds {
    fun forPoints(points: List<GeoPoint>): GeoBounds? {
        val (west, east) = Longitudes.span(points.map { it.longitude }) ?: return null
        return GeoBounds(
            southWest = GeoPoint(points.minOf { it.latitude }, west),
            northEast = GeoPoint(points.maxOf { it.latitude }, east)
        )
    }
}
