package pk.safekarachi.app.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LocalHospital
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import pk.safekarachi.app.PendingDeepLink
import pk.safekarachi.app.core.designsystem.LoadingState
import pk.safekarachi.app.core.navigation.AlertRoute
import pk.safekarachi.app.core.navigation.BloodRoute
import pk.safekarachi.app.core.navigation.DirectoryRoute
import pk.safekarachi.app.core.navigation.FamilyRoute
import pk.safekarachi.app.core.navigation.FirstAidRoute
import pk.safekarachi.app.core.navigation.HistoryRoute
import pk.safekarachi.app.core.navigation.HomeRoute
import pk.safekarachi.app.core.navigation.IncidentRoute
import pk.safekarachi.app.core.navigation.JourneyRoute
import pk.safekarachi.app.core.navigation.MedicalRoute
import pk.safekarachi.app.core.navigation.PrivacyRoute
import pk.safekarachi.app.core.navigation.ProfileRoute
import pk.safekarachi.app.core.navigation.SosRoute
import pk.safekarachi.app.core.notifications.DeepLinks
import pk.safekarachi.app.feature.alerts.FamilyAlertScreen
import pk.safekarachi.app.feature.auth.AuthScreen
import pk.safekarachi.app.feature.family.FamilyScreen
import pk.safekarachi.app.feature.home.HomeScreen
import pk.safekarachi.app.feature.journey.JourneyScreen
import pk.safekarachi.app.feature.medical.BloodScreen
import pk.safekarachi.app.feature.medical.DirectoryScreen
import pk.safekarachi.app.feature.medical.FirstAidScreen
import pk.safekarachi.app.feature.medical.MedicalScreen
import pk.safekarachi.app.feature.profile.HistoryScreen
import pk.safekarachi.app.feature.profile.PrivacyScreen
import pk.safekarachi.app.feature.profile.ProfileScreen
import pk.safekarachi.app.feature.sos.IncidentStatusScreen
import pk.safekarachi.app.feature.sos.SosScreen
import pk.safekarachi.domain.model.AuthState
import pk.safekarachi.domain.repository.AuthRepository
import javax.inject.Inject

@HiltViewModel
class RootViewModel @Inject constructor(auth: AuthRepository) : ViewModel() {
    val authState: StateFlow<AuthState> =
        auth.authState.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AuthState.Unknown)
}

private data class Tab(val route: Any, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab(HomeRoute, "Home", Icons.Filled.Home),
    Tab(FamilyRoute, "Family", Icons.Filled.Groups),
    Tab(JourneyRoute, "Journey", Icons.Filled.DirectionsWalk),
    Tab(MedicalRoute, "Medical", Icons.Filled.LocalHospital),
    Tab(ProfileRoute, "Profile", Icons.Filled.Person),
)

@Composable
fun SafeKarachiRoot(
    deepLinks: StateFlow<PendingDeepLink?>,
    onDeepLinkConsumed: () -> Unit,
    viewModel: RootViewModel = hiltViewModel(),
) {
    val authState by viewModel.authState.collectAsStateWithLifecycle()
    when (authState) {
        AuthState.Unknown -> LoadingState("Starting…")
        AuthState.SignedOut -> AuthScreen()
        is AuthState.SignedIn -> MainNavigation(deepLinks, onDeepLinkConsumed)
    }
}

@Composable
private fun MainNavigation(deepLinks: StateFlow<PendingDeepLink?>, onDeepLinkConsumed: () -> Unit) {
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val pending by deepLinks.collectAsStateWithLifecycle()

    LaunchedEffect(pending) {
        val link = pending ?: return@LaunchedEffect
        when (link.target) {
            DeepLinks.TARGET_ALERT -> link.incidentId?.let { nav.navigate(AlertRoute(it)) }
            DeepLinks.TARGET_MY_SOS -> nav.navigate(HomeRoute)
            DeepLinks.TARGET_JOURNEY -> nav.navigate(JourneyRoute)
            DeepLinks.TARGET_DONOR_REQUESTS -> nav.navigate(BloodRoute)
        }
        onDeepLinkConsumed()
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                tabs.forEach { tab ->
                    val selected = backStack?.destination?.hasRoute(tab.route::class) == true
                    NavigationBarItem(
                        selected = selected,
                        onClick = {
                            nav.navigate(tab.route) {
                                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(tab.icon, contentDescription = null) },
                        label = { Text(tab.label) },
                    )
                }
            }
        },
    ) { padding ->
        NavHost(nav, startDestination = HomeRoute, modifier = Modifier.padding(padding)) {
            composable<HomeRoute> {
                HomeScreen(
                    onSos = { nav.navigate(SosRoute()) },
                    onOpenIncident = { nav.navigate(IncidentRoute(it)) },
                    onOpenAlert = { nav.navigate(AlertRoute(it)) },
                    onJourney = { nav.navigate(JourneyRoute) },
                    onDirectory = { nav.navigate(DirectoryRoute) },
                    onMedical = { nav.navigate(MedicalRoute) },
                    onFamily = { nav.navigate(FamilyRoute) },
                )
            }
            composable<SosRoute> {
                SosScreen(
                    onAccepted = { id -> nav.navigate(IncidentRoute(id)) { popUpTo<HomeRoute>() } },
                    onClose = { nav.popBackStack() },
                )
            }
            composable<IncidentRoute> { entry ->
                IncidentStatusScreen(incidentId = entry.toRoute<IncidentRoute>().incidentId, onClosed = { nav.popBackStack() })
            }
            composable<AlertRoute> { entry ->
                FamilyAlertScreen(incidentId = entry.toRoute<AlertRoute>().incidentId, onBack = { nav.popBackStack() })
            }
            composable<FamilyRoute> { FamilyScreen() }
            composable<JourneyRoute> { JourneyScreen() }
            composable<MedicalRoute> {
                MedicalScreen(
                    onSos = { nav.navigate(SosRoute()) },
                    onDirectory = { nav.navigate(DirectoryRoute) },
                    onBlood = { nav.navigate(BloodRoute) },
                    onFirstAid = { nav.navigate(FirstAidRoute) },
                )
            }
            composable<DirectoryRoute> { DirectoryScreen(onBack = { nav.popBackStack() }) }
            composable<BloodRoute> { BloodScreen(onBack = { nav.popBackStack() }) }
            composable<FirstAidRoute> { FirstAidScreen(onBack = { nav.popBackStack() }) }
            composable<ProfileRoute> {
                ProfileScreen(onPrivacy = { nav.navigate(PrivacyRoute) }, onHistory = { nav.navigate(HistoryRoute) })
            }
            composable<PrivacyRoute> { PrivacyScreen(onBack = { nav.popBackStack() }) }
            composable<HistoryRoute> {
                HistoryScreen(onBack = { nav.popBackStack() }, onOpen = { nav.navigate(IncidentRoute(it)) })
            }
        }
    }
}
