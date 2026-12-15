package pk.safekarachi.app.feature.medical

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import pk.safekarachi.app.core.common.FallbackNumbers
import pk.safekarachi.app.core.common.UiState
import pk.safekarachi.app.core.common.UiStateContent
import pk.safekarachi.app.core.common.openDialer
import pk.safekarachi.app.core.common.openMap
import pk.safekarachi.app.core.common.userMessage
import pk.safekarachi.app.core.designsystem.CallButton
import pk.safekarachi.app.core.designsystem.NoticeCard
import pk.safekarachi.app.core.designsystem.ScreenScaffold
import pk.safekarachi.app.core.designsystem.SectionCard
import pk.safekarachi.app.core.designsystem.StatusChip
import pk.safekarachi.app.core.designsystem.StatusTone
import pk.safekarachi.app.feature.sos.display
import pk.safekarachi.domain.model.EmergencyService
import pk.safekarachi.domain.model.FacilityType
import pk.safekarachi.domain.model.MedicalFacility
import pk.safekarachi.domain.repository.DirectoryRepository
import pk.safekarachi.domain.util.Outcome
import javax.inject.Inject

private fun <T> Outcome<List<T>>.toUi(empty: String): UiState<List<T>> = when (this) {
    is Outcome.Failure -> UiState.Error(error.userMessage())
    is Outcome.Success -> if (value.isEmpty()) UiState.Empty(empty) else UiState.Success(value)
}

@HiltViewModel
class DirectoryViewModel @Inject constructor(directory: DirectoryRepository) : ViewModel() {
    val services: StateFlow<UiState<List<EmergencyService>>> = directory.observeEmergencyServices()
        .map { it.toUi("No verified emergency numbers have been published yet. Use the built-in numbers below.") }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState.Loading)

    val facilities: StateFlow<UiState<List<MedicalFacility>>> = directory.observeFacilities()
        .map { it.toUi("No verified hospitals or clinics have been published yet.") }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState.Loading)
}

private fun FacilityType.label() = when (this) {
    FacilityType.HOSPITAL -> "Hospital"
    FacilityType.CLINIC -> "Clinic"
    FacilityType.BLOOD_BANK -> "Blood bank"
    FacilityType.PHARMACY -> "Pharmacy"
    FacilityType.TRAUMA_CENTRE -> "Trauma centre"
}

@Composable
fun DirectoryScreen(onBack: () -> Unit, viewModel: DirectoryViewModel = hiltViewModel()) {
    val services by viewModel.services.collectAsStateWithLifecycle()
    val facilities by viewModel.facilities.collectAsStateWithLifecycle()
    val context = LocalContext.current

    ScreenScaffold("Emergency directory", onBack = onBack) {
        NoticeCard("Tapping a number opens your phone dialer. Nothing is dialled until you press call.", StatusTone.Info)
        SectionCard("Emergency numbers") {
            UiStateContent(services) { list ->
                list.forEach { s ->
                    CallButton(s.name, s.phone, { context.openDialer(it) })
                    VerificationLine(s.showAsVerified, s.lastVerifiedAt?.display(), s.source)
                }
            }
        }
        SectionCard("Built-in numbers", subtitle = FallbackNumbers.DISCLAIMER) {
            FallbackNumbers.entries.forEach { CallButton(it.label, it.number, { n -> context.openDialer(n) }) }
            StatusChip("Not verified", StatusTone.Warning)
        }
        SectionCard("Hospitals and clinics", subtitle = "Listed facilities are not guaranteed to have beds, staff or specific treatment available. Call first if you can.") {
            UiStateContent(facilities) { list ->
                list.forEach { f ->
                    Text(f.name, style = MaterialTheme.typography.titleSmall)
                    Text(listOfNotNull(f.type.label(), f.area, f.address).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                    VerificationLine(f.showAsVerified, f.lastVerifiedAt?.display(), null)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        f.phone?.let { phone -> TextButton(onClick = { context.openDialer(phone) }) { Text("Call $phone") } }
                        if (f.latitude != null && f.longitude != null) {
                            TextButton(onClick = { context.openMap(f.latitude!!, f.longitude!!, f.name) }) { Text("Directions") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VerificationLine(verified: Boolean, lastVerified: String?, source: String?) {
    if (verified) {
        StatusChip("Verified $lastVerified", StatusTone.Success)
        source?.let { Text("Source: $it", style = MaterialTheme.typography.bodySmall) }
    } else {
        StatusChip("Not verified", StatusTone.Warning)
    }
}
