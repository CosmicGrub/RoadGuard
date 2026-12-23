package com.cosmicgrub.roadguard.data

import com.cosmicgrub.roadguard.domain.EventShape
import com.cosmicgrub.roadguard.domain.RoadCondition
import com.cosmicgrub.roadguard.domain.RoadEvent
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot

/** Weather alerts for places along each route. */
class NwsRoadEventProvider(
    private val http: SimpleHttpClient = SimpleHttpClient(),
    private val clock: () -> Long = System::currentTimeMillis,
    // The API asks every caller to identify itself.
    private val userAgent: String = "RoadGuard (github.com/CosmicGrub/RoadGuard)"
) : RouteEventSource {
    override val weatherOnly = true

    override suspend fun report(routes: List<List<GeoPoint>>): RoadEventReport {
        val samples = samplePoints(routes)
        if (samples.points.isEmpty()) return RoadEventReport(emptyList())
        val now = clock()
        // Storm warnings are drawn as polygons that can fit between two samples, so those are fetched for the
        // whole country and matched here. Zone alerts have no outline and can only be asked for by point.
        val requests: List<suspend () -> Answer> =
            listOf(suspend { Answer(NwsAlertParser.events(fetch(STORM_ALERTS), SOURCE, now)) }) +
                samples.points.map { point -> suspend { alertsAt(point, now) } }
        val answers = gather(requests, MAX_PARALLEL) { it() }
        val complete = samples.complete && answers.all { it != null && it.covered }
        return RoadEventReport(
            events = merge(answers.flatMap { it?.events.orEmpty() }),
            checked = if (complete) setOf(RoadCondition.WEATHER) else emptySet()
        )
    }

    private class Answer(val events: List<RoadEvent>, val covered: Boolean = true)

    private suspend fun alertsAt(point: GeoPoint, now: Long): Answer {
        val near = EventShape.Places(listOf(point), SAMPLE_REACH_METERS)
        val events = NwsAlertParser.events(fetch(alertsUrl(point)), SOURCE, now, near)
        // No alerts abroad only means the service does not watch that place, which it says here with a 404.
        val covered = try {
            fetch(coverageUrl(point))
            true
        } catch (failure: ProviderHttpException) {
            false
        }
        return Answer(events, covered)
    }

    private suspend fun fetch(url: String) = http.get(url, mapOf("User-Agent" to userAgent))

    /** One zone alert is returned for every sample inside the zone; it applies at all of them. */
    private fun merge(events: List<RoadEvent>): List<RoadEvent> =
        events.groupBy { it.id }.values.map { same ->
            // The outline says more than the sample it was also found at.
            val first = same.firstOrNull { it.shape is EventShape.Area } ?: same.first()
            val shape = first.shape
            if (shape !is EventShape.Places) first
            else first.copy(shape = shape.copy(points = same.flatMap { it.shape.points }.distinct()))
        }

    companion object {
        private const val SOURCE = "National Weather Service"
        private const val MAX_PARALLEL = 8
        internal const val MAX_SAMPLES = 60
        internal const val SAMPLE_SPACING_METERS = 25_000.0
        private const val SAMPLE_REACH_METERS = 15_000.0
        private const val METERS_PER_DEGREE = 111_195.0

        private const val ALERTS = "https://api.weather.gov/alerts/active?status=actual&message_type=alert,update"

        internal val STORM_ALERTS = "$ALERTS&event=" + listOf(
            "Tornado Warning", "Severe Thunderstorm Warning", "Extreme Wind Warning", "Flash Flood Warning",
            "Flood Warning", "Flood Advisory", "Snow Squall Warning", "Dust Storm Warning", "Dust Advisory"
        ).joinToString(",") { it.replace(" ", "%20") }

        private fun alertsUrl(point: GeoPoint) = "$ALERTS&point=${text(point)}"
        private fun coverageUrl(point: GeoPoint) = "https://api.weather.gov/points/${text(point)}"
        private fun text(point: GeoPoint) =
            String.format(Locale.US, "%.4f,%.4f", point.latitude, Longitudes.delta(0.0, point.longitude))

        internal class Samples(val points: List<GeoPoint>, val complete: Boolean)

        /** Very long trips are sampled further apart, evenly over every alternative, and count as incomplete. */
        internal fun samplePoints(routes: List<List<GeoPoint>>): Samples {
            var spacing = SAMPLE_SPACING_METERS
            while (true) {
                val points = samplePoints(routes, spacing)
                if (points.size <= MAX_SAMPLES) return Samples(points, spacing == SAMPLE_SPACING_METERS)
                spacing *= 1.5
            }
        }

        /** Samples shared by alternative routes are asked for once. */
        private fun samplePoints(routes: List<List<GeoPoint>>, spacing: Double): List<GeoPoint> {
            val samples = mutableListOf<GeoPoint>()
            fun add(point: GeoPoint) {
                if (samples.none { meters(it, point) < spacing / 5 }) samples += point
            }
            for (route in routes) {
                route.firstOrNull()?.let(::add)
                var sinceSample = 0.0
                for ((a, b) in route.zipWithNext()) {
                    val length = meters(a, b)
                    val steps = ceil(length / 5_000.0).toInt().coerceAtLeast(1)
                    for (step in 1..steps) {
                        sinceSample += length / steps
                        if (sinceSample < spacing) continue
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
            return samples
        }

        private fun meters(a: GeoPoint, b: GeoPoint): Double = hypot(
            (b.latitude - a.latitude) * METERS_PER_DEGREE,
            Longitudes.delta(a.longitude, b.longitude) * METERS_PER_DEGREE * cos(Math.toRadians(a.latitude))
        )
    }
}
