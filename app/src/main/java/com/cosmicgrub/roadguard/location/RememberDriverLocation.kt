package com.cosmicgrub.roadguard.location

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.collectLatest

/** Follows the driver while [enabled] and on screen. In the background it stops, to save battery. */
@Composable
fun rememberDriverLocation(enabled: Boolean): DriverLocation? {
    val context = LocalContext.current
    val source = remember { AndroidLocationSource(context.applicationContext) }
    val lifecycleOwner = LocalLifecycleOwner.current
    var location by remember { mutableStateOf<DriverLocation?>(null) }

    LaunchedEffect(source, lifecycleOwner, enabled) {
        if (!enabled) {
            location = null
            return@LaunchedEffect
        }
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try {
                source.start()
                source.locations.collectLatest { location = it }
            } finally {
                source.stop()
            }
        }
    }
    return location
}
