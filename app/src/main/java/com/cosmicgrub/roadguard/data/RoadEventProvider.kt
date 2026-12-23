package com.cosmicgrub.roadguard.data

import com.cosmicgrub.roadguard.domain.RoadCondition
import com.cosmicgrub.roadguard.domain.RoadEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/** What a source found, and which conditions its answer covers for the whole of every route asked about. */
data class RoadEventReport(
    val events: List<RoadEvent>,
    val checked: Set<RoadCondition> = emptySet()
)

interface RouteEventSource {
    /** True for a source that only knows the weather. It is not asked, or sent the route, when the driver has weather off. */
    val weatherOnly: Boolean get() = false

    /** Must leave a condition out of [RoadEventReport.checked] when any part of the lookup failed. */
    suspend fun report(routes: List<List<GeoPoint>>): RoadEventReport
}

/** How long one source may spend on all its requests together. */
internal const val SOURCE_DEADLINE_MS = 7_000L

/** Runs requests side by side under one deadline. Whatever fails or is late becomes null; the rest is kept. */
internal suspend fun <T, R : Any> gather(items: List<T>, parallel: Int, request: suspend (T) -> R): List<R?> =
    coroutineScope {
        val slots = Semaphore(parallel)
        items.map { item ->
            async {
                try {
                    withTimeoutOrNull(SOURCE_DEADLINE_MS) { slots.withPermit { request(item) } }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (failure: Exception) {
                    null
                }
            }
        }.awaitAll()
    }

/** Longitude arithmetic that stays correct across the antimeridian. */
object Longitudes {
    /** Signed shortest way from one longitude to another, in -180..180. */
    fun delta(from: Double, to: Double): Double {
        val raw = (to - from) % 360.0
        return when {
            raw > 180.0 -> raw - 360.0
            raw < -180.0 -> raw + 360.0
            else -> raw
        }
    }

    /** West and east edges of the narrowest span holding every value. East may exceed 180. */
    fun span(values: List<Double>): Pair<Double, Double>? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        var west = sorted.first()
        var east = sorted.last()
        for (i in 1 until sorted.size) {
            val wrappedWidth = sorted[i - 1] + 360.0 - sorted[i]
            if (wrappedWidth < east - west) {
                west = sorted[i]
                east = sorted[i - 1] + 360.0
            }
        }
        return west to east
    }
}

/** [east] may exceed 180 when the box crosses the antimeridian. */
data class GeoBounds(
    val south: Double,
    val west: Double,
    val north: Double,
    val east: Double
) {
    fun intersects(other: GeoBounds): Boolean =
        south <= other.north && other.south <= north &&
            listOf(-360.0, 0.0, 360.0).any { west + it <= other.east && other.west <= east + it }

    fun contains(point: GeoPoint): Boolean =
        intersects(GeoBounds(point.latitude, point.longitude, point.latitude, point.longitude))

    companion object {
        fun around(points: List<GeoPoint>, paddingDegrees: Double = 0.02): GeoBounds? {
            val (west, east) = Longitudes.span(points.map { it.longitude }) ?: return null
            return GeoBounds(
                south = points.minOf { it.latitude } - paddingDegrees,
                west = west - paddingDegrees,
                north = points.maxOf { it.latitude } + paddingDegrees,
                east = east + paddingDegrees
            )
        }
    }
}
