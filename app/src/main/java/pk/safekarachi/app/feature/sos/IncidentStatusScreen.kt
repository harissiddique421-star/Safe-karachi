package pk.safekarachi.app.feature.sos

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import pk.safekarachi.app.core.common.UiState
import pk.safekarachi.app.core.common.UiStateContent
import pk.safekarachi.app.core.common.openDialer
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
import pk.safekarachi.app.core.navigation.IncidentRoute
import pk.safekarachi.domain.model.DeliverySummary
import pk.safekarachi.domain.model.EmergencyService
import pk.safekarachi.domain.model.LocationFreshness
import pk.safekarachi.domain.model.LocationFreshnessPolicy
import pk.safekarachi.domain.model.SosDeliveryStatus
import pk.safekarachi.domain.model.SosIncidentStatus
import pk.safekarachi.domain.model.SosRecipient
import pk.safekarachi.domain.model.SosResponseStatus
import pk.safekarachi.domain.repository.DirectoryRepository
import pk.safekarachi.domain.usecase.sos.GetActiveSosUseCase
import pk.safekarachi.domain.usecase.sos.IncidentWithDelivery
import pk.safekarachi.domain.usecase.sos.ResolveSosUseCase
import pk.safekarachi.domain.util.Outcome
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.inject.Inject

private val timeFormat = DateTimeFormatter.ofPattern("h:mm a, d MMM").withZone(ZoneId.of("Asia/Karachi"))
fun Instant?.display(): String = this?.let { timeFormat.format(it) } ?: "—"

@HiltViewModel
class IncidentStatusViewModel @Inject constructor(
    savedState: SavedStateHandle,
    getActive: GetActiveSosUseCase,
    private val resolve: ResolveSosUseCase,
    directory: DirectoryRepository,
) : ViewModel() {
    val incidentId = savedState.toRoute<IncidentRoute>().incidentId

    val state: StateFlow<UiState<IncidentWithDelivery>> = getActive.withDelivery(incidentId)
        .map { if (it == null) UiState.Error("This alert could not be loaded.") else UiState.Success(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState.Loading)

    val services: StateFlow<List<EmergencyService>> = directory.observeEmergencyServices()
        .map { (it as? Outcome.Success)?.value.orEmpty().filter { s -> s.showAsVerified } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()

    fun resolve(onDone: () -> Unit) = viewModelScope.launch {
        when (val r = resolve(incidentId)) {
            is Outcome.Success -> onDone()
            is Outcome.Failure -> _message.value = r.error.userMessage()
        }
    }
}

@Composable
fun IncidentStatusScreen(incidentId: String, onClosed: () -> Unit, viewModel: IncidentStatusViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val services by viewModel.services.collectAsStateWithLifecycle()
    val sharing by LocationSharingService.session.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var confirmResolve by remember { mutableStateOf(false) }

    ScreenScaffold("Your alert", onBack = onClosed) {
        UiStateContent(state) { data ->
            val incident = data.incident
            val active = incident.status == SosIncidentStatus.ACTIVE
            StatusChip(
                when (incident.status) {
                    SosIncidentStatus.ACTIVE -> "Alert active since ${incident.createdAt.display()}"
                    SosIncidentStatus.RESOLVED -> "Resolved ${incident.resolvedAt.display()}"
                    SosIncidentStatus.CANCELLED -> "Cancelled ${incident.resolvedAt.display()}"
                },
                if (active) StatusTone.Danger else StatusTone.Success,
            )
            if (active) {
                NoticeCard(
                    "Your trusted contacts are being alerted. This does not mean help is on the way. " +
                        "If you are in immediate danger, call emergency services.",
                    StatusTone.Warning,
                )
                EmergencyCallButtons(services) { context.openDialer(it) }
            }
            DeliverySection(data.summary, data.recipients)

            SectionCard("Location") {
                val fix = incident.lastLocation
                when {
                    !active -> Text("Location sharing stopped when the alert closed.")
                    fix == null -> Text("No location has been shared for this alert.")
                    else -> {
                        val freshness = LocationFreshnessPolicy.evaluate(fix, Instant.now())
                        StatusChip(
                            when (freshness) {
                                LocationFreshness.FRESH -> "Updated ${fix.capturedAt.display()}"
                                LocationFreshness.AGING -> "Last update ${fix.capturedAt.display()}"
                                LocationFreshness.STALE -> "Location may be out of date (${fix.capturedAt.display()})"
                            },
                            if (freshness == LocationFreshness.STALE) StatusTone.Warning else StatusTone.Info,
                        )
                        Text("Accuracy about ${fix.accuracyMeters.toInt()} m")
                    }
                }
                if (active && sharing?.id == incident.incidentId) {
                    StatusChip("Sharing your location now", StatusTone.Info)
                    SecondaryButton("Stop sharing location", onClick = { LocationSharingService.stop(context) })
                }
            }
            message?.let { NoticeCard(it, StatusTone.Danger) }
            if (active) DangerButton("I'm safe — end alert", onClick = { confirmResolve = true })
            else PrimaryButton("Done", onClosed)
        }
    }

    if (confirmResolve) {
        AlertDialog(
            onDismissRequest = { confirmResolve = false },
            title = { Text("End this alert?") },
            text = { Text("Your contacts will be told you marked yourself safe, and location sharing stops.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmResolve = false
                    LocationSharingService.stop(context)
                    viewModel.resolve(onClosed)
                }) { Text("Yes, I'm safe") }
            },
            dismissButton = { TextButton(onClick = { confirmResolve = false }) { Text("Keep alert active") } },
        )
    }
}

@Composable
private fun DeliverySection(summary: DeliverySummary, recipients: List<SosRecipient>) {
    SectionCard("Who was alerted") {
        if (summary.noRecipients) {
            NoticeCard(
                "No trusted contacts were alerted because you have no accepted contacts. " +
                    "Call someone directly, and add contacts in the Family tab.",
                StatusTone.Danger,
            )
            return@SectionCard
        }
        Text(
            "${summary.deviceConfirmed} of ${summary.total} phones confirmed receiving it. " +
                "${summary.responding} responding.",
            style = MaterialTheme.typography.bodyLarge,
        )
        if (summary.allFailed) NoticeCard("The alert could not reach any contact. Call them directly.", StatusTone.Danger)
        recipients.forEach { r ->
            HorizontalDivider()
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(r.displayName.ifBlank { "Contact" }, style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DeliveryChip(r)
                    ResponseChip(r.responseStatus)
                }
            }
        }
        Text(
            "\"Sent\" means the notification service accepted it, not that the phone received it.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun DeliveryChip(r: SosRecipient) {
    val (text, tone) = when {
        r.responseStatus != SosResponseStatus.PENDING || r.deliveryStatus == SosDeliveryStatus.DELIVERED -> "Received" to StatusTone.Success
        r.deliveryStatus == SosDeliveryStatus.SENT -> "Sent, not confirmed" to StatusTone.Info
        r.deliveryStatus == SosDeliveryStatus.QUEUED -> "Waiting to send" to StatusTone.Neutral
        r.deliveryStatus == SosDeliveryStatus.EXPIRED -> "Expired" to StatusTone.Neutral
        else -> "Not delivered" to StatusTone.Danger
    }
    StatusChip(text, tone)
}

@Composable
fun ResponseChip(status: SosResponseStatus) {
    when (status) {
        SosResponseStatus.PENDING -> StatusChip("No response yet", StatusTone.Neutral)
        SosResponseStatus.SEEN -> StatusChip("Opened", StatusTone.Info)
        SosResponseStatus.ACKNOWLEDGED -> StatusChip("Responding", StatusTone.Success)
        SosResponseStatus.UNABLE_TO_HELP -> StatusChip("Can't help", StatusTone.Warning)
    }
}
