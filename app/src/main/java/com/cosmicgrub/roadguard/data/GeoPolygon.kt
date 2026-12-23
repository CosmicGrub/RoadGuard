package com.cosmicgrub.roadguard.data

/** Signed shortest way from one longitude to another, so shapes across the antimeridian stay contiguous. */
internal fun longitudeDelta(from: Double, to: Double): Double = (to - from + 180.0).mod(360.0) - 180.0

/** Whether [point] lies inside [ring] (closed or not). */
internal fun ringContains(ring: List<GeoPoint>, point: GeoPoint): Boolean {
    if (ring.size < 3) return false
    val origin = ring.first().longitude
    val px = longitudeDelta(origin, point.longitude)
    var inside = false
    var b = ring.last()
    for (a in ring) {
        if ((a.latitude > point.latitude) != (b.latitude > point.latitude)) {
            val ax = longitudeDelta(origin, a.longitude)
            val bx = longitudeDelta(origin, b.longitude)
            if (px < (bx - ax) * (point.latitude - a.latitude) / (b.latitude - a.latitude) + ax) inside = !inside
        }
        b = a
    }
    return inside
}
