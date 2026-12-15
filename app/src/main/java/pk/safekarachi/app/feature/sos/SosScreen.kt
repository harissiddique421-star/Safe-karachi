package pk.safekarachi.app.feature.sos

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import pk.safekarachi.app.core.common.FallbackNumbers
import pk.safekarachi.app.core.common.openDialer
import pk.safekarachi.app.core.designsystem.CallButton
import pk.safekarachi.app.core.designsystem.DangerButton
import pk.safekarachi.app.core.designsystem.NoticeCard
import pk.safekarachi.app.core.designsystem.PrimaryButton
import pk.safekarachi.app.core.designsystem.SafeColors
import pk.safekarachi.app.core.designsystem.SecondaryButton
import pk.safekarachi.app.core.designsystem.StatusTone
import pk.safekarachi.app.core.location.LocationSharingService
import pk.safekarachi.domain.model.EmergencyService
import pk.safekarachi.domain.model.SosIncidentType
import pk.safekarachi.domain.usecase.sos.SosActivationResult.NotTransmitted.Reason

internal fun SosIncidentType.label() = when (this) {
    SosIncidentType.PERSONAL_SAFETY -> "I'm in danger"
    SosIncidentType.MEDICAL -> "Medical"
    SosIncidentType.ACCIDENT -> "Accident"
    SosIncidentType.FIRE -> "Fire"
    SosIncidentType.OTHER -> "Other"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SosScreen(onAccepted: (String) -> Unit, onClose: () -> Unit, viewModel: SosViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val services by viewModel.verifiedServices.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        viewModel.refreshPermission()
    }

    LaunchedEffect(state.phase) {
        when (val phase = state.phase) {
            is SosPhase.Accepted -> {
                // The user pressed SOS and saw that location is shared until
                // they mark themselves safe. Sharing is visible and stoppable.
                if (state.hasLocationPermission) {
                    LocationSharingService.start(context, LocationSharingService.Kind.SOS, phase.incidentId)
                }
                onAccepted(phase.incidentId)
            }
            SosPhase.Cancelled -> onClose()
            else -> Unit
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        when (val phase = state.phase) {
            is SosPhase.Countdown -> {
                Text("Sending SOS in", style = MaterialTheme.typography.titleLarge)
                Text(
                    "${phase.remaining}",
                    fontSize = 96.sp, fontWeight = FontWeight.Black, color = SafeColors.SosRed,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                )
                DangerButton("CANCEL — I'm safe", viewModel::cancel)
                Text("What is happening? (optional)", style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SosIncidentType.entries.forEach { type ->
                        FilterChip(selected = state.type == type, onClick = { viewModel.selectType(type) }, label = { Text(type.label()) })
                    }
                }
                SecondaryButton("Send now", viewModel::sendNow)
                LocationPermissionNote(state.hasLocationPermission, state.locationEnabled) {
                    permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                }
                NoticeCard(
                    "Your accepted trusted contacts will be alerted. While the alert is active, your location " +
                        "is shared with them until you mark yourself safe. SAFE KARACHI does not contact police or ambulance.",
                    StatusTone.Info,
                )
            }
            SosPhase.Sending -> {
                CircularProgressIndicator()
                Text("Sending your alert…", style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                Text("Not confirmed yet. If you are in immediate danger, call now:")
                EmergencyCallButtons(services) { context.openDialer(it) }
            }
            is SosPhase.NotTransmitted -> {
                NoticeCard(
                    title = "Alert not sent",
                    text = "Emergency request could not be transmitted. Please call emergency services directly.",
                    tone = StatusTone.Danger,
                )
                Text(
                    when (phase.reason) {
                        Reason.OFFLINE -> "Your phone appears to be offline."
                        Reason.BACKEND_NOT_DEPLOYED -> "The SAFE KARACHI alert server is not deployed yet."
                        Reason.RATE_LIMITED -> "Too many alerts were sent from this account in a short time."
                        Reason.SERVER_ERROR, Reason.REJECTED -> "The server could not accept the alert."
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                EmergencyCallButtons(services) { context.openDialer(it) }
                PrimaryButton("Try sending again", viewModel::retry)
                SecondaryButton("Close", onClose)
            }
            SosPhase.AuthExpired -> {
                NoticeCard(
                    title = "Alert not sent",
                    text = "Emergency request could not be transmitted. Please call emergency services directly. " +
                        "Your sign-in has expired; sign in again to use SOS.",
                    tone = StatusTone.Danger,
                )
                EmergencyCallButtons(services) { context.openDialer(it) }
                SecondaryButton("Close", onClose)
            }
            is SosPhase.Accepted, SosPhase.Cancelled -> CircularProgressIndicator()
        }
    }
}

@Composable
fun LocationPermissionNote(hasPermission: Boolean, enabled: Boolean, onRequest: () -> Unit) {
    when {
        !hasPermission -> {
            NoticeCard(
                "Location permission is off, so your alert will be sent without your location. " +
                    "Allowing location lets your trusted contacts see where you are during this alert only.",
                StatusTone.Warning,
            )
            SecondaryButton("Allow location for this alert", onRequest)
        }
        !enabled -> NoticeCard("Location (GPS) is turned off in your phone settings. The alert will be sent without location.", StatusTone.Warning)
    }
}

/** Verified directory numbers when available, otherwise bundled numbers with an unverified label. */
@Composable
fun EmergencyCallButtons(services: List<EmergencyService>, onDial: (String) -> Unit) {
    if (services.isNotEmpty()) {
        services.take(3).forEach { CallButton(it.name, it.phone, onDial) }
    } else {
        FallbackNumbers.entries.forEach { CallButton(it.label, it.number, onDial) }
        Text(FallbackNumbers.DISCLAIMER, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
