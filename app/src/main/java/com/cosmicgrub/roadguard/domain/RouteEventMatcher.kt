package com.cosmicgrub.roadguard.domain

import com.cosmicgrub.roadguard.data.GeoBounds
import com.cosmicgrub.roadguard.data.GeoPoint
import com.cosmicgrub.roadguard.data.Longitudes
import kotlin.math.*

data class RouteEventImpact(
    val event: RoadEvent,
    val distanceToRouteMeters: Double
)

object RouteEventMatcher {
    fun impacts(
        geometry: List<GeoPoint>,
        events: List<RoadEvent>,
        corridorMeters: Double = 250.0,
        nowEpochMs: Long = System.currentTimeMillis()
    ): List<RouteEventImpact> {
        val routeBounds = GeoBounds.around(geometry) ?: return emptyList()
        return events.asSequence()
            .filter { it.isActiveAt(nowEpochMs) }
            // Large feeds: skip events whose box is nowhere near the route before measuring.
            .filter { event -> nearby(routeBounds, event.shape) }
            .map { RouteEventImpact(it, distanceMeters(it.shape, geometry)) }
            .filter { it.distanceToRouteMeters <= corridorMeters }
            .sortedBy { it.distanceToRouteMeters }
            .toList()
    }

    /**
     * True when the closed stretch is part of the route itself. Being near is not enough: frontage roads,
     * overpasses, cross streets and the opposite carriageway are all close to a road that is open.
     */
    fun isOnRoute(shape: EventShape, geometry: List<GeoPoint>): Boolean {
        if (geometry.size < 2 || shape.points.isEmpty()) return false
        return when (shape) {
            is EventShape.Places -> placesFollowRoute(shape.points, geometry)
            is EventShape.Path -> pathFollowsRoute(shape.points, geometry)
            is EventShape.Area -> distanceMeters(shape, geometry) == 0.0
        }
    }

    /** Near enough to a listed place to be the same road, whether or not the rest of the closure fits. */
    fun touchesRoute(shape: EventShape, geometry: List<GeoPoint>): Boolean =
        geometry.size >= 2 && shape.points.isNotEmpty() && distanceMeters(shape, geometry) <= SAME_ROAD_METERS

    /** Several places are the ends of a stretch, first to last, so the route must reach them in that order. */
    private fun placesFollowRoute(places: List<GeoPoint>, route: List<GeoPoint>): Boolean {
        if (places.any { distanceToLineMeters(it, route) > SAME_ROAD_METERS }) return false
        val positions = places.map { positionAlongMeters(it, route) }
        return positions.zipWithNext().all { (a, b) -> a <= b }
    }

    private fun positionAlongMeters(p: GeoPoint, route: List<GeoPoint>): Double {
        var travelled = 0.0
        var nearest = Double.POSITIVE_INFINITY
        var position = 0.0
        for ((a, b) in route.zipWithNext()) {
            val length = haversineMeters(a, b)
            val distance = segmentDistanceMeters(p, a, b)
            if (distance < nearest) {
                nearest = distance
                position = travelled + haversineMeters(a, p).coerceAtMost(length)
            }
            travelled += length
        }
        return position
    }

    private fun nearby(routeBounds: GeoBounds, shape: EventShape): Boolean {
        val reach = if (shape is EventShape.Places) shape.radiusMeters else 0.0
        val latitude = max(abs(routeBounds.south), abs(routeBounds.north)).coerceAtMost(85.0)
        val padding = 0.02 + reach / (METERS_PER_DEGREE * cos(Math.toRadians(latitude)))
        return GeoBounds.around(shape.points, padding)?.intersects(routeBounds) == true
    }

    private fun pathFollowsRoute(path: List<GeoPoint>, route: List<GeoPoint>): Boolean {
        if (path.size == 1) return distanceToLineMeters(path.first(), route) <= SAME_ROAD_METERS
        var length = 0.0
        var shared = 0.0
        for ((a, b) in path.zipWithNext()) {
            val segment = haversineMeters(a, b)
            if (segment == 0.0) continue
            length += segment
            val steps = ceil(segment / 25.0).toInt().coerceIn(1, 400)
            for (step in 0 until steps) {
                val t = (step + 0.5) / steps
                val sample = GeoPoint(
                    a.latitude + (b.latitude - a.latitude) * t,
                    a.longitude + Longitudes.delta(a.longitude, b.longitude) * t
                )
                if (runsAlongRoute(sample, a, b, route)) shared += segment / steps
            }
        }
        return length > 0.0 && shared >= min(50.0, length / 2)
    }

    private fun runsAlongRoute(sample: GeoPoint, from: GeoPoint, to: GeoPoint, route: List<GeoPoint>): Boolean {
        val (dx, dy) = offsetMeters(from, to)
        return route.zipWithNext().any { (a, b) ->
            if (segmentDistanceMeters(sample, a, b) > SAME_ROAD_METERS) return@any false
            val (rx, ry) = offsetMeters(a, b)
            val lengths = hypot(dx, dy) * hypot(rx, ry)
            lengths > 0.0 && (dx * rx + dy * ry) / lengths >= SAME_HEADING_COSINE
        }
    }

    private fun distanceMeters(shape: EventShape, route: List<GeoPoint>): Double = when (shape) {
        is EventShape.Places ->
            shape.points.minOf { max(0.0, distanceToLineMeters(it, route) - shape.radiusMeters) }
        is EventShape.Path -> lineDistanceMeters(shape.points, route)
        is EventShape.Area -> shape.rings.minOfOrNull { ring ->
            if (route.any { contains(ring, it) }) 0.0 else lineDistanceMeters(ring, route)
        } ?: Double.POSITIVE_INFINITY
    }

    private fun lineDistanceMeters(a: List<GeoPoint>, b: List<GeoPoint>): Double {
        if (a.isEmpty() || b.isEmpty()) return Double.POSITIVE_INFINITY
        if (crosses(a, b)) return 0.0
        return min(a.minOf { distanceToLineMeters(it, b) }, b.minOf { distanceToLineMeters(it, a) })
    }

    private fun crosses(a: List<GeoPoint>, b: List<GeoPoint>): Boolean {
        fun side(p: GeoPoint, q: GeoPoint, r: GeoPoint): Double =
            Longitudes.delta(p.longitude, q.longitude) * (r.latitude - p.latitude) -
                (q.latitude - p.latitude) * Longitudes.delta(p.longitude, r.longitude)
        val others = b.zipWithNext()
        return a.zipWithNext().any { (p1, p2) ->
            others.any { (q1, q2) ->
                side(p1, p2, q1) * side(p1, p2, q2) < 0 && side(q1, q2, p1) * side(q1, q2, p2) < 0
            }
        }
    }

    private fun contains(ring: List<GeoPoint>, p: GeoPoint): Boolean {
        var inside = false
        var j = ring.lastIndex
        for (i in ring.indices) {
            val a = ring[i]
            val b = ring[j]
            if ((a.latitude > p.latitude) != (b.latitude > p.latitude)) {
                val ax = Longitudes.delta(p.longitude, a.longitude)
                val bx = Longitudes.delta(p.longitude, b.longitude)
                if (ax + (p.latitude - a.latitude) / (b.latitude - a.latitude) * (bx - ax) > 0) inside = !inside
            }
            j = i
        }
        return inside
    }

    private fun distanceToLineMeters(point: GeoPoint, line: List<GeoPoint>): Double {
        if (line.size == 1) return haversineMeters(point, line.first())
        var nearest = Double.POSITIVE_INFINITY
        for (i in 1 until line.size) nearest = min(nearest, segmentDistanceMeters(point, line[i - 1], line[i]))
        return nearest
    }

    private fun segmentDistanceMeters(p: GeoPoint, a: GeoPoint, b: GeoPoint): Double {
        val (ax, ay) = offsetMeters(p, a)
        val (bx, by) = offsetMeters(p, b)
        val dx = bx - ax
        val dy = by - ay
        val t = if (dx == 0.0 && dy == 0.0) 0.0 else (-(ax * dx + ay * dy) / (dx * dx + dy * dy)).coerceIn(0.0, 1.0)
        return hypot(ax + t * dx, ay + t * dy)
    }

    private fun offsetMeters(from: GeoPoint, to: GeoPoint): Pair<Double, Double> {
        val x = Math.toRadians(Longitudes.delta(from.longitude, to.longitude)) *
            cos(Math.toRadians(from.latitude)) * EARTH_RADIUS_M
        return x to Math.toRadians(to.latitude - from.latitude) * EARTH_RADIUS_M
    }

    private fun haversineMeters(a: GeoPoint, b: GeoPoint): Double {
        val dLat = Math.toRadians(b.latitude - a.latitude)
        val dLon = Math.toRadians(b.longitude - a.longitude)
        val lat1 = Math.toRadians(a.latitude)
        val lat2 = Math.toRadians(b.latitude)
        val h = sin(dLat / 2).pow(2) + cos(lat1) * cos(lat2) * sin(dLon / 2).pow(2)
        return 2 * EARTH_RADIUS_M * asin(sqrt(h))
    }

    private const val EARTH_RADIUS_M = 6_371_000.0
    private const val METERS_PER_DEGREE = 111_000.0
    private const val SAME_ROAD_METERS = 30.0
    private val SAME_HEADING_COSINE = cos(Math.toRadians(45.0))
}
