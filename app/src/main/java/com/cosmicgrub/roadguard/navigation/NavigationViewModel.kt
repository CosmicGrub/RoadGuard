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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class NavigationViewModel(private val controller: NavigationController) : ViewModel() {
    private val mutableState = MutableStateFlow(NavigationUiState())
    val state: StateFlow<NavigationUiState> = mutableState.asStateFlow()
    private var policy = RoutePolicy()
    private var searchJob: Job? = null
    private var routeJob: Job? = null
    private var awaitingOrigin = false

    /** Null while the driver's position is unknown. Routes asked for in that time are looked up once it is known. */
    fun setOrigin(origin: GeoPoint?) {
        mutableState.update { it.copy(origin = origin) }
        if (origin != null && awaitingOrigin) mutableState.value.destination?.let(::requestRoutes)
    }

    /** Routes found under the old switches may break the new ones, so they are looked up again. */
    fun setPolicy(policy: RoutePolicy) {
        if (policy == this.policy) return
        this.policy = policy
        mutableState.value.destination?.let(::requestRoutes)
    }

    fun queryChanged(query: String) {
        searchJob?.cancel()
        mutableState.update {
            it.copy(destinationQuery = query, suggestions = emptyList(), isSearching = false, error = null)
        }
        if (query.trim().length < 2) return
        searchJob = viewModelScope.launch {
            delay(250)
            mutableState.update { it.copy(isSearching = true) }
            try {
                val found = controller.search(query, mutableState.value.origin)
                mutableState.update { it.copy(suggestions = found, isSearching = false) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                mutableState.update { it.copy(isSearching = false, error = "Destination search failed") }
            }
        }
    }

    fun chooseDestination(place: PlaceSuggestion) {
        searchJob?.cancel()
        mutableState.update {
            it.copy(
                destination = place,
                destinationQuery = place.name,
                suggestions = emptyList(),
                isSearching = false
            )
        }
        requestRoutes(place)
    }

    private fun requestRoutes(place: PlaceSuggestion) {
        routeJob?.cancel()
        val origin = mutableState.value.origin
        awaitingOrigin = origin == null
        mutableState.update {
            it.copy(
                routes = emptyList(),
                selectedRouteId = null,
                isRouting = origin != null,
                error = if (origin == null) "Current location is required before routing" else null
            )
        }
        if (origin == null) return
        val requested = policy
        routeJob = viewModelScope.launch {
            try {
                val routes = controller.route(origin, place.point, requested)
                mutableState.update {
                    it.copy(
                        routes = routes,
                        selectedRouteId = RouteSelection.select(routes, null, requested)?.candidate?.id,
                        isRouting = false,
                        error = if (routes.isEmpty()) "No verified route satisfies your Route Firewall" else null
                    )
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                mutableState.update { it.copy(isRouting = false, error = "Route request failed") }
            }
        }
    }

    fun selectRoute(id: String) = mutableState.update { current ->
        if (current.routes.any { it.candidate.id == id }) current.copy(selectedRouteId = id) else current
    }
}
