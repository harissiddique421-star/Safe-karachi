package pk.safekarachi.app.feature.alerts

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import pk.safekarachi.app.core.common.UiState
import pk.safekarachi.app.core.common.UiStateContent
import pk.safekarachi.app.core.common.openDialer
import pk.safekarachi.app.core.common.openMap
import pk.safekarachi.app.core.common.userMessage
import pk.safekarachi.app.core.designsystem.CallButton
import pk.safekarachi.app.core.designsystem.DangerButton
import pk.safekarachi.app.core.designsystem.NoticeCard
import pk.safekarachi.app.core.designsystem.PrimaryButton
import pk.safekarachi.app.core.designsystem.ScreenScaffold
import pk.safekarachi.app.core.designsystem.SecondaryButton
import pk.safekarachi.app.core.designsystem.SectionCard
import pk.safekarachi.app.core.designsystem.StatusChip
import pk.safekarachi.app.core.designsystem.StatusTone
import pk.safekarachi.app.core.navigation.AlertRoute
import pk.safekarachi.app.feature.sos.ResponseChip
import pk.safekarachi.app.feature.sos.display
import pk.safekarachi.domain.model.LocationFreshness
import pk.safekarachi.domain.model.LocationFreshnessPolicy
import pk.safekarachi.domain.model.SosIncident
import pk.safekarachi.domain.model.SosIncidentStatus
import pk.safekarachi.domain.model.SosIncidentType
import pk.safekarachi.domain.model.SosRecipient
import pk.safekarachi.domain.model.SosResponseStatus
import pk.safekarachi.domain.model.UserProfile
import pk.safekarachi.domain.repository.AuthRepository
import pk.safekarachi.domain.repository.ProfileRepository
import pk.safekarachi.domain.repository.SosRepository
import pk.safekarachi.domain.usecase.sos.AcknowledgeSosUseCase
import pk.safekarachi.domain.util.Outcome
import java.time.Instant
import javax.inject.Inject

data class AlertData(val incident: SosIncident, val recipients: List<SosRecipient>, val ownerProfile: UserProfile?, val myUid: String)

@HiltViewModel
class FamilyAlertViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val sos: SosRepository,
    private val acknowledge: AcknowledgeSosUseCase,
    private val auth: AuthRepository,
    private val profiles: ProfileRepository,
) : ViewModel() {
    private val incidentId = savedState.toRoute<AlertRoute>().incidentId
    private val _ownerProfile = MutableStateFlow<UserProfile?>(null)
    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()

    val state: StateFlow<UiState<AlertData>> = combine(
        sos.observeIncident(incidentId),
        sos.observeRecipients(incidentId).onStart { emit(emptyList()) },
        _ownerProfile,
    ) { incident, recipients, owner ->
        if (incident == null) UiState.Error("This alert is no longer available to you. It may have been closed or you were removed as a contact.")
        else UiState.Success(AlertData(incident, recipients, owner, auth.currentUid().orEmpty()))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState.Loading)

    init {
        viewModelScope.launch {
            // Opening the alert records "seen"; it also confirms the device got it.
            sos.markDelivered(incidentId)
            sos.markSeen(incidentId)
        }
        viewModelScope.launch {
            val incident = (state.value as? UiState.Success)?.data?.incident
            val ownerUid = incident?.ownerUid
            if (ownerUid != null) profiles.observeProfile(ownerUid).collect { _ownerProfile.value = it }
        }
    }

    fun loadOwner(ownerUid: String) {
        if (_ownerProfile.value != null) return
        viewModelScope.launch { profiles.observeProfile(ownerUid).collect { _ownerProfile.value = it } }
    }

    fun respond(incident: SosIncident, responding: Boolean) = viewModelScope.launch {
        _message.value = when (val r = acknowledge(incident, responding)) {
            is Outcome.Success -> if (responding) "Your contact and others were told you are responding." else "Recorded that you can't help right now."
            is Outcome.Failure -> r.error.userMessage()
        }
    }
}

@Composable
fun FamilyAlertScreen(incidentId: String, onBack: () -> Unit, viewModel: FamilyAlertViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val context = LocalContext.current

    ScreenScaffold("Emergency alert", onBack = onBack) {
        UiStateContent(state) { data ->
            val incident = data.incident
            viewModel.loadOwner(incident.ownerUid)
            val name = incident.ownerDisplayName.ifBlank { "Your contact" }
            val active = incident.status == SosIncidentStatus.ACTIVE
            NoticeCard(
                title = if (active) "$name activated SOS" else "$name's alert has ended",
                text = when (incident.type) {
                    SosIncidentType.MEDICAL -> "Medical assistance requested."
                    SosIncidentType.ACCIDENT -> "Reported an accident."
                    SosIncidentType.FIRE -> "Reported a fire."
                    else -> "Personal safety alert."
                } + " Started ${incident.createdAt.display()}.",
                tone = if (active) StatusTone.Danger else StatusTone.Success,
            )
            if (active) {
                data.ownerProfile?.phoneNumber?.let { CallButton("Call $name", it, { n -> context.openDialer(n) }) }
                    ?: Text("$name has not added a phone number. Try calling them from your contacts.")
                SectionCard("Last known location") {
                    val fix = incident.lastLocation
                    if (fix == null) Text("No location was shared. Their phone may have location turned off.")
                    else {
                        val freshness = LocationFreshnessPolicy.evaluate(fix, Instant.now())
                        StatusChip("Updated ${fix.capturedAt.display()}",
                            if (freshness == LocationFreshness.STALE) StatusTone.Warning else StatusTone.Info)
                        if (freshness == LocationFreshness.STALE) Text("This location may be out of date.")
                        Text("Accuracy about ${fix.accuracyMeters.toInt()} m")
                        SecondaryButton("Open in maps", { context.openMap(fix.latitude, fix.longitude, name) })
                    }
                }
                val mine = data.recipients.firstOrNull { it.recipientUid == data.myUid }
                if (mine?.responseStatus == SosResponseStatus.ACKNOWLEDGED) StatusChip("You are responding", StatusTone.Success)
                PrimaryButton("I am responding", { viewModel.respond(incident, true) })
                DangerButton("I can't help right now", { viewModel.respond(incident, false) })
                message?.let { NoticeCard(it, StatusTone.Info) }
                NoticeCard(
                    "Responding tells others you are acting. It does not mean help has arrived. If $name is in danger, call emergency services.",
                    StatusTone.Warning,
                )
            }
            SectionCard("Other contacts") {
                val others = data.recipients.filter { it.recipientUid != data.myUid }
                if (others.isEmpty()) Text("You are the only contact alerted.")
                others.forEach {
                    Text(it.displayName.ifBlank { "Contact" })
                    ResponseChip(it.responseStatus)
                }
            }
        }
    }
}
