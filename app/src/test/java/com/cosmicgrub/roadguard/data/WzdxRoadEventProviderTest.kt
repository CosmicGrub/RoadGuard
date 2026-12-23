package com.cosmicgrub.roadguard.data

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WzdxRoadEventProviderTest {
    private fun box(south: Double, west: Double, north: Double, east: Double) =
        listOf(GeoPoint(south, west), GeoPoint(south, east), GeoPoint(north, east), GeoPoint(north, west))
    private val texas = box(26.0, -106.0, 36.0, -94.0)
    private val routes = listOf(listOf(GeoPoint(31.0, -97.0), GeoPoint(31.01, -97.0)))
    private val near = """{"features":[{"id":"n","geometry":{"type":"LineString","coordinates":[[-97.5,31.005],[-96.5,31.005]]},"properties":{"core_details":{}}},
        {"id":"far","geometry":{"type":"Point","coordinates":[-90.0,31.0]},"properties":{"core_details":{}}}]}"""

    private fun http(answer: suspend (String) -> String) = object : SimpleHttpClient() {
        override suspend fun get(url: String, headers: Map<String, String>) = answer(url)
    }

    @Test fun failedFeedLeavesTheSnapshotIncompleteButKeepsOthers() = runBlocking {
        val provider = WzdxRoadEventProvider(
            listOf(WzdxFeed("a", "https://a.example", listOf(texas)), WzdxFeed("b", "https://b.example", listOf(texas))),
            http { if ("a." in it) throw IOException("down") else near }
        )
        val snapshot = provider.snapshot(routes)
        assertEquals(listOf("n"), snapshot.events.map { it.id })
        assertFalse(snapshot.complete)
    }

    @Test fun anAnswerWithoutAFeatureListIsAFailedFeed() = runBlocking {
        listOf("{}", """{"features":null}""", """{"error":"maintenance"}""").forEach { answer ->
            val provider = WzdxRoadEventProvider(listOf(WzdxFeed("a", "https://a.example", listOf(texas))), http { answer })
            assertFalse(answer, provider.snapshot(routes).complete)
        }
    }

    @Test fun aRouteOutsideEveryFeedsAreaIsNotCovered() = runBlocking {
        val empty = http { """{"features":[]}""" }
        val inside = routes.single()
        val leaving = listOf(GeoPoint(31.0, -97.0), GeoPoint(31.0, -92.0))
        // Both ends are covered, but the straight between them crosses the gap from -99 to -98.
        val split = listOf(box(26.0, -106.0, 36.0, -99.0), box(26.0, -98.0, 36.0, -94.0))
        val throughTheGap = listOf(GeoPoint(31.0, -100.0), GeoPoint(31.0, -97.0))

        val one = WzdxRoadEventProvider(listOf(WzdxFeed("tx", "https://a.example", listOf(texas))), empty)
        assertEquals(setOf(1), one.snapshot(listOf(inside, leaving, throughTheGap)).uncoveredRoutes)

        val gap = WzdxRoadEventProvider(listOf(WzdxFeed("tx", "https://a.example", split)), empty)
        assertEquals(setOf(1), gap.snapshot(listOf(inside, throughTheGap)).uncoveredRoutes)

        val neighbours = WzdxRoadEventProvider(listOf(
            WzdxFeed("tx", "https://a.example", listOf(texas)),
            WzdxFeed("la", "https://b.example", listOf(box(29.0, -94.0, 33.0, -89.0)))
        ), empty)
        assertEquals(emptySet<Int>(), neighbours.snapshot(listOf(inside, leaving)).uncoveredRoutes)
    }

    @Test fun feedsAreFetchedConcurrently() = runBlocking {
        val both = List(2) { CompletableDeferred<Unit>() }
        val provider = WzdxRoadEventProvider(
            listOf(WzdxFeed("a", "https://a.example", listOf(texas)), WzdxFeed("b", "https://b.example", listOf(texas))),
            http { url ->
                val mine = if ("a." in url) 0 else 1
                both[mine].complete(Unit)
                both[1 - mine].await()
                near
            }
        )
        assertTrue(withTimeout(5_000) { provider.snapshot(routes) }.complete)
    }

    @Test fun cancellationIsNotTreatedAsAnEmptyFeed() = runBlocking {
        val started = CompletableDeferred<Unit>()
        var finished = false
        val provider = WzdxRoadEventProvider(listOf(WzdxFeed("a", "https://a.example", listOf(texas))), http {
            started.complete(Unit)
            awaitCancellation()
        })
        val request = launch { provider.snapshot(routes); finished = true }
        started.await()
        request.cancelAndJoin()
        assertFalse(finished)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsCleartextFeed() { WzdxFeed("a", "http://a.example", listOf(texas)) }
}
