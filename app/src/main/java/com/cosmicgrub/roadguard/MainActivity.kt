package com.cosmicgrub.roadguard

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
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
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.cosmicgrub.roadguard.data.NwsRoadEventProvider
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
    BackHandler(navigationMode) { navigationMode = false }
    val policy = RoutePolicy(
        tollsAllowed = !zeroTolls,
        avoidSevereWeather = weather,
        avoidConstruction = construction
    )
    val context = LocalContext.current
    val activity = LocalActivity.current
    var locationAccess by remember { mutableStateOf(context.locationAccess()) }
    // Android stops showing the dialog after repeated denials; only the app settings can help then.
    var locationDenied by rememberSaveable { mutableStateOf(false) }
    LifecycleResumeEffect(context) {
        locationAccess = context.locationAccess()
        onPauseOrDispose { }
    }
    val provider = remember { RoadGuardProviderFactory.here(BuildConfig.HERE_API_KEY) }
    val navViewModel: NavigationViewModel? = provider?.let {
        viewModel {
            NavigationViewModel(NavigationRuntime(
                it, BuildConfig.TOLL_VERIFICATION_ENDPOINT, policy, intelligence = listOf(NwsRoadEventProvider())
            ).controller)
        }
    }
    LaunchedEffect(navViewModel, navigationMode, policy) {
        if (navigationMode) navViewModel?.policyChanged(policy)
    }
    val navState = navViewModel?.state?.collectAsState()?.value
    val locating = navigationMode && locationAccess != LocationAccess.NONE
    val driverLocation = rememberDriverLocation(locating)
    LaunchedEffect(driverLocation, navViewModel) {
        driverLocation?.let { navViewModel?.setOrigin(it.point, it.fixElapsedMs) }
    }
    DisposableEffect(locating, navViewModel) {
        onDispose { if (locating) navViewModel?.locationPaused(SystemClock.elapsedRealtime()) }
    }

    val locationRequest = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        locationAccess = LocationPermissionGate.access(grants)
        locationDenied = locationAccess == LocationAccess.NONE &&
            activity?.shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_COARSE_LOCATION) == false
    }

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
                                Column(Modifier.padding(20.dp)) {
                                    Button(onClick = { locationRequest.launch(LocationPermissionGate.foregroundPermissions) }) {
                                        Text("Enable current location")
                                    }
                                    if (locationDenied) {
                                        Button(onClick = {
                                            context.startActivity(Intent(
                                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                                Uri.fromParts("package", context.packageName, null)
                                            ))
                                        }) { Text("Allow location in app settings") }
                                    }
                                }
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
        Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onChange)
            .minimumInteractiveComponentSize(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label)
        Switch(checked = checked, onCheckedChange = null)
    }
}
