package pk.safekarachi.app.feature.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import pk.safekarachi.app.core.common.UiState
import pk.safekarachi.app.core.common.UiStateContent
import pk.safekarachi.app.core.designsystem.ScreenScaffold
import pk.safekarachi.app.core.designsystem.SectionCard
import pk.safekarachi.app.core.designsystem.StatusChip
import pk.safekarachi.app.core.designsystem.StatusTone
import pk.safekarachi.app.feature.sos.display
import pk.safekarachi.app.feature.sos.label
import pk.safekarachi.domain.model.SosIncident
import pk.safekarachi.domain.model.SosIncidentStatus
import pk.safekarachi.domain.repository.AuthRepository
import pk.safekarachi.domain.repository.SosRepository
import javax.inject.Inject

@HiltViewModel
class HistoryViewModel @Inject constructor(auth: AuthRepository, sos: SosRepository) : ViewModel() {
    val state: StateFlow<UiState<List<SosIncident>>> = sos.observeIncidentHistory(auth.currentUid().orEmpty())
        .map { if (it.isEmpty()) UiState.Empty("You have not sent any SOS alerts.") else UiState.Success(it) }
        .catch { emit(UiState.Error("Could not load your history.")) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState.Loading)
}

@Composable
fun HistoryScreen(onBack: () -> Unit, onOpen: (String) -> Unit, viewModel: HistoryViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ScreenScaffold("My SOS history", onBack = onBack) {
        Text("Closed alerts are deleted automatically after 90 days.", style = MaterialTheme.typography.bodySmall)
        UiStateContent(state) { list ->
            list.forEach { i ->
                SectionCard(i.type.label(), subtitle = "Started ${i.createdAt.display()}") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        when (i.status) {
                            SosIncidentStatus.ACTIVE -> StatusChip("Active", StatusTone.Danger)
                            SosIncidentStatus.RESOLVED -> StatusChip("Resolved ${i.resolvedAt.display()}", StatusTone.Success)
                            SosIncidentStatus.CANCELLED -> StatusChip("Cancelled", StatusTone.Neutral)
                        }
                    }
                    TextButton(onClick = { onOpen(i.incidentId) }) { Text("View delivery details") }
                }
            }
        }
    }
}
