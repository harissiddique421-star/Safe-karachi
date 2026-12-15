package pk.safekarachi.app.feature.home

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import pk.safekarachi.app.core.common.UiState
import pk.safekarachi.app.core.common.UiStateContent
import pk.safekarachi.app.core.designsystem.NoticeCard
import pk.safekarachi.app.core.designsystem.PrimaryButton
import pk.safekarachi.app.core.designsystem.SecondaryButton
import pk.safekarachi.app.core.designsystem.SectionCard
import pk.safekarachi.app.core.designsystem.SosButton
import pk.safekarachi.app.core.designsystem.StatusChip
import pk.safekarachi.app.core.designsystem.StatusTone
import pk.safekarachi.app.core.location.LocationSharingService
import pk.safekarachi.app.core.notifications.AlertNotifier
import pk.safekarachi.app.feature.sos.display
import pk.safekarachi.domain.model.Journey
import pk.safekarachi.domain.model.PendingSosOperation
import pk.safekarachi.domain.model.SosIncident
import pk.safekarachi.domain.repository.AuthRepository
import pk.safekarachi.domain.repository.FamilyRepository
import pk.safekarachi.domain.repository.JourneyRepository
import pk.safekarachi.domain.repository.LocationProvider
import pk.safekarachi.domain.repository.NetworkMonitor
import pk.safekarachi.domain.repository.PendingSosStore
import pk.safekarachi.domain.repository.ProfileRepository
import pk.safekarachi.domain.repository.SosRepository
import javax.inject.Inject

data class HomeData(
    val name: String,
    val activeIncident: SosIncident?,
    val alertsForMe: List<SosIncident>,
    val contactCount: Int,
    val activeJourney: Journey?,
    val lastIncident: SosIncident?,
    val online: Boolean,
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    auth: AuthRepository,
    profile: ProfileRepository,
    sos: SosRepository,
    family: FamilyRepository,
    journeys: JourneyRepository,
    network: NetworkMonitor,
    private val pendingStore: PendingSosStore,
    private val location: LocationProvider,
) : ViewModel() {
    private val uid = auth.currentUid().orEmpty()

    private val sosState = combine(
        sos.observeActiveIncidentForOwner(uid).onStart { emit(null) },
        sos.observeAlertsForMe(uid).onStart { emit(emptyList()) },
        sos.observeIncidentHistory(uid).map { it.firstOrNull() }.onStart { emit(null) },
    ) { active, alerts, last -> Triple(active, alerts, last) }

    val state: StateFlow<UiState<HomeData>> = combine(
        profile.observeProfile(uid).onStart { emit(null) },
        sosState,
        family.observeMyContacts(uid).onStart { emit(emptyList()) },
        journeys.observeActiveJourney(uid).onStart { emit(null) },
        network.isOnline,
    ) { p, (active, alerts, last), contacts, journey, online ->
        UiState.Success(HomeData(p?.displayName.orEmpty(), active, alerts, contacts.size, journey, last, online)) as UiState<HomeData>
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState.Loading)

    /** A previous SOS attempt that never reached the server (crash, reboot or offline). */
    val unsentAttempt = MutableStateFlow<PendingSosOperation?>(null)
    val locationGranted = MutableStateFlow(location.hasPermission())

    fun refresh() {
        locationGranted.value = location.hasPermission()
        viewModelScope.launch { unsentAttempt.value = pendingStore.current()?.takeIf { it.incidentId == null } }
    }

    fun dismissUnsent() = viewModelScope.launch {
        unsentAttempt.value?.let { pendingStore.clear(it.clientRequestId) }
        unsentAttempt.value = null
    }
}

@Composable
fun HomeScreen(
    onSos: () -> Unit,
    onOpenIncident: (String) -> Unit,
    onOpenAlert: (String) -> Unit,
    onJourney: () -> Unit,
    onDirectory: () -> Unit,
    onMedical: () -> Unit,
    onFamily: () -> Unit,
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val unsent by viewModel.unsentAttempt.collectAsStateWithLifecycle()
    val locationGranted by viewModel.locationGranted.collectAsStateWithLifecycle()
    val sharing by LocationSharingService.session.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

    LifecycleResumeEffect(Unit) { viewModel.refresh(); onPauseOrDispose {} }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        UiStateContent(state, loadingMessage = "Loading your safety status…") { data ->
            Text(
                if (data.name.isBlank()) "Assalam-o-Alaikum" else "Assalam-o-Alaikum, ${data.name}",
                style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() },
            )
            if (!data.online) NoticeCard("You are offline. SOS cannot reach your contacts until you reconnect. You can still call emergency numbers.", StatusTone.Warning)

            data.alertsForMe.forEach { alert ->
                NoticeCard(
                    title = "${alert.ownerDisplayName.ifBlank { "A trusted contact" }} needs help",
                    text = "Active since ${alert.createdAt.display()}. Tap below to view.",
                    tone = StatusTone.Danger,
                )
                PrimaryButton("Open alert", { onOpenAlert(alert.incidentId) })
            }

            unsent?.let {
                NoticeCard(
                    title = "Your last SOS was not sent",
                    text = "An SOS started at ${it.createdAt.display()} never reached the server. If you still need help, press SOS again or call emergency services.",
                    tone = StatusTone.Danger,
                )
                SecondaryButton("Dismiss", { viewModel.dismissUnsent() })
            }

            val active = data.activeIncident
            if (active != null) {
                NoticeCard(title = "Your SOS is active", text = "Started ${active.createdAt.display()}.", tone = StatusTone.Danger)
                PrimaryButton("View alert status", { onOpenIncident(active.incidentId) })
                if (sharing == null && active.locationSharingActive) {
                    SecondaryButton("Resume sharing my location", {
                        LocationSharingService.start(context, LocationSharingService.Kind.SOS, active.incidentId)
                    }, enabled = locationGranted)
                }
            } else {
                Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                    SosButton(onPress = onSos)
                }
                Text(
                    "Alerts your accepted trusted contacts after a short countdown you can cancel.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            SectionCard("Safety status") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusChip(if (locationGranted) "Location allowed" else "Location off", if (locationGranted) StatusTone.Success else StatusTone.Warning)
                    if (sharing != null) StatusChip("Sharing location", StatusTone.Info)
                }
                StatusChip(
                    if (data.contactCount == 0) "No trusted contacts yet" else "${data.contactCount} trusted contact(s)",
                    if (data.contactCount == 0) StatusTone.Danger else StatusTone.Success,
                )
                if (data.contactCount == 0) SecondaryButton("Add trusted contacts", onFamily)
                if (!AlertNotifier.canPost(context)) {
                    NoticeCard("Notifications are off, so you will not see alerts from your family.", StatusTone.Warning)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        SecondaryButton("Turn on notifications", { notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) })
                    }
                }
            }

            SectionCard("Quick actions") {
                data.activeJourney?.let {
                    StatusChip("Journey to ${it.destinationLabel}: due ${it.expectedArrivalAt.display()}", StatusTone.Info)
                }
                SecondaryButton(if (data.activeJourney != null) "View journey" else "Start a safe journey", onJourney)
                SecondaryButton("Emergency numbers", onDirectory)
                SecondaryButton("Medical help", onMedical)
            }

            data.lastIncident?.takeIf { it.incidentId != active?.incidentId }?.let {
                SectionCard("Recent alert") {
                    Text("${it.status.name.lowercase().replaceFirstChar(Char::uppercase)} · ${it.createdAt.display()}")
                    SecondaryButton("View", { onOpenIncident(it.incidentId) })
                }
            }
        }
    }
}
