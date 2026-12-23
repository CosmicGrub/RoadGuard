package com.cosmicgrub.roadguard.navigation

import com.cosmicgrub.roadguard.data.GeoPoint
import com.cosmicgrub.roadguard.data.NavigationRouteProvider
import com.cosmicgrub.roadguard.data.PlaceSearchProvider
import com.cosmicgrub.roadguard.domain.RouteCandidate
import com.cosmicgrub.roadguard.domain.RoutePolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NavigationViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val policies = mutableListOf<RoutePolicy>()
    private val origins = mutableListOf<GeoPoint>()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    /** Latitude doubles as the route id and, in seconds, as how long the provider takes. */
    private fun place(latitude: Double) = PlaceSuggestion("$latitude", "Place $latitude", "", GeoPoint(latitude, 0.0))

    private fun viewModel() = NavigationViewModel(NavigationController(
        places = object : PlaceSearchProvider {
            override suspend fun search(query: String, near: GeoPoint?): List<PlaceSuggestion> {
                delay(1_000)
                return listOf(PlaceSuggestion(query, query, "", GeoPoint(1.0, 0.0)))
            }
        },
        routing = object : NavigationRouteProvider {
            override suspend fun routes(origin: GeoPoint, destination: GeoPoint, policy: RoutePolicy): List<RouteOption> {
                policies += policy
                origins += origin
                delay((destination.latitude * 1_000).toLong())
                return listOf(RouteOption(
                    RouteCandidate("${destination.latitude}", 1.0, 1.0, 0, false, 0, 0, 0.0), emptyList(), emptyList(), true
                ))
            }
        }
    )).apply { setOrigin(GeoPoint(0.0, 0.0), fixedAtMs = 1_000) }

    @Test fun latestDestinationWinsOverASlowerEarlierOne() = runTest(dispatcher) {
        val model = viewModel()
        model.chooseDestination(place(9.0))
        advanceTimeBy(100)
        model.chooseDestination(place(1.0))
        advanceUntilIdle()
        assertEquals("1.0", model.state.value.selectedRouteId)
        assertNull(model.state.value.error)
    }

    @Test fun newDestinationClearsPreviousRoutes() = runTest(dispatcher) {
        val model = viewModel()
        model.chooseDestination(place(1.0))
        advanceUntilIdle()
        model.chooseDestination(place(9.0))
        advanceTimeBy(100)
        assertTrue(model.state.value.routes.isEmpty())
        assertNull(model.state.value.selectedRouteId)
    }

    @Test fun editingTheQueryDropsOldSuggestionsWithoutAnError() = runTest(dispatcher) {
        val model = viewModel()
        model.queryChanged("Austin")
        advanceUntilIdle()
        assertEquals(1, model.state.value.suggestions.size)
        model.queryChanged("Dallas")
        assertTrue(model.state.value.suggestions.isEmpty())
        advanceTimeBy(500) // The search for Dallas is now in flight.
        model.queryChanged("Waco")
        advanceTimeBy(100)
        assertNull(model.state.value.error)
        advanceUntilIdle()
        assertEquals("Waco", model.state.value.suggestions.single().name)
        assertNull(model.state.value.error)
    }

    @Test fun changedPolicyWaitsForAFixTakenAfterUpdatesWerePaused() = runTest(dispatcher) {
        val model = viewModel()
        model.chooseDestination(place(1.0))
        advanceUntilIdle()
        // The driver opens the switches, drives on, changes one and comes back.
        model.locationPaused(atMs = 5_000)
        model.policyChanged(RoutePolicy(tollsAllowed = true))
        model.setOrigin(GeoPoint(0.0, 0.0), fixedAtMs = 1_000) // the last known position is replayed first
        advanceUntilIdle()
        assertEquals(listOf(GeoPoint(0.0, 0.0)), origins)
        assertTrue(model.state.value.routes.isEmpty())
        assertTrue(model.state.value.isRouting)

        model.setOrigin(GeoPoint(5.0, 0.0), fixedAtMs = 60_000)
        model.setOrigin(GeoPoint(5.1, 0.0), fixedAtMs = 61_000)
        advanceUntilIdle()
        assertEquals(listOf(GeoPoint(0.0, 0.0), GeoPoint(5.0, 0.0)), origins)
        assertEquals("1.0", model.state.value.selectedRouteId)
        assertNull(model.state.value.error)
    }

    @Test fun changedPolicyIsAppliedToTheCurrentDestination() = runTest(dispatcher) {
        val model = viewModel()
        model.chooseDestination(place(1.0))
        advanceUntilIdle()
        model.policyChanged(RoutePolicy(tollsAllowed = true))
        assertTrue(model.state.value.routes.isEmpty())
        advanceUntilIdle()
        assertEquals(listOf(false, true), policies.map { it.tollsAllowed })
        assertEquals("1.0", model.state.value.selectedRouteId)
    }
}
