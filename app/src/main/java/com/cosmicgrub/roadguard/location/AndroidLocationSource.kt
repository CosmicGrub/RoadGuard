package com.cosmicgrub.roadguard.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.cosmicgrub.roadguard.data.GeoPoint
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow

class AndroidLocationSource(private val context: Context) : LocationSource, LocationListener {
    private val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val updates = MutableSharedFlow<DriverLocation>(replay = 1, extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val filter = FixFilter()
    override val locations: Flow<DriverLocation> = updates

    override suspend fun start() {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) return
        // GPS can stay enabled without ever producing a fix, so network positioning runs alongside it.
        val providers = listOfNotNull(
            LocationManager.GPS_PROVIDER.takeIf { fine },
            LocationManager.NETWORK_PROVIDER
        ).filter { it in manager.allProviders }
        providers.mapNotNull { manager.getLastKnownLocation(it) }
            .filter { FixFilter.isFresh((SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos) / 1_000_000) }
            .sortedByDescending { it.provider == LocationManager.GPS_PROVIDER } // so the filter can judge the network fix
            .forEach(::publish)
        // No minimum distance: a parked car must keep reporting, or GPS would look silent and its position out of date.
        providers.forEach { manager.requestLocationUpdates(it, 1_000L, 0f, this, context.mainLooper) }
    }

    override suspend fun stop() = manager.removeUpdates(this)
    override fun onLocationChanged(location: Location) = publish(location)
    @Deprecated("Deprecated by Android")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    override fun onProviderEnabled(provider: String) = Unit
    override fun onProviderDisabled(provider: String) = Unit

    private fun publish(location: Location) {
        val fromGps = location.provider == LocationManager.GPS_PROVIDER
        val accuracy = location.accuracy.takeIf { location.hasAccuracy() }
        if (!filter.accept(fromGps, location.elapsedRealtimeNanos / 1_000_000, accuracy)) return
        updates.tryEmit(DriverLocation(
            GeoPoint(location.latitude, location.longitude),
            location.accuracy,
            location.bearing.takeIf { location.hasBearing() },
            location.speed.takeIf { location.hasSpeed() },
            location.time,
            location.elapsedRealtimeNanos / 1_000_000
        ))
    }
}
