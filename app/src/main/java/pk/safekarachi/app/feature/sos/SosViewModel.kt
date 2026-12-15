package pk.safekarachi.app.feature.sos

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import pk.safekarachi.domain.model.EmergencyService
import pk.safekarachi.domain.model.SecuritySettings
import pk.safekarachi.domain.model.SosIncidentType
import pk.safekarachi.domain.repository.AuthRepository
import pk.safekarachi.domain.repository.DirectoryRepository
import pk.safekarachi.domain.repository.LocationProvider
import pk.safekarachi.domain.repository.ProfileRepository
import pk.safekarachi.domain.repository.SosRepository
import pk.safekarachi.domain.usecase.sos.ActivateSosUseCase
import pk.safekarachi.domain.usecase.sos.CancelSosUseCase
import pk.safekarachi.domain.usecase.sos.LocationNote
import pk.safekarachi.domain.usecase.sos.SosActivationResult
import pk.safekarachi.domain.usecase.sos.SosCountdown
import pk.safekarachi.domain.util.Outcome
import javax.inject.Inject

sealed interface SosPhase {
    data class Countdown(val remaining: Int) : SosPhase
    data object Sending : SosPhase
    data class Accepted(val incidentId: String, val recipients: Int, val location: LocationNote) : SosPhase
    data class NotTransmitted(val reason: SosActivationResult.NotTransmitted.Reason, val location: LocationNote) : SosPhase
    data object AuthExpired : SosPhase
    data object Cancelled : SosPhase
}

data class SosUiState(
    val phase: SosPhase = SosPhase.Countdown(SecuritySettings.DEFAULT_COUNTDOWN_SECONDS),
    val type: SosIncidentType = SosIncidentType.PERSONAL_SAFETY,
    val hasLocationPermission: Boolean = false,
    val locationEnabled: Boolean = true,
)

@HiltViewModel
class SosViewModel @Inject constructor(
    private val activate: ActivateSosUseCase,
    private val cancelSos: CancelSosUseCase,
    private val auth: AuthRepository,
    private val profile: ProfileRepository,
    private val sos: SosRepository,
    private val location: LocationProvider,
    directory: DirectoryRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(SosUiState(hasLocationPermission = location.hasPermission(), locationEnabled = location.isLocationEnabled()))
    val state: StateFlow<SosUiState> = _state.asStateFlow()

    /** Verified directory numbers, if they load; the screen falls back to bundled numbers. */
    val verifiedServices: StateFlow<List<EmergencyService>> = directory.observeEmergencyServices()
        .map { (it as? Outcome.Success)?.value.orEmpty().filter { s -> s.showAsVerified } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private var countdownJob: Job? = null

    init { startCountdown() }

    private fun startCountdown() {
        countdownJob?.cancel()
        countdownJob = viewModelScope.launch {
            val uid = auth.currentUid()
            val seconds = uid?.let {
                withTimeoutOrNull(1_500) { profile.observeSecuritySettings(it).first().sosCountdownSeconds }
            } ?: SecuritySettings.DEFAULT_COUNTDOWN_SECONDS
            SosCountdown.ticks(seconds).collect { remaining ->
                _state.update { it.copy(phase = SosPhase.Countdown(remaining)) }
                if (remaining == 0) send()
            }
        }
    }

    fun selectType(type: SosIncidentType) = _state.update { it.copy(type = type) }

    fun sendNow() {
        if (_state.value.phase !is SosPhase.Countdown) return
        countdownJob?.cancel()
        viewModelScope.launch { send() }
    }

    fun cancel() {
        countdownJob?.cancel()
        viewModelScope.launch {
            cancelSos()
            _state.update { it.copy(phase = SosPhase.Cancelled) }
        }
    }

    fun retry() {
        viewModelScope.launch { send() }
    }

    fun refreshPermission() = _state.update {
        it.copy(hasLocationPermission = location.hasPermission(), locationEnabled = location.isLocationEnabled())
    }

    private suspend fun send() {
        _state.update { it.copy(phase = SosPhase.Sending) }
        val uid = auth.currentUid()
        val activeId = uid?.let { withTimeoutOrNull(1_500) { sos.observeActiveIncidentForOwner(it).firstOrNull() }?.incidentId }
        val phase = when (val result = activate(_state.value.type, activeIncidentId = activeId)) {
            is SosActivationResult.Accepted -> SosPhase.Accepted(result.incidentId, result.recipientsQueued, result.location)
            is SosActivationResult.AlreadyActive ->
                result.incidentId?.let { SosPhase.Accepted(it, -1, LocationNote.Unavailable) } ?: SosPhase.Sending
            is SosActivationResult.NotTransmitted -> SosPhase.NotTransmitted(result.reason, result.location)
            SosActivationResult.AuthExpired, SosActivationResult.NotSignedIn -> SosPhase.AuthExpired
        }
        _state.update { it.copy(phase = phase) }
    }
}
