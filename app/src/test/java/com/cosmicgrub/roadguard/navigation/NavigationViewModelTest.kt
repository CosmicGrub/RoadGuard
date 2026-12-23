package com.cosmicgrub.roadguard.navigation

import com.cosmicgrub.roadguard.data.*
import com.cosmicgrub.roadguard.domain.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NavigationViewModelTest {
    private val here = GeoPoint(31.0, -97.0)
    private val slow = PlaceSuggestion("slow", "Slow", "", GeoPoint(1.0, 1.0))
    private val fast = PlaceSuggestion("fast", "Fast", "", GeoPoint(2.0, 2.0))
    private val policies = mutableListOf<RoutePolicy>()
    private var failing = false

    private val places = object : PlaceSearchProvider {
        override suspend fun search(query: String, near: GeoPoint?): List<PlaceSuggestion> {
            delay(100)
            return listOf(slow)
        }
    }
    private val routing = object : NavigationRouteProvider {
        override suspend fun routes(origin: GeoPoint, destination: GeoPoint, policy: RoutePolicy): List<RouteOption> {
            policies += policy
            val place = if (destination == slow.point) slow else fast
            delay(if (place == slow) 5_000 else 10)
            if (failing) error("offline")
            val candidate = RouteCandidate(place.id, 1.0, 1.0, 0, false, 0, 0, 0.0)
            return listOf(RouteOption(candidate, listOf(origin, destination), emptyList(), zeroTollVerified = true))
        }
    }
    private val model = NavigationViewModel(NavigationController(places, routing))
    private val state get() = model.state.value

    @Before fun main() = Dispatchers.setMain(StandardTestDispatcher())
    @After fun reset() = Dispatchers.resetMain()

    @Test fun slowOlderRequestCannotReplaceNewerDestination() = runTest {
        model.setOrigin(here)
        model.chooseDestination(slow); advanceTimeBy(1)
        model.chooseDestination(fast); advanceUntilIdle()
        assertEquals("fast", state.destination?.id)
        assertEquals(listOf("fast"), state.routes.map { it.candidate.id })
        assertFalse(state.isRouting)
    }

    @Test fun failedRequestDoesNotLeaveTheOldRouteOnScreen() = runTest {
        model.setOrigin(here)
        model.chooseDestination(fast); advanceUntilIdle()
        failing = true
        model.chooseDestination(slow)
        assertTrue(state.routes.isEmpty())
        advanceUntilIdle()
        assertNull(state.selectedRouteId)
        assertEquals("Route request failed", state.error)
    }

    @Test fun changingASwitchLooksUpRoutesAgain() = runTest {
        model.setOrigin(here)
        model.chooseDestination(fast); advanceUntilIdle()
        model.setPolicy(RoutePolicy(tollsAllowed = true)); advanceUntilIdle()
        model.setPolicy(RoutePolicy(tollsAllowed = true)); advanceUntilIdle()
        assertEquals(listOf(false, true), policies.map { it.tollsAllowed })
    }

    @Test fun routesWaitForAFreshPosition() = runTest {
        model.setOrigin(here)
        model.chooseDestination(fast); advanceUntilIdle()
        model.setOrigin(null)
        model.setPolicy(RoutePolicy(tollsAllowed = true)); advanceUntilIdle()
        assertTrue("old switches no longer apply", state.routes.isEmpty())
        val moved = GeoPoint(31.5, -97.0)
        model.setOrigin(moved); advanceUntilIdle()
        assertEquals(moved, state.routes.single().geometry.first())
        assertNull(state.error)
        model.setOrigin(here); advanceUntilIdle()
        assertEquals(2, policies.size)
    }

    @Test fun typingClearsOldSuggestionsWithoutAnError() = runTest {
        model.queryChanged("slo"); advanceUntilIdle()
        assertEquals(1, state.suggestions.size)
        model.queryChanged("fast")
        assertTrue(state.suggestions.isEmpty())
        advanceTimeBy(300)
        model.queryChanged("fas"); advanceUntilIdle()
        assertNull(state.error)
    }

    @Test fun lateSearchResultDoesNotReopenTheListAfterChoosing() = runTest {
        model.setOrigin(here)
        model.queryChanged("slo"); advanceTimeBy(300)
        model.chooseDestination(fast); advanceUntilIdle()
        assertTrue(state.suggestions.isEmpty())
        assertFalse(state.isSearching)
    }
}
