package com.cosmicgrub.roadguard.map

import com.cosmicgrub.roadguard.data.GeoPoint

/** What the camera should frame. The camera moves only when [key] changes, so the driver keeps manual pans. */
sealed class CameraTarget(val key: String) {
    class Route(id: String, val bounds: GeoBounds, geometry: List<GeoPoint>) :
        CameraTarget("route:$id:${geometry.hashCode()}")
    class User(val point: GeoPoint) : CameraTarget("user")
    class Viewport(val viewport: MapViewport) : CameraTarget("viewport:$viewport")

    companion object {
        fun of(model: MapUiModel): CameraTarget {
            val selected = model.routes.firstOrNull { it.candidate.id == model.selectedRouteId }
            val bounds = selected?.let { MapCameraBounds.forPoints(it.geometry) }
            return when {
                selected != null && bounds != null -> Route(selected.candidate.id, bounds, selected.geometry)
                model.userLocation != null -> User(model.userLocation)
                else -> Viewport(model.viewport)
            }
        }
    }
}
