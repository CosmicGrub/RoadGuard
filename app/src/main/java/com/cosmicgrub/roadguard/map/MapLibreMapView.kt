package com.cosmicgrub.roadguard.map

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import com.cosmicgrub.roadguard.data.GeoPoint
import androidx.core.content.ContextCompat
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.modes.RenderMode
import com.cosmicgrub.roadguard.location.DriverLocation
import com.cosmicgrub.roadguard.location.MapLocation
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.eq
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.style.expressions.Expression.switchCase
import org.maplibre.android.style.sources.GeoJsonSource

class MapLibreMapView(
    context: Context,
    private val config: MapLibreConfig
) : FrameLayout(context), MapRenderer {
    private val mapView: MapView
    private var latest = MapUiModel()
    private var latestLocation: DriverLocation? = null
    private var framedRoute: List<GeoPoint>? = null
    private var framedDriver = false
    private var following = true
    private var restored = false
    private var destroyed = false

    init {
        // MapView refuses to start until the library has been initialised.
        MapLibre.getInstance(context.applicationContext)
        mapView = MapView(context)
        addView(mapView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        mapView.getMapAsync { map ->
            map.addOnCameraMoveStartedListener { reason ->
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) following = false
            }
            map.setStyle(Style.Builder().fromUri(config.styleUri)) { style ->
                ensureRouteLayers(style)
                val start = latest.viewport
                if (!restored) map.cameraPosition = CameraPosition.Builder()
                    .target(LatLng(start.center.latitude, start.center.longitude))
                    .zoom(start.zoom).bearing(start.bearing).tilt(start.pitch)
                    .build()
                render(latest)
                // Anything received while the style was loading could not be drawn yet.
                latestLocation?.let(::showDriverLocation)
            }
        }
    }

    override fun render(model: MapUiModel) {
        latest = model
        mapView.getMapAsync { map ->
            val style = map.style ?: return@getMapAsync
            ensureRouteLayers(style)
            val lines = RouteGeometry.lines(model.routes, model.selectedRouteId)
            style.getSourceAs<GeoJsonSource>(ROUTES_SOURCE)?.setGeoJson(RouteGeoJson.collection(lines))

            val selected = model.routes.firstOrNull { it.candidate.id == model.selectedRouteId }
            val points = selected?.geometry.orEmpty()
            val bounds = MapCameraBounds.forPoints(points)
            // Move the camera only for a new route, or to follow the driver until they move the map themselves.
            if (bounds != null) {
                if (points == framedRoute) return@getMapAsync
                framedRoute = points
                map.easeCamera(CameraUpdateFactory.newLatLngBounds(
                    LatLngBounds.Builder()
                        .include(LatLng(bounds.southWest.latitude, bounds.southWest.longitude))
                        .include(LatLng(bounds.northEast.latitude, bounds.northEast.longitude))
                        .build(),
                    96
                ))
            } else {
                framedRoute = null
                val driver = model.userLocation
                if (driver == null || !following) return@getMapAsync
                val target = LatLng(driver.latitude, driver.longitude)
                map.animateCamera(
                    if (framedDriver) CameraUpdateFactory.newLatLng(target)
                    else CameraUpdateFactory.newLatLngZoom(target, 15.0)
                )
                framedDriver = true
            }
        }
    }

    fun showDriverLocation(location: DriverLocation) {
        latestLocation = location
        mapView.getMapAsync { map ->
            val style = map.style ?: return@getMapAsync
            val component = map.locationComponent
            if (!component.isLocationComponentActivated) {
                // Approximate location is enough to draw the driver.
                val allowed = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                    .any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
                if (!allowed) return@getMapAsync
                component.activateLocationComponent(
                    LocationComponentActivationOptions.builder(context, style)
                        .useDefaultLocationEngine(false)
                        .useSpecializedLocationLayer(true)
                        .build()
                )
                component.isLocationComponentEnabled = true
            }
            component.renderMode = if (location.bearingDegrees != null) RenderMode.GPS else RenderMode.COMPASS
            component.forceLocationUpdate(MapLocation.android(location))
        }
    }

    fun nativeView(): View = this

    private fun ensureRouteLayers(style: Style) {
        if (style.getSource(ROUTES_SOURCE) == null) style.addSource(GeoJsonSource(ROUTES_SOURCE))
        if (style.getLayer(ROUTES_LAYER) == null) {
            style.addLayer(LineLayer(ROUTES_LAYER, ROUTES_SOURCE).withProperties(
                lineColor(switchCase(eq(get("selected"), literal(true)), literal(Color.rgb(30, 100, 230)), literal(Color.rgb(120, 120, 120)))),
                lineWidth(switchCase(eq(get("selected"), literal(true)), literal(7f), literal(4f)))
            ))
        }
    }

    fun onCreate(savedState: Bundle?) {
        restored = savedState != null
        mapView.onCreate(savedState)
    }

    fun onSaveInstanceState(outState: Bundle) = mapView.onSaveInstanceState(outState)
    fun onStart() = mapView.onStart()
    fun onResume() = mapView.onResume()
    fun onPause() = mapView.onPause()
    fun onStop() = mapView.onStop()
    fun onLowMemory() = mapView.onLowMemory()

    fun onDestroy() {
        if (destroyed) return
        destroyed = true
        mapView.onDestroy()
    }

    companion object {
        private const val ROUTES_SOURCE = "roadguard-routes"
        private const val ROUTES_LAYER = "roadguard-route-lines"
    }
}
