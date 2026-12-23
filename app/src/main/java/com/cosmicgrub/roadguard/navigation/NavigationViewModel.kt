package com.cosmicgrub.roadguard.navigation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.cosmicgrub.roadguard.data.GeoPoint
import com.cosmicgrub.roadguard.domain.RoutePolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class NavigationViewModel(private val controller: NavigationController) : ViewModel() {
    private val mutableState = MutableStateFlow(NavigationUiState())
    val state: StateFlow<NavigationUiState> = mutableState.asStateFlow()
    private var searchJob: Job? = null
    private var routeJob: Job? = null

    private var originFixedAtMs = Long.MIN_VALUE
    private var locationPausedAtMs: Long? = null
    private var routeOnNextFix = false

    /** [fixedAtMs] is when the position was measured, on the same clock as [locationPaused]. */
    fun setOrigin(origin: GeoPoint, fixedAtMs: Long) {
        originFixedAtMs = fixedAtMs
        mutableState.value = mutableState.value.copy(origin = origin)
        if (routeOnNextFix && !originOutdated()) mutableState.value.destination?.let(::requestRoutes)
    }

    /** Position updates stopped: the car may move on unseen, so routing then waits for a fix taken after [atMs]. */
    fun locationPaused(atMs: Long) {
        locationPausedAtMs = atMs
    }

    private fun originOutdated(): Boolean = locationPausedAtMs?.let { originFixedAtMs <= it } ?: false

    /** Applies the driver's Route Firewall; routes accepted under the previous policy are discarded. */
    fun policyChanged(policy: RoutePolicy) {
        if (policy == controller.policy) return
        controller.policy = policy
        mutableState.value.destination?.let(::requestRoutes)
    }

    fun queryChanged(query: String) {
        searchJob?.cancel()
        mutableState.value = mutableState.value.copy(
            destinationQuery = query, suggestions = emptyList(), isSearching = false, error = null
        )
        if (query.trim().length < 2) return
        searchJob = viewModelScope.launch {
            delay(250)
            mutableState.value = mutableState.value.copy(isSearching = true)
            try {
                val suggestions = controller.search(query, mutableState.value.origin)
                mutableState.value = mutableState.value.copy(suggestions = suggestions, isSearching = false)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                mutableState.value = mutableState.value.copy(isSearching = false, error = "Destination search failed")
            }
        }
    }

    fun chooseDestination(place: PlaceSuggestion) {
        searchJob?.cancel()
        mutableState.value = mutableState.value.copy(
            destination = place,
            destinationQuery = place.name,
            suggestions = emptyList(),
            isSearching = false
        )
        requestRoutes(place)
    }

    private fun requestRoutes(place: PlaceSuggestion) {
        routeJob?.cancel()
        val origin = mutableState.value.origin
        routeOnNextFix = origin != null && originOutdated()
        mutableState.value = mutableState.value.copy(
            routes = emptyList(),
            selectedRouteId = null,
            isRouting = origin != null,
            error = when {
                origin == null -> "Current location is required before routing"
                routeOnNextFix -> "Waiting for your current location"
                else -> null
            }
        )
        if (origin == null || routeOnNextFix) return
        routeJob = viewModelScope.launch {
            try {
                val routes = controller.route(origin, place.point)
                mutableState.value = mutableState.value.copy(
                    routes = routes,
                    selectedRouteId = RouteSelection.select(routes, null, controller.policy)?.candidate?.id,
                    isRouting = false,
                    error = if (routes.isEmpty()) "No verified route satisfies your Route Firewall" else null
                )
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                mutableState.value = mutableState.value.copy(isRouting = false, error = "Route request failed")
            }
        }
    }

    fun selectRoute(id: String) {
        if (mutableState.value.routes.any { it.candidate.id == id }) {
            mutableState.value = mutableState.value.copy(selectedRouteId = id)
        }
    }
}
