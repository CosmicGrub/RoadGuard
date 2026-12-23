package com.cosmicgrub.roadguard.map

import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.modes.RenderMode
import com.cosmicgrub.roadguard.location.DriverLocation
import com.cosmicgrub.roadguard.location.MapLocation
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.expressions.Expression.color
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.eq
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.style.expressions.Expression.switchCase
import org.maplibre.android.style.sources.GeoJsonSource

class MapLibreMapView(
    context: Context,
    private val config: MapLibreConfig,
    savedInstanceState: Bundle? = null
) : FrameLayout(context), MapRenderer {
    private val mapView: MapView
    private var latest = MapUiModel()
    private var latestLocation: DriverLocation? = null
    private var cameraKey: String? = savedInstanceState?.getString(CAMERA_KEY)
    private var started = false
    private var resumed = false
    private var destroyed = false

    init {
        MapLibre.getInstance(context) // MapView's constructor throws unless the SDK is initialized.
        mapView = MapView(context)
        mapView.onCreate(savedInstanceState)
        addView(mapView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        mapView.getMapAsync { map ->
            map.setStyle(Style.Builder().fromUri(config.styleUri)) { style ->
                ensureRouteLayers(style)
                render(latest)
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

            val target = CameraTarget.of(model)
            if (target.key == cameraKey) return@getMapAsync
            cameraKey = target.key
            when (target) {
                is CameraTarget.Route -> map.easeCamera(CameraUpdateFactory.newLatLngBounds(
                    LatLngBounds.from(
                        target.bounds.northEast.latitude, target.bounds.northEast.longitude,
                        target.bounds.southWest.latitude, target.bounds.southWest.longitude
                    ),
                    96
                ))
                is CameraTarget.User -> map.animateCamera(
                    CameraUpdateFactory.newLatLngZoom(LatLng(target.point.latitude, target.point.longitude), 15.0)
                )
                is CameraTarget.Viewport -> map.moveCamera(CameraUpdateFactory.newCameraPosition(
                    CameraPosition.Builder()
                        .target(LatLng(target.viewport.center.latitude, target.viewport.center.longitude))
                        .zoom(target.viewport.zoom)
                        .bearing(target.viewport.bearing)
                        .tilt(target.viewport.pitch)
                        .build()
                ))
            }
        }
    }

    fun showDriverLocation(location: DriverLocation) {
        latestLocation = location // Replayed once the style has loaded.
        mapView.getMapAsync { map ->
            val style = map.style ?: return@getMapAsync
            val component = map.locationComponent
            if (!component.isLocationComponentActivated) {
                component.activateLocationComponent(
                    LocationComponentActivationOptions.builder(context, style)
                        .useDefaultLocationEngine(false)
                        .useSpecializedLocationLayer(true)
                        .build()
                )
                component.isLocationComponentEnabled = true
                component.renderMode = RenderMode.GPS
            }
            component.forceLocationUpdate(MapLocation.android(location))
        }
    }

    fun nativeView(): View = this

    private fun ensureRouteLayers(style: Style) {
        if (style.getSource(ROUTES_SOURCE) == null) style.addSource(GeoJsonSource(ROUTES_SOURCE))
        if (style.getLayer(ROUTES_LAYER) == null) {
            style.addLayer(LineLayer(ROUTES_LAYER, ROUTES_SOURCE).withProperties(
                lineColor(switchCase(eq(get("selected"), literal(true)), color(Color.rgb(30, 100, 230)), color(Color.rgb(120, 120, 120)))),
                lineWidth(switchCase(eq(get("selected"), literal(true)), literal(7f), literal(4f)))
            ))
        }
    }

    fun onStart() { if (!started && !destroyed) { started = true; mapView.onStart() } }
    fun onResume() { if (!resumed && !destroyed) { resumed = true; mapView.onResume() } }
    fun onPause() { if (resumed) { resumed = false; mapView.onPause() } }
    fun onStop() { if (started) { started = false; mapView.onStop() } }
    fun onLowMemory() = mapView.onLowMemory()

    fun onSaveInstanceState(outState: Bundle) {
        if (destroyed) return
        mapView.onSaveInstanceState(outState)
        outState.putString(CAMERA_KEY, cameraKey)
    }

    /** Leaving the screen disposes the view while the activity is still resumed, so wind down in order. */
    fun onDestroy() {
        if (destroyed) return
        onPause()
        onStop()
        destroyed = true
        mapView.onDestroy()
    }

    companion object {
        private const val CAMERA_KEY = "roadguard-camera-key"
        private const val ROUTES_SOURCE = "roadguard-routes"
        private const val ROUTES_LAYER = "roadguard-route-lines"
    }
}
