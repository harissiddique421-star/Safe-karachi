package pk.safekarachi.app.feature.profile

import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
import pk.safekarachi.app.core.designsystem.ScreenScaffold
import pk.safekarachi.app.core.designsystem.SecondaryButton
import pk.safekarachi.app.core.designsystem.SectionCard
import pk.safekarachi.app.core.designsystem.StatusTone
import pk.safekarachi.app.core.location.LocationSharingService
import pk.safekarachi.domain.model.SecuritySettings
import pk.safekarachi.domain.model.UserProfile
import pk.safekarachi.domain.repository.AuthRepository
import pk.safekarachi.domain.repository.ProfileRepository
import pk.safekarachi.domain.util.Outcome
import javax.inject.Inject

data class PrivacyData(val settings: SecuritySettings, val profile: UserProfile?)

@HiltViewModel
class PrivacyViewModel @Inject constructor(
    private val auth: AuthRepository,
    private val profiles: ProfileRepository,
) : ViewModel() {
    private val uid = auth.currentUid().orEmpty()

    val state: StateFlow<UiState<PrivacyData>> = combine(
        profiles.observeSecuritySettings(uid), profiles.observeProfile(uid),
    ) { s, p -> UiState.Success(PrivacyData(s, p)) as UiState<PrivacyData> }
        .catch { emit(UiState.Error("Could not load your settings.")) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState.Loading)

    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    private val _message = MutableStateFlow<Pair<String, Boolean>?>(null)
    val message = _message.asStateFlow()
    private val _export = MutableStateFlow<String?>(null)
    val export = _export.asStateFlow()

    private fun act(success: String?, block: suspend () -> Outcome<*>) {
        if (_busy.value) return
        _busy.value = true; _message.value = null
        viewModelScope.launch {
            when (val r = block()) {
                is Outcome.Success -> success?.let { _message.value = it to false }
                is Outcome.Failure -> _message.value = r.error.userMessage() to true
            }
            _busy.value = false
        }
    }

    fun update(settings: SecuritySettings) = act(null) { profiles.updateSecuritySettings(uid, settings) }

    fun exportData() = act("Your data export is ready. Share or save it from the button below.") {
        val r = profiles.requestDataExport()
        if (r is Outcome.Success) _export.value = r.value
        r
    }

    /**
     * Deletion needs a fresh sign-in (the server rejects tokens older than
     * five minutes), so the password is checked again first.
     */
    fun deleteAccount(email: String, password: String) = act(null) {
        when (val signIn = auth.signIn(email, password)) {
            is Outcome.Failure -> signIn
            is Outcome.Success -> profiles.requestAccountDeletion()
        }
    }
}

@Composable
fun PrivacyScreen(onBack: () -> Unit, viewModel: PrivacyViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val export by viewModel.export.collectAsStateWithLifecycle()
    val sharing by LocationSharingService.session.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showDelete by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }

    ScreenScaffold("Privacy and security", onBack = onBack) {
        message?.let { (text, isError) -> NoticeCard(text, if (isError) StatusTone.Danger else StatusTone.Success) }
        UiStateContent(state) { data ->
            val s = data.settings
            SectionCard("SOS countdown", subtitle = "Time to cancel an accidental SOS before it is sent.") {
                var seconds by remember(s.sosCountdownSeconds) { mutableStateOf(s.sosCountdownSeconds.toFloat()) }
                Text("${seconds.toInt()} seconds${if (seconds.toInt() == 0) " (sends immediately)" else ""}")
                Slider(
                    value = seconds,
                    onValueChange = { seconds = it },
                    onValueChangeFinished = { viewModel.update(s.copy(sosCountdownSeconds = seconds.toInt())) },
                    valueRange = SecuritySettings.COUNTDOWN_RANGE.first.toFloat()..SecuritySettings.COUNTDOWN_RANGE.last.toFloat(),
                    steps = SecuritySettings.COUNTDOWN_RANGE.last - SecuritySettings.COUNTDOWN_RANGE.first - 1,
                )
            }
            SectionCard("Alerts") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(s.emergencyNotificationsEnabled, { viewModel.update(s.copy(emergencyNotificationsEnabled = it)) })
                    Text("  Receive SOS alerts from people I protect")
                }
                Text("Alert previews on the lock screen never show names, messages or locations.", style = MaterialTheme.typography.bodySmall)
            }
            SectionCard("Location", subtitle = "Your location is shared only during an active SOS, or a journey you chose to share, and only with the contacts involved. It is never public.") {
                if (sharing != null) {
                    NoticeCard("Your location is being shared right now.", StatusTone.Info)
                    DangerButton("Stop sharing my location now", { LocationSharingService.stop(context) })
                } else {
                    Text("Not sharing your location.")
                }
                Text("Stored location points are deleted automatically within 31 days. Closed SOS records are deleted after 90 days.", style = MaterialTheme.typography.bodySmall)
            }
            SectionCard("My data") {
                SecondaryButton("Download a copy of my data", viewModel::exportData, enabled = !busy)
                export?.let { json ->
                    SecondaryButton("Share or save export", {
                        context.startActivity(Intent.createChooser(
                            Intent(Intent.ACTION_SEND).setType("application/json").putExtra(Intent.EXTRA_TEXT, json), "Save export",
                        ))
                    })
                }
                DangerButton("Delete my account", { showDelete = true }, enabled = !busy)
            }
            if (showDelete) {
                AlertDialog(
                    onDismissRequest = { showDelete = false; password = "" },
                    title = { Text("Delete your account?") },
                    text = {
                        Column {
                            Text("This deletes your profile, trusted contacts, journeys, donor profile and SOS history. It cannot be undone. Records under a legal hold are kept until the hold ends.")
                            OutlinedTextField(password, { password = it }, label = { Text("Enter your password to confirm") },
                                visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier)
                        }
                    },
                    confirmButton = {
                        TextButton(enabled = password.isNotEmpty() && data.profile?.email != null, onClick = {
                            viewModel.deleteAccount(data.profile?.email.orEmpty(), password)
                            LocationSharingService.stop(context)
                            showDelete = false; password = ""
                        }) { Text("Delete permanently") }
                    },
                    dismissButton = { TextButton(onClick = { showDelete = false; password = "" }) { Text("Keep account") } },
                )
            }
        }
    }
}
