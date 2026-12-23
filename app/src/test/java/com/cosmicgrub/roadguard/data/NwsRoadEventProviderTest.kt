package com.cosmicgrub.roadguard.data

import com.cosmicgrub.roadguard.domain.RouteIntelligence
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NwsRoadEventProviderTest {
    // About 111 km due north.
    private val route = listOf(GeoPoint(31.0, -97.0), GeoPoint(32.0, -97.0))
    private val zoneAlert = """{"features":[{"id":"z","geometry":null,"properties":{"id":"z","status":"Actual","event":"Winter Storm Warning","severity":"Extreme","certainty":"Observed"}}]}"""

    private fun http(answer: (String) -> String) = object : SimpleHttpClient() {
        val agents = ConcurrentLinkedQueue<String?>()
        override suspend fun get(url: String, headers: Map<String, String>): String {
            agents += headers["User-Agent"]
            return answer(url)
        }
    }

    @Test fun samplesTheWholeRouteAndSharesPointsBetweenAlternatives() {
        val samples = NwsRoadEventProvider().samplePoints(listOf(route, route))
        assertEquals(listOf(31.0, 31.27, 31.54, 31.81, 32.0), samples.map { Math.round(it.latitude * 100) / 100.0 })
    }

    @Test fun zoneAlertAwayFromTheRouteCentreReachesTheRoute() = runBlocking {
        val http = http { if ("point=32.0%2C" in it) zoneAlert else """{"features":[]}""" }
        val snapshot = NwsRoadEventProvider(http, clock = { 1000 }, userAgent = "RoadGuard/test").snapshot(listOf(route))
        assertTrue(snapshot.complete)
        assertEquals(1.0, RouteIntelligence.summarize(route, snapshot.events, 1000).weatherRisk, 0.0)
        val elsewhere = listOf(GeoPoint(33.0, -97.0), GeoPoint(34.0, -97.0))
        assertEquals(0.0, RouteIntelligence.summarize(elsewhere, snapshot.events, 1000).weatherRisk, 0.0)
        assertTrue(http.agents.all { it == "RoadGuard/test" })
    }

    @Test fun anAnswerWithoutAFeatureListIsNotAnAllClear() = runBlocking {
        val http = http { """{"title":"Service unavailable"}""" }
        assertFalse(NwsRoadEventProvider(http, clock = { 1000 }).snapshot(listOf(route)).complete)
    }

    @Test fun partialFailureIsReportedAsIncomplete() = runBlocking {
        val http = http { if ("point=32.0%2C" in it) throw IOException("down") else zoneAlert }
        val snapshot = NwsRoadEventProvider(http, clock = { 1000 }).snapshot(listOf(route))
        assertFalse(snapshot.complete)
        assertEquals(4, snapshot.events.single().points.size)
    }
}
