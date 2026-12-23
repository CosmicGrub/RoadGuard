package com.cosmicgrub.roadguard

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.cosmicgrub.roadguard.data.RoadGuardProviderFactory
import com.cosmicgrub.roadguard.domain.RoutePolicy
import com.cosmicgrub.roadguard.location.LocationAccess
import com.cosmicgrub.roadguard.location.LocationPermissionGate
import com.cosmicgrub.roadguard.location.locationAccess
import com.cosmicgrub.roadguard.location.rememberDriverLocation
import com.cosmicgrub.roadguard.map.RoadGuardMap
import com.cosmicgrub.roadguard.navigation.NavigationRuntime
import com.cosmicgrub.roadguard.navigation.NavigationScreen
import com.cosmicgrub.roadguard.navigation.NavigationViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { RoadGuardHome() } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RoadGuardHome() {
    var zeroTolls by rememberSaveable { mutableStateOf(true) }
    var weather by rememberSaveable { mutableStateOf(true) }
    var construction by rememberSaveable { mutableStateOf(true) }
    var navigationMode by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    var locationAccess by remember { mutableStateOf(context.locationAccess()) }
    val provider = remember { RoadGuardProviderFactory.here(BuildConfig.HERE_API_KEY) }
    // The gateway credential is provisioned at runtime, never in BuildConfig or APK resources.
    val gatewayTokenProvider: suspend () -> String? = {
        null // Await authenticated identity provider; never trust an unprovisioned local token
    }
    val navViewModel: NavigationViewModel? = provider?.let {
        viewModel(factory = viewModelFactory {
            initializer {
                NavigationViewModel(
                    NavigationRuntime(it, BuildConfig.TOLL_VERIFICATION_ENDPOINT, gatewayTokenProvider).controller
                )
            }
        })
    }
    val policy = RoutePolicy(
        tollsAllowed = !zeroTolls,
        avoidSevereWeather = weather,
        avoidConstruction = construction
    )
    LaunchedEffect(policy, navViewModel) { navViewModel?.setPolicy(policy) }
    val navState = navViewModel?.state?.collectAsState()?.value
    val driverLocation = rememberDriverLocation(navigationMode && locationAccess != LocationAccess.NONE)
    LaunchedEffect(driverLocation, navViewModel) {
        navViewModel?.setOrigin(driverLocation?.point)
    }

    var refusedBefore by rememberSaveable { mutableStateOf(false) }
    var permissionBlocked by rememberSaveable { mutableStateOf(false) }
    val locationRequest = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        locationAccess = LocationPermissionGate.access(grants)
        // Android stops showing its prompt after repeated refusals; only the settings page works then.
        // Dismissing the first prompt looks the same, so ask once more before saying so.
        val refused = locationAccess == LocationAccess.NONE
        permissionBlocked = refused && refusedBefore && (context as? Activity)?.let {
            !ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.ACCESS_COARSE_LOCATION)
        } == true
        refusedBefore = refused
    }
    // Permission may have been changed in settings while the app was in the background.
    LifecycleResumeEffect(context) {
        locationAccess = context.locationAccess()
        onPauseOrDispose { }
    }
    BackHandler(enabled = navigationMode) { navigationMode = false }

    Scaffold(topBar = { TopAppBar(title = { Text("RoadGuard") }) }) { padding ->
        Box(Modifier.padding(padding)) {
            if (navigationMode) {
                if (navViewModel == null || navState == null) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Live navigation provider is not configured.")
                        Text("Set HERE_API_KEY in local.properties or the build environment.")
                    }
                } else NavigationScreen(
                    state = navState,
                    onQueryChange = navViewModel::queryChanged,
                    onDestination = navViewModel::chooseDestination,
                    onRouteSelected = navViewModel::selectRoute,
                    mapContent = {
                        Box(Modifier.fillMaxSize()) {
                            RoadGuardMap(
                                state = navState,
                                driverLocation = driverLocation,
                                modifier = Modifier.fillMaxSize()
                            )
                            if (locationAccess == LocationAccess.NONE) {
                                Button(
                                    onClick = {
                                        if (permissionBlocked) context.startActivity(
                                            Intent(
                                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                                Uri.fromParts("package", context.packageName, null)
                                            )
                                        ) else locationRequest.launch(LocationPermissionGate.foregroundPermissions)
                                    },
                                    modifier = Modifier.padding(20.dp)
                                ) { Text(if (permissionBlocked) "Allow location in settings" else "Enable current location") }
                            }
                        }
                    }
                )
            } else {
                Column(
                    Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text("Route Firewall", style = MaterialTheme.typography.headlineMedium)
                    Text("Hard constraints are enforced before a route can be recommended.")
                    FirewallSwitch("Tolls blocked", zeroTolls) { zeroTolls = it }
                    FirewallSwitch("Avoid severe weather", weather) { weather = it }
                    FirewallSwitch("Avoid construction", construction) { construction = it }
                    HorizontalDivider()
                    Button(onClick = { navigationMode = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("Choose destination")
                    }
                }
            }
        }
    }
}

@Composable
private fun FirewallSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        // One control for screen readers, and the whole row can be tapped.
        Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label)
        Switch(checked = checked, onCheckedChange = null)
    }
}
