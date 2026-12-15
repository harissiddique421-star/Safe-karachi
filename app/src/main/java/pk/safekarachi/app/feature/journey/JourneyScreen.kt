package pk.safekarachi.app.feature.journey

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import pk.safekarachi.app.core.common.UiState
import pk.safekarachi.app.core.common.UiStateContent
import pk.safekarachi.app.core.common.userMessage
import pk.safekarachi.app.core.designsystem.DangerButton
import pk.safekarachi.app.core.designsystem.NoticeCard
import pk.safekarachi.app.core.designsystem.PrimaryButton
import pk.safekarachi.app.core.designsystem.ScreenScaffold
import pk.safekarachi.app.core.designsystem.SecondaryButton
import pk.safekarachi.app.core.designsystem.SectionCard
import pk.safekarachi.app.core.designsystem.StatusChip
import pk.safekarachi.app.core.designsystem.StatusTone
import pk.safekarachi.app.core.location.LocationSharingService
import pk.safekarachi.app.feature.sos.display
import pk.safekarachi.domain.model.EscalationMode
import pk.safekarachi.domain.model.Journey
import pk.safekarachi.domain.model.JourneyDraft
import pk.safekarachi.domain.model.JourneyStatus
import pk.safekarachi.domain.model.TrustedContact
import pk.safekarachi.domain.repository.AuthRepository
import pk.safekarachi.domain.repository.FamilyRepository
import pk.safekarachi.domain.repository.JourneyRepository
import pk.safekarachi.domain.repository.LocationProvider
import pk.safekarachi.domain.usecase.journey.StartJourneyUseCase
import pk.safekarachi.domain.util.AppClock
import pk.safekarachi.domain.util.Outcome
import java.time.Duration
import javax.inject.Inject

data class JourneyData(val active: Journey?, val contacts: List<TrustedContact>)

@HiltViewModel
class JourneyViewModel @Inject constructor(
    auth: AuthRepository,
    family: FamilyRepository,
    private val journeys: JourneyRepository,
    private val startJourney: StartJourneyUseCase,
    private val clock: AppClock,
    private val location: LocationProvider,
) : ViewModel() {
    private val uid = auth.currentUid().orEmpty()

    val state: StateFlow<UiState<JourneyData>> = combine(
        journeys.observeActiveJourney(uid),
        family.observeMyContacts(uid),
    ) { j, c -> UiState.Success(JourneyData(j, c)) as UiState<JourneyData> }
        .catch { emit(UiState.Error("Could not load your journey.")) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState.Loading)

    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()

    /** Set after a successful start so the screen can begin location sharing if the user chose it. */
    private val _started = MutableStateFlow<String?>(null)
    val started = _started.asStateFlow()

    fun hasLocationPermission() = location.hasPermission()

    private fun act(block: suspend () -> Outcome<*>, onSuccess: (Any?) -> Unit = {}) {
        if (_busy.value) return
        _busy.value = true; _error.value = null
        viewModelScope.launch {
            when (val r = block()) {
                is Outcome.Success -> onSuccess(r.value)
                is Outcome.Failure -> _error.value = r.error.userMessage()
            }
            _busy.value = false
        }
    }

    fun start(destination: String, minutes: Long, contactIds: List<String>, mode: EscalationMode) = act(
        { startJourney(JourneyDraft(destination, clock.now().plus(Duration.ofMinutes(minutes)), contactIds, mode)) },
    ) { _started.value = it as String }

    fun consumeStarted() { _started.value = null }
    fun arrive(id: String) = act({ journeys.confirmArrival(id) })
    fun cancel(id: String) = act({ journeys.cancel(id) })
    fun extend(id: String, minutes: Long) = act({ journeys.extend(id, minutes) })
}

private val durations = listOf(15L, 30L, 45L, 60L, 90L, 120L, 180L)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun JourneyScreen(viewModel: JourneyViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val started by viewModel.started.collectAsStateWithLifecycle()
    val sharing by LocationSharingService.session.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var destination by rememberSaveable { mutableStateOf("") }
    var minutes by rememberSaveable { mutableStateOf(30L) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var mode by rememberSaveable { mutableStateOf(EscalationMode.REMIND_ME_ONLY) }
    var shareLocation by rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}

    // Location sharing starts only after the server accepted the journey, and only if the user chose it.
    LaunchedEffect(started) {
        val id = started ?: return@LaunchedEffect
        if (shareLocation && selected.isNotEmpty() && viewModel.hasLocationPermission()) {
            LocationSharingService.start(context, LocationSharingService.Kind.JOURNEY, id)
        }
        viewModel.consumeStarted()
    }

    ScreenScaffold("Safe journey") {
        error?.let { NoticeCard(it, StatusTone.Danger) }
        UiStateContent(state) { data ->
            val active = data.active
            if (active != null && active.status.isOpen) {
                ActiveJourney(active, sharing?.id == active.journeyId, busy,
                    onArrive = { viewModel.arrive(active.journeyId); LocationSharingService.stop(context) },
                    onCancel = { viewModel.cancel(active.journeyId); LocationSharingService.stop(context) },
                    onExtend = { viewModel.extend(active.journeyId, it) },
                    onStopSharing = { LocationSharingService.stop(context) },
                )
            } else {
                NoticeCard(
                    "Tell your contacts where you are going and when you expect to arrive. If you do not check in, the app reminds you first. It never contacts police or rescue services and never reports you missing.",
                    StatusTone.Info,
                )
                OutlinedTextField(destination, { destination = it.take(120) }, label = { Text("Destination (e.g. Home, Office)") }, singleLine = true)
                SectionCard("Expected arrival in") {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        durations.forEach { m ->
                            FilterChip(selected = minutes == m, onClick = { minutes = m }, label = { Text(if (m < 60) "$m min" else "${m / 60} h${if (m % 60 != 0L) " ${m % 60} min" else ""}") })
                        }
                    }
                }
                SectionCard("Share with", subtitle = "Only accepted trusted contacts can be chosen.") {
                    if (data.contacts.isEmpty()) Text("Add trusted contacts in Family first.")
                    data.contacts.forEach { c ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(c.contactUid in selected, { on -> selected = if (on) selected + c.contactUid else selected - c.contactUid })
                            Text(c.displayName)
                        }
                    }
                }
                SectionCard("If I miss my arrival time") {
                    EscalationMode.entries.forEach { m ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(mode == m, { mode = m })
                            Text(
                                when (m) {
                                    EscalationMode.REMIND_ME_ONLY -> "Only remind me"
                                    EscalationMode.NOTIFY_CONTACTS_AFTER_GRACE -> "Remind me, then tell the chosen contacts after 15 minutes that I have not checked in"
                                },
                            )
                        }
                    }
                }
                SectionCard("Location") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(shareLocation, { shareLocation = it }, enabled = selected.isNotEmpty())
                        Text("Share my location with the chosen contacts while this journey is active")
                    }
                    if (shareLocation && !viewModel.hasLocationPermission()) {
                        NoticeCard("Location permission is needed to share your location.", StatusTone.Warning)
                        SecondaryButton("Allow location", {
                            permission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                        })
                    }
                    Text("A notification stays visible while sharing. Sharing stops when you arrive or cancel.", style = MaterialTheme.typography.bodySmall)
                }
                PrimaryButton("Start journey", {
                    viewModel.start(destination, minutes, selected.toList(), mode)
                }, enabled = destination.isNotBlank(), loading = busy)
            }
        }
    }
}

@Composable
private fun ActiveJourney(
    journey: Journey,
    sharingThis: Boolean,
    busy: Boolean,
    onArrive: () -> Unit,
    onCancel: () -> Unit,
    onExtend: (Long) -> Unit,
    onStopSharing: () -> Unit,
) {
    val overdue = journey.status == JourneyStatus.OVERDUE
    NoticeCard(
        title = "Going to ${journey.destinationLabel}",
        text = "Expected by ${journey.expectedArrivalAt.display()}. Started ${journey.startedAt.display()}.",
        tone = if (overdue) StatusTone.Warning else StatusTone.Info,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StatusChip(if (overdue) "Past arrival time" else "On the way", if (overdue) StatusTone.Warning else StatusTone.Info)
        StatusChip(if (sharingThis) "Sharing location" else "Location not shared", if (sharingThis) StatusTone.Info else StatusTone.Neutral)
    }
    if (overdue) NoticeCard("Please check in. If you are safe, press \"I have arrived\". If you need help, use SOS.", StatusTone.Warning)
    PrimaryButton("I have arrived safely", onArrive, loading = busy)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SecondaryButton("+15 min", { onExtend(15) }, modifier = Modifier.weight(1f), enabled = !busy)
        SecondaryButton("+30 min", { onExtend(30) }, modifier = Modifier.weight(1f), enabled = !busy)
    }
    if (sharingThis) SecondaryButton("Stop sharing my location", onStopSharing)
    DangerButton("Cancel journey", onCancel, enabled = !busy)
}
