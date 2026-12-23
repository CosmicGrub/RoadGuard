package com.cosmicgrub.roadguard.domain

import com.cosmicgrub.roadguard.data.GeoPoint
import kotlin.math.*

data class RouteEventImpact(
    val event: RoadEvent,
    val distanceToRouteMeters: Double,
    /** The event lies along the route itself, not merely near it or on a crossing road. */
    val onRoute: Boolean,
    /** It may not be in force when the driver gets there: not started yet, undated, or not confirmed lately. */
    val timingUncertain: Boolean = false
)

private typealias Segment = Pair<GeoPoint, GeoPoint>

object RouteEventMatcher {
    /** Events in force at some point between [nowEpochMs] and [arrivalEpochMs]. */
    fun impacts(
        geometry: List<GeoPoint>,
        events: List<RoadEvent>,
        corridorMeters: Double = 250.0,
        nowEpochMs: Long = System.currentTimeMillis(),
        arrivalEpochMs: Long = nowEpochMs
    ): List<RouteEventImpact> {
        if (geometry.isEmpty()) return emptyList()
        val route = if (geometry.size == 1) listOf(geometry[0] to geometry[0]) else geometry.zipWithNext()
        return events.asSequence()
            .filter { it.firstSeenEpochMs <= arrivalEpochMs && !expired(it, nowEpochMs) }
            .mapNotNull { event ->
                near(route, event, corridorMeters + event.reachMeters).takeIf { it.isNotEmpty() }?.let {
                    impact(event, it).copy(
                        timingUncertain = event.timingUncertain || event.firstSeenEpochMs > nowEpochMs || stale(event, nowEpochMs)
                    )
                }
            }
            .filter { it.distanceToRouteMeters <= corridorMeters }
            .sortedBy { it.distanceToRouteMeters }
            .toList()
    }

    /** A road closure nobody ended may still be shut, so it never expires by age alone; it only becomes uncertain. */
    private fun expired(event: RoadEvent, nowEpochMs: Long): Boolean =
        event.expiresAtEpochMs?.let { it <= nowEpochMs }
            ?: (event.type != RoadEventType.ROAD_CLOSURE && stale(event, nowEpochMs))

    private fun stale(event: RoadEvent, nowEpochMs: Long): Boolean {
        if (event.expiresAtEpochMs != null) return false
        return event.lastVerifiedEpochMs + (maxAgeMs(event.type) ?: return false) <= nowEpochMs
    }

    /** How long an event without an explicit deadline is trusted after it was last verified. */
    private fun maxAgeMs(type: RoadEventType): Long? = when (type) {
        RoadEventType.CONSTRUCTION, RoadEventType.ROAD_CLOSURE, RoadEventType.LANE_CLOSURE -> 7 * 24 * HOUR_MS
        RoadEventType.FLOODING, RoadEventType.SNOW, RoadEventType.ICE, RoadEventType.SEVERE_WEATHER -> 6 * HOUR_MS
        RoadEventType.CRASH, RoadEventType.POLICE_REPORTED,
        RoadEventType.DISABLED_VEHICLE, RoadEventType.DEBRIS -> 2 * HOUR_MS
        RoadEventType.PUBLIC_ALPR, RoadEventType.SPEED_CAMERA,
        RoadEventType.RED_LIGHT_CAMERA, RoadEventType.TOLL_POINT -> null
    }

    /** Drops route segments too far from the event to matter, so long routes stay cheap to match. */
    private fun near(route: List<Segment>, event: RoadEvent, marginMeters: Double): List<Segment> {
        val shape = event.areas.flatten() + event.path + event.points
        val origin = shape.first().longitude
        val margin = marginMeters / METERS_PER_DEGREE
        val lonMargin = margin / cos(Math.toRadians(shape.maxOf { abs(it.latitude) }.coerceAtMost(85.0)))
        val south = shape.minOf { it.latitude } - margin; val north = shape.maxOf { it.latitude } + margin
        val west = shape.minOf { longitudeDelta(origin, it.longitude) } - lonMargin
        val east = shape.maxOf { longitudeDelta(origin, it.longitude) } + lonMargin
        return route.filter { (a, b) ->
            val ax = longitudeDelta(origin, a.longitude); val bx = longitudeDelta(origin, b.longitude)
            max(a.latitude, b.latitude) >= south && min(a.latitude, b.latitude) <= north &&
                max(ax, bx) >= west && min(ax, bx) <= east
        }
    }

    private fun impact(event: RoadEvent, route: List<Segment>): RouteEventImpact {
        if (event.areas.isNotEmpty()) {
            val covered = event.areas.any { covers(it, route) }
            val distance = if (covered) 0.0
                else event.areas.minOf { ring -> ring.minOf { distanceMeters(it, route) } }
            return RouteEventImpact(event, distance, covered)
        }
        if (event.path.size >= 2) {
            val samples = densify(event.path)
            val distances = samples.map { distanceMeters(it, route) }
            // A crossing road touches the route at one spot; the routed road overlaps it for a stretch.
            val overlap = distances.count { it <= SAME_ROAD_METERS } * (lengthMeters(event.path) / samples.size)
            val needed = min(MIN_OVERLAP_METERS, lengthMeters(event.path) / 2)
            return RouteEventImpact(event, distances.min(), overlap >= needed)
        }
        val distances = event.points.map { max(0.0, distanceMeters(it, route) - event.reachMeters) }
        return RouteEventImpact(event, distances.min(), distances.max() <= SAME_ROAD_METERS)
    }

    private fun covers(ring: List<GeoPoint>, route: List<Segment>): Boolean {
        if (ring.size < 3) return false
        // Work in degrees relative to the ring so an antimeridian crossing stays contiguous.
        val origin = ring.first().longitude
        fun x(p: GeoPoint) = longitudeDelta(origin, p.longitude)
        val edges = (ring + ring.first()).zipWithNext()

        fun inside(p: GeoPoint): Boolean = edges.count { (a, b) ->
            (a.latitude > p.latitude) != (b.latitude > p.latitude) &&
                x(p) < (x(b) - x(a)) * (p.latitude - a.latitude) / (b.latitude - a.latitude) + x(a)
        } % 2 == 1

        fun side(a: GeoPoint, b: GeoPoint, p: GeoPoint) =
            sign((x(b) - x(a)) * (p.latitude - a.latitude) - (b.latitude - a.latitude) * (x(p) - x(a)))

        return route.any { (a, b) ->
            inside(a) || inside(b) || edges.any { (c, d) ->
                side(a, b, c) * side(a, b, d) < 0 && side(c, d, a) * side(c, d, b) < 0
            }
        }
    }

    private fun lengthMeters(line: List<GeoPoint>): Double =
        line.zipWithNext().sumOf { (a, b) -> haversineMeters(a, b) }

    /** Evenly spaced samples, at most [MAX_SAMPLES] of them, so long events stay cheap to match. */
    private fun densify(line: List<GeoPoint>): List<GeoPoint> {
        val length = lengthMeters(line)
        val step = max(SAMPLE_METERS, length / MAX_SAMPLES)
        val samples = mutableListOf<GeoPoint>()
        var next = step / 2
        var walked = 0.0
        for ((a, b) in line.zipWithNext()) {
            val segment = haversineMeters(a, b)
            while (next <= walked + segment && segment > 0.0) {
                val t = (next - walked) / segment
                samples += GeoPoint(
                    a.latitude + (b.latitude - a.latitude) * t,
                    a.longitude + longitudeDelta(a.longitude, b.longitude) * t
                )
                next += step
            }
            walked += segment
        }
        return samples.ifEmpty { listOf(line.first()) }
    }

    private fun longitudeDelta(from: Double, to: Double): Double = (to - from + 180.0).mod(360.0) - 180.0

    private fun distanceMeters(point: GeoPoint, route: List<Segment>): Double =
        route.minOf { (a, b) -> segmentDistanceMeters(point, a, b) }

    private fun segmentDistanceMeters(p: GeoPoint, a: GeoPoint, b: GeoPoint): Double {
        val lonScale = METERS_PER_DEGREE * cos(Math.toRadians(p.latitude))
        val ax = longitudeDelta(p.longitude, a.longitude) * lonScale
        val ay = (a.latitude - p.latitude) * METERS_PER_DEGREE
        val dx = longitudeDelta(a.longitude, b.longitude) * lonScale
        val dy = (b.latitude - a.latitude) * METERS_PER_DEGREE
        val t = if (dx == 0.0 && dy == 0.0) 0.0 else (-(ax * dx + ay * dy) / (dx * dx + dy * dy)).coerceIn(0.0, 1.0)
        return hypot(ax + t * dx, ay + t * dy)
    }

    private fun haversineMeters(a: GeoPoint, b: GeoPoint): Double {
        val dLat = Math.toRadians(b.latitude - a.latitude)
        val dLon = Math.toRadians(b.longitude - a.longitude)
        val lat1 = Math.toRadians(a.latitude); val lat2 = Math.toRadians(b.latitude)
        val h = sin(dLat / 2).pow(2) + cos(lat1) * cos(lat2) * sin(dLon / 2).pow(2)
        return 2 * EARTH_RADIUS_M * asin(sqrt(h))
    }

    private const val EARTH_RADIUS_M = 6_371_000.0
    private const val METERS_PER_DEGREE = EARTH_RADIUS_M * PI / 180.0
    private const val HOUR_MS = 3_600_000L
    private const val SAME_ROAD_METERS = 30.0
    private const val MIN_OVERLAP_METERS = 100.0
    private const val SAMPLE_METERS = 10.0
    private const val MAX_SAMPLES = 400
}
