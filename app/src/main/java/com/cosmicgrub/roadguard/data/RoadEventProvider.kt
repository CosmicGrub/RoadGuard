package com.cosmicgrub.roadguard.data

import com.cosmicgrub.roadguard.domain.RoadEvent

enum class RoadEventLayer { CLOSURES, WEATHER }

/** [complete] is false when any part of the lookup failed, so an empty [events] does not mean "all clear". */
data class RoadEventSnapshot(
    val events: List<RoadEvent>,
    val complete: Boolean,
    /** Indexes of the requested routes that leave the area this source reports on, so it cannot vouch for them. */
    val uncoveredRoutes: Set<Int> = emptySet()
)

interface BoundedRoadEventProvider {
    /** What a complete snapshot from this provider lets RoadGuard vouch for. */
    val layers: Set<RoadEventLayer>

    /** One lookup shared by all alternatives of a route request. */
    suspend fun snapshot(routes: List<List<GeoPoint>>): RoadEventSnapshot
}

/** [east] exceeds 180 when the bounds cross the antimeridian. */
data class GeoBounds(
    val south: Double,
    val west: Double,
    val north: Double,
    val east: Double
) {
    fun overlaps(other: GeoBounds): Boolean =
        south <= other.north && other.south <= north &&
            ((other.west - west).mod(360.0) <= east - west || (west - other.west).mod(360.0) <= other.east - other.west)

    companion object {
        fun around(points: List<GeoPoint>, paddingDegrees: Double = 0.02): GeoBounds? {
            val longitudes = LongitudeInterval.covering(points.map { it.longitude }) ?: return null
            return GeoBounds(
                south = points.minOf { it.latitude } - paddingDegrees,
                west = longitudes.west - paddingDegrees,
                north = points.maxOf { it.latitude } + paddingDegrees,
                east = longitudes.east + paddingDegrees
            )
        }
    }
}
