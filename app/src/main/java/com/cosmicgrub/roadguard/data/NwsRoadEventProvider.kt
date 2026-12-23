package com.cosmicgrub.roadguard.data

import com.cosmicgrub.roadguard.domain.EventShape
import com.cosmicgrub.roadguard.domain.RoadCondition
import com.cosmicgrub.roadguard.domain.RoadEvent
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Weather alerts for places along each route. The API answers per point, so the route is sampled. */
class NwsRoadEventProvider(
    private val http: SimpleHttpClient = SimpleHttpClient(),
    private val clock: () -> Long = System::currentTimeMillis,
    // The API asks every caller to identify itself.
    private val userAgent: String = "RoadGuard (github.com/CosmicGrub/RoadGuard)"
) : RouteEventSource {
    override suspend fun report(routes: List<List<GeoPoint>>): RoadEventReport = coroutineScope {
        val samples = samplePoints(routes)
        val now = clock()
        val slots = Semaphore(MAX_PARALLEL)
        val answers = samples.map { point -> async { slots.withPermit { alerts(point, now) } } }.awaitAll()
        val complete = samples.isNotEmpty() && samples.size < MAX_SAMPLES && answers.none { it == null }
        RoadEventReport(
            events = merge(answers.filterNotNull().flatten()),
            checked = if (complete) setOf(RoadCondition.WEATHER) else emptySet()
        )
    }

    private suspend fun alerts(point: GeoPoint, now: Long): List<RoadEvent>? = try {
        val near = EventShape.Places(listOf(point), SAMPLE_REACH_METERS)
        NwsAlertParser.events(http.get(url(point), mapOf("User-Agent" to userAgent)), SOURCE, now, near)
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (failure: Exception) {
        null
    }

    /** One zone alert is returned for every sample inside the zone; it applies at all of them. */
    private fun merge(events: List<RoadEvent>): List<RoadEvent> =
        events.groupBy { it.id }.values.map { same ->
            val first = same.first()
            val shape = first.shape
            if (shape !is EventShape.Places) first
            else first.copy(shape = shape.copy(points = same.flatMap { it.shape.points }.distinct()))
        }

    companion object {
        private const val SOURCE = "National Weather Service"
        private const val MAX_PARALLEL = 6
        internal const val MAX_SAMPLES = 60
        internal const val SAMPLE_SPACING_METERS = 25_000.0
        private const val SAMPLE_REACH_METERS = 15_000.0
        private const val METERS_PER_DEGREE = 111_195.0

        internal fun url(point: GeoPoint): String =
            "https://api.weather.gov/alerts/active?status=actual&message_type=alert,update&point=" +
                String.format(Locale.US, "%.4f,%.4f", point.latitude, point.longitude)

        /** Points no further apart than the spacing. Samples shared by alternative routes are asked for once. */
        internal fun samplePoints(routes: List<List<GeoPoint>>): List<GeoPoint> {
            val samples = mutableListOf<GeoPoint>()
            fun add(point: GeoPoint) {
                if (samples.none { meters(it, point) < SAMPLE_SPACING_METERS / 5 }) samples += point
            }
            for (route in routes) {
                route.firstOrNull()?.let(::add)
                var sinceSample = 0.0
                for ((a, b) in route.zipWithNext()) {
                    val length = meters(a, b)
                    val steps = ceil(length / 5_000.0).toInt().coerceAtLeast(1)
                    for (step in 1..steps) {
                        sinceSample += length / steps
                        if (sinceSample < SAMPLE_SPACING_METERS) continue
                        val t = step.toDouble() / steps
                        add(GeoPoint(
                            a.latitude + (b.latitude - a.latitude) * t,
                            a.longitude + Longitudes.delta(a.longitude, b.longitude) * t
                        ))
                        sinceSample = 0.0
                    }
                }
                route.lastOrNull()?.let(::add)
            }
            return samples.take(MAX_SAMPLES)
        }

        private fun meters(a: GeoPoint, b: GeoPoint): Double = hypot(
            (b.latitude - a.latitude) * METERS_PER_DEGREE,
            Longitudes.delta(a.longitude, b.longitude) * METERS_PER_DEGREE * cos(Math.toRadians(a.latitude))
        )
    }
}
