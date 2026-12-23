package com.cosmicgrub.roadguard.data

import com.cosmicgrub.roadguard.domain.RoadCondition
import com.cosmicgrub.roadguard.domain.RoadEventType
import com.cosmicgrub.roadguard.domain.RouteIntelligence
import java.util.Collections
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class RoadEventSourcesTest {
    private class FakeHttp(private val answer: (String) -> String) : SimpleHttpClient() {
        val requests: MutableList<Pair<String, Map<String, String>>> = Collections.synchronizedList(mutableListOf())
        override suspend fun get(url: String, headers: Map<String, String>): String {
            requests += url to headers
            return answer(url)
        }
    }

    private val route = listOf(GeoPoint(31.0, -97.0), GeoPoint(32.0, -97.0))
    private val nothing = """{"features":[]}"""
    private val zoneAlert = """{"features":[{"id":"z","geometry":null,"properties":{"id":"z","status":"Actual","event":"Blizzard Warning","severity":"Extreme","certainty":"Observed"}}]}"""

    @Test fun weatherIsAskedAlongTheWholeRoute() = runTest {
        val http = FakeHttp { nothing }
        val report = NwsRoadEventProvider(http, { 1000 }).report(listOf(route, route))
        assertEquals(setOf(RoadCondition.WEATHER), report.checked)
        val points = http.requests.filter { "&point=" in it.first }
        assertTrue("about 111 km at 25 km spacing, asked once", points.size in 5..6)
        assertTrue(points.any { it.first.endsWith("point=31.0000,-97.0000") })
        assertTrue(http.requests.all { it.second["User-Agent"].orEmpty().startsWith("RoadGuard") })
    }

    @Test fun oneFailedPointLeavesWeatherUncheckedButKeepsAlerts() = runTest {
        val http = FakeHttp { if (it.endsWith("&point=31.0000,-97.0000")) error("down") else zoneAlert }
        val report = NwsRoadEventProvider(http, { 1000 }).report(listOf(route))
        assertTrue(report.checked.isEmpty())
        assertEquals(1, report.events.size)
        assertEquals(1.0, RouteIntelligence.summarize(route, report.events, 1000).weatherRisk, 0.0)
    }

    @Test fun veryLongRouteIsNotCalledFullyChecked() = runTest {
        val http = FakeHttp { nothing }
        val long = listOf(GeoPoint(25.0, -97.0), GeoPoint(48.0, -97.0))
        val alternative = listOf(GeoPoint(25.0, -90.0), GeoPoint(48.0, -90.0))
        val report = NwsRoadEventProvider(http, { 1000 }).report(listOf(long, alternative))
        assertTrue(report.checked.isEmpty())
        val asked = http.requests.map { it.first }.filter { "&point=" in it }
        assertTrue(asked.size <= NwsRoadEventProvider.MAX_SAMPLES)
        assertEquals("both alternatives get the same attention",
            asked.count { it.endsWith("-97.0000") }, asked.count { it.endsWith("-90.0000") })
    }

    @Test fun stormBetweenTwoSamplesIsFound() = runTest {
        val storm = """{"features":[{"geometry":{"type":"Polygon","coordinates":[[[-97.05,31.1],[-96.95,31.1],[-96.95,31.13],[-97.05,31.13],[-97.05,31.1]]]},"properties":{"id":"t","status":"Actual","event":"Tornado Warning","severity":"Extreme","certainty":"Observed"}}]}"""
        val http = FakeHttp { if (it == NwsRoadEventProvider.STORM_ALERTS) storm else nothing }
        val report = NwsRoadEventProvider(http, { 1000 }).report(listOf(route))
        assertEquals(1.0, RouteIntelligence.summarize(route, report.events, 1000).weatherRisk, 0.0)
    }

    @Test fun placesTheServiceDoesNotWatchAreNotVerified() = runTest {
        val http = FakeHttp { if ("/points/" in it) throw ProviderHttpException(404, "") else nothing }
        assertTrue(NwsRoadEventProvider(http, { 1000 }).report(listOf(route)).checked.isEmpty())
    }

    @Test fun lateAnswersDoNotDiscardTheOnesThatArrived() = runTest {
        val http = object : SimpleHttpClient() {
            override suspend fun get(url: String, headers: Map<String, String>): String =
                if (url.endsWith("&point=31.0000,-97.0000") || url.endsWith("/points/31.0000,-97.0000")) zoneAlert else awaitCancellation()
        }
        val report = NwsRoadEventProvider(http, { 1000 }).report(listOf(route))
        assertEquals(1, report.events.size)
        assertTrue(report.checked.isEmpty())
    }

    @Test fun workZoneFeedClearsOnlyRoutesInsideItsCoverage() = runTest {
        suspend fun checked(coverage: GeoBounds?) = WzdxRoadEventProvider(
            listOf(WzdxFeed("DOT", "https://dot.example/wzdx", coverage)), FakeHttp { nothing }
        ).report(listOf(route)).checked
        assertTrue(RoadCondition.CLOSURES in checked(GeoBounds(25.0, -107.0, 37.0, -93.0)))
        assertTrue(checked(GeoBounds(25.0, -107.0, 31.5, -93.0)).isEmpty())
        assertTrue(checked(null).isEmpty())
    }

    @Test fun oneBrokenFeedDoesNotHideAnother() = runTest {
        val good = """{"features":[{"id":"w","geometry":{"type":"Point","coordinates":[-97.0,31.5]},"properties":{"vehicle_impact":"all-lanes-closed"}}]}"""
        val report = WzdxRoadEventProvider(
            listOf(WzdxFeed("A", "https://a.example"), WzdxFeed("B", "https://b.example")),
            FakeHttp { if ("//a." in it) error("down") else good }
        ).report(listOf(route))
        assertEquals(RoadEventType.ROAD_CLOSURE, report.events.single().type)
    }

    @Test(expected = IllegalArgumentException::class)
    fun workZoneFeedMustUseHttps() { WzdxFeed("DOT", "http://dot.example/wzdx") }
}
