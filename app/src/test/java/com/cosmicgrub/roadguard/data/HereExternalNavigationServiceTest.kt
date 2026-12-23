package com.cosmicgrub.roadguard.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HereExternalNavigationServiceTest {
    private val config = ProviderConfig("https://discover.example", "https://router.example", "key")
    private val point = GeoPoint(31.0, -97.0)

    private fun route(id: String, notice: String) =
        """{"id":"$id","sections":[{"summary":{"length":1,"duration":1},"polyline":"BFoz5xJ67i1B1B7PzIhaxL7Y","notices":[$notice]}]}"""

    @Test fun dropsRoutesWithUnhandledCriticalNotices() = runBlocking {
        val http = object : SimpleHttpClient() {
            override suspend fun get(url: String, headers: Map<String, String>) = """{"routes":[
                ${route("blocked", """{"code":"violatedBlockedRoad","severity":"critical"}""")},
                ${route("info", """{"code":"noSchedule","severity":"info"}""")},
                ${route("toll", """{"code":"violatedAvoidTollRoad","severity":"critical"}""")}]}"""
        }
        val routes = HereExternalNavigationService(config, http).routes(point, point, true)
        assertEquals(listOf("info", "toll"), routes.map { it.id })
        assertTrue(routes.last().providerReportsToll)
    }
}
