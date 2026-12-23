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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow

class AndroidLocationSource(private val context: Context) : LocationSource, LocationListener {
    private val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val updates = MutableSharedFlow<DriverLocation>(
        replay = 1,
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    private var latest: DriverLocation? = null
    override val locations: Flow<DriverLocation> = updates

    override suspend fun start() {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) return
        // Listen to both: indoors GPS can be switched on and still never deliver a fix. A provider that is
        // off now starts delivering when the driver turns it on.
        val providers = listOfNotNull(
            LocationManager.GPS_PROVIDER.takeIf { fine },
            LocationManager.NETWORK_PROVIDER
        ).filter { it in manager.allProviders }
        val now = SystemClock.elapsedRealtime()
        for (provider in providers) {
            manager.getLastKnownLocation(provider)?.let(::driverLocation)
                ?.takeIf { LocationQuality.isUsableCached(it, now) }
                ?.let(::publish)
            // No minimum distance: a parked car must keep its GPS fix instead of drifting to a coarse one.
            manager.requestLocationUpdates(provider, 1_000L, 0f, this, context.mainLooper)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override suspend fun stop() {
        manager.removeUpdates(this)
        // The driver may be somewhere else by the next start.
        latest = null
        updates.resetReplayCache()
    }

    override fun onLocationChanged(location: Location) = publish(driverLocation(location))
    @Deprecated("Deprecated by Android")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    override fun onProviderEnabled(provider: String) = Unit
    override fun onProviderDisabled(provider: String) = Unit

    private fun publish(location: DriverLocation) {
        if (!LocationQuality.prefer(latest, location)) return
        latest = location
        updates.tryEmit(location)
    }

    private fun driverLocation(location: Location) = DriverLocation(
        GeoPoint(location.latitude, location.longitude),
        location.accuracy,
        location.bearing.takeIf { location.hasBearing() },
        location.speed.takeIf { location.hasSpeed() },
        location.time,
        location.elapsedRealtimeNanos / 1_000_000
    )
}
