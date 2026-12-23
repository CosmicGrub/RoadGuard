package com.cosmicgrub.roadguard.data

import com.cosmicgrub.roadguard.domain.RoadCondition
import com.cosmicgrub.roadguard.domain.RoadEventType
import com.cosmicgrub.roadguard.domain.RouteIntelligence
import java.util.Collections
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
        assertTrue("about 111 km at 25 km spacing, asked once", http.requests.size in 5..6)
        assertTrue(http.requests.first().first.endsWith("point=31.0000,-97.0000"))
        assertTrue(http.requests.all { it.second["User-Agent"].orEmpty().startsWith("RoadGuard") })
    }

    @Test fun oneFailedPointLeavesWeatherUncheckedButKeepsAlerts() = runTest {
        val http = FakeHttp { if (it.endsWith("31.0000,-97.0000")) error("down") else zoneAlert }
        val report = NwsRoadEventProvider(http, { 1000 }).report(listOf(route))
        assertTrue(report.checked.isEmpty())
        assertEquals(1, report.events.size)
        assertEquals(1.0, RouteIntelligence.summarize(route, report.events, 1000).weatherRisk, 0.0)
    }

    @Test fun veryLongRouteIsNotCalledFullyChecked() = runTest {
        val http = FakeHttp { nothing }
        val report = NwsRoadEventProvider(http, { 1000 }).report(listOf(listOf(GeoPoint(25.0, -97.0), GeoPoint(48.0, -97.0))))
        assertEquals(NwsRoadEventProvider.MAX_SAMPLES, http.requests.size)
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
