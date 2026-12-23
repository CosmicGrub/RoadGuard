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
    private val routes = listOf(listOf(GeoPoint(31.0, -97.0), GeoPoint(31.01, -97.0)))
    private val near = """{"features":[{"id":"n","geometry":{"type":"LineString","coordinates":[[-97.5,31.005],[-96.5,31.005]]},"properties":{"core_details":{}}},
        {"id":"far","geometry":{"type":"Point","coordinates":[-90.0,31.0]},"properties":{"core_details":{}}}]}"""

    private fun http(answer: suspend (String) -> String) = object : SimpleHttpClient() {
        override suspend fun get(url: String, headers: Map<String, String>) = answer(url)
    }

    @Test fun failedFeedLeavesTheSnapshotIncompleteButKeepsOthers() = runBlocking {
        val provider = WzdxRoadEventProvider(
            listOf(WzdxFeed("a", "https://a.example"), WzdxFeed("b", "https://b.example")),
            http { if ("a." in it) throw IOException("down") else near }
        )
        val snapshot = provider.snapshot(routes)
        assertEquals(listOf("n"), snapshot.events.map { it.id })
        assertFalse(snapshot.complete)
    }

    @Test fun feedsAreFetchedConcurrently() = runBlocking {
        val both = List(2) { CompletableDeferred<Unit>() }
        val provider = WzdxRoadEventProvider(
            listOf(WzdxFeed("a", "https://a.example"), WzdxFeed("b", "https://b.example")),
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
        val provider = WzdxRoadEventProvider(listOf(WzdxFeed("a", "https://a.example")), http {
            started.complete(Unit)
            awaitCancellation()
        })
        val request = launch { provider.snapshot(routes); finished = true }
        started.await()
        request.cancelAndJoin()
        assertFalse(finished)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsCleartextFeed() { WzdxFeed("a", "http://a.example") }
}
