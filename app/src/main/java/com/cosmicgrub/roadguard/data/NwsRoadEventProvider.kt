package com.cosmicgrub.roadguard.data

import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.round
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

class NwsRoadEventProvider(
    private val http: SimpleHttpClient = SimpleHttpClient(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val userAgent: String = "RoadGuard"
) : BoundedRoadEventProvider {
    override val layers = setOf(RoadEventLayer.WEATHER)

    /** NWS resolves alerts for one coordinate per query, so the routes are sampled along their length. */
    override suspend fun snapshot(routes: List<List<GeoPoint>>): RoadEventSnapshot = coroutineScope {
        val samples = samplePoints(routes)
        val slots = Semaphore(MAX_CONCURRENT_QUERIES)
        val results = samples.take(MAX_QUERIES).map { point ->
            async {
                feedOrNull {
                    val json = slots.withPermit { http.get(url(point), mapOf("User-Agent" to userAgent)) }
                    withContext(Dispatchers.Default) {
                        NwsAlertParser.events(json, "National Weather Service", clock(), point, SAMPLE_REACH_METERS)
                    }
                }
            }
        }.awaitAll()
        val events = results.filterNotNull().flatten().groupBy { it.id }.values.map { same ->
            same.first().copy(points = same.flatMap { it.points }.distinct())
        }
        RoadEventSnapshot(
            events = events,
            complete = samples.isNotEmpty() && samples.size <= MAX_QUERIES && results.none { it == null }
        )
    }

    /** Points no farther apart than [SAMPLE_SPACING_METERS] along each route, shared between alternatives. */
    internal fun samplePoints(routes: List<List<GeoPoint>>): List<GeoPoint> {
        val samples = mutableListOf<GeoPoint>()
        fun add(point: GeoPoint) {
            if (samples.none { meters(it, point) <= SHARED_SAMPLE_METERS }) samples += point
        }
        for (route in routes.filter { it.isNotEmpty() }) {
            add(route.first())
            var sinceLast = 0.0
            for ((a, b) in route.zipWithNext()) {
                val length = meters(a, b)
                var along = SAMPLE_SPACING_METERS - sinceLast
                while (along <= length) {
                    val t = along / length
                    add(GeoPoint(
                        a.latitude + (b.latitude - a.latitude) * t,
                        a.longitude + longitudeDelta(a, b) * t
                    ))
                    along += SAMPLE_SPACING_METERS
                }
                sinceLast = length - (along - SAMPLE_SPACING_METERS)
            }
            add(route.last())
        }
        return samples
    }

    private fun longitudeDelta(a: GeoPoint, b: GeoPoint) = (b.longitude - a.longitude + 180.0).mod(360.0) - 180.0

    /** Flat-earth distance; only used to space samples. */
    private fun meters(a: GeoPoint, b: GeoPoint): Double = METERS_PER_DEGREE * hypot(
        b.latitude - a.latitude,
        longitudeDelta(a, b) * cos(Math.toRadians((a.latitude + b.latitude) / 2))
    )

    private fun url(point: GeoPoint) =
        "https://api.weather.gov/alerts/active?status=actual&message_type=alert,update" +
            "&point=" + enc(point.latitude) + "%2C" + enc(point.longitude)

    private fun enc(value: Double) =
        URLEncoder.encode((round(value * 10_000) / 10_000).toString(), StandardCharsets.UTF_8.toString())

    private companion object {
        const val METERS_PER_DEGREE = 111_195.0
        const val SAMPLE_SPACING_METERS = 30_000.0
        const val SHARED_SAMPLE_METERS = 10_000.0
        /** Covers the road between two samples, including one skipped in favour of a shared sample. */
        const val SAMPLE_REACH_METERS = SAMPLE_SPACING_METERS / 2 + SHARED_SAMPLE_METERS
        const val MAX_QUERIES = 48
        const val MAX_CONCURRENT_QUERIES = 8
    }
}
