package pk.safekarachi.app.feature.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import pk.safekarachi.app.core.common.UiState
import pk.safekarachi.app.core.common.UiStateContent
import pk.safekarachi.app.core.common.userMessage
import pk.safekarachi.app.core.designsystem.NoticeCard
import pk.safekarachi.app.core.designsystem.PrimaryButton
import pk.safekarachi.app.core.designsystem.ScreenScaffold
import pk.safekarachi.app.core.designsystem.SecondaryButton
import pk.safekarachi.app.core.designsystem.SectionCard
import pk.safekarachi.app.core.designsystem.StatusTone
import pk.safekarachi.app.core.location.LocationSharingService
import pk.safekarachi.domain.model.AppLanguage
import pk.safekarachi.domain.model.UserProfile
import pk.safekarachi.domain.repository.AuthRepository
import pk.safekarachi.domain.repository.ProfileRepository
import pk.safekarachi.domain.util.Outcome
import javax.inject.Inject

@HiltViewModel
class ProfileViewModel @Inject constructor(
    private val auth: AuthRepository,
    private val profiles: ProfileRepository,
) : ViewModel() {
    private val uid = auth.currentUid().orEmpty()

    val profile: StateFlow<UiState<UserProfile>> = profiles.observeProfile(uid)
        .map { p -> if (p == null) UiState.Empty("Your profile has not been created yet.") else UiState.Success(p) }
        .catch { emit(UiState.Error("Could not load your profile.")) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState.Loading)

    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    private val _message = MutableStateFlow<Pair<String, Boolean>?>(null)
    val message = _message.asStateFlow()

    fun save(current: UserProfile, name: String, phone: String, language: AppLanguage) {
        val n = name.trim()
        if (n.isEmpty() || n.length > 80) { _message.value = "Enter a name (up to 80 characters)." to true; return }
        val p = phone.filter { it.isDigit() || it == '+' }
        if (p.isNotEmpty() && (p.length < 10 || p.length > 15)) { _message.value = "Enter a valid phone number or leave it empty." to true; return }
        _busy.value = true
        viewModelScope.launch {
            _message.value = when (val r = profiles.updateProfile(current.copy(displayName = n, phoneNumber = p.ifEmpty { null }, preferredLanguage = language))) {
                is Outcome.Success -> "Profile saved." to false
                is Outcome.Failure -> r.error.userMessage() to true
            }
            _busy.value = false
        }
    }

    fun signOut() = viewModelScope.launch { auth.signOut() }
}

private fun AppLanguage.label() = when (this) {
    AppLanguage.ENGLISH -> "English"
    AppLanguage.URDU -> "اردو"
    AppLanguage.ROMAN_URDU -> "Roman Urdu"
}

@Composable
fun ProfileScreen(onPrivacy: () -> Unit, onHistory: () -> Unit, viewModel: ProfileViewModel = hiltViewModel()) {
    val state by viewModel.profile.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var name by rememberSaveable { mutableStateOf("") }
    var phone by rememberSaveable { mutableStateOf("") }
    var language by rememberSaveable { mutableStateOf(AppLanguage.ENGLISH) }

    LaunchedEffect(state) {
        (state as? UiState.Success)?.data?.let { name = it.displayName; phone = it.phoneNumber.orEmpty(); language = it.preferredLanguage }
    }

    ScreenScaffold("Profile") {
        message?.let { (text, isError) -> NoticeCard(text, if (isError) StatusTone.Danger else StatusTone.Success) }
        UiStateContent(state) { p ->
            SectionCard("My details", subtitle = p.email) {
                OutlinedTextField(name, { name = it.take(80) }, label = { Text("Name shown to your trusted contacts") }, singleLine = true)
                OutlinedTextField(phone, { phone = it.take(16) }, label = { Text("Phone (optional)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
                Text("Alert language", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppLanguage.entries.forEach { l -> FilterChip(selected = language == l, onClick = { language = l }, label = { Text(l.label()) }) }
                }
                Text("Alerts to your contacts can be sent in English, Urdu or Roman Urdu. App screens are in English for now.", style = MaterialTheme.typography.bodySmall)
                PrimaryButton("Save", { viewModel.save(p, name, phone, language) }, loading = busy)
            }
        }
        SecondaryButton("Privacy and security", onPrivacy)
        SecondaryButton("My SOS history", onHistory)
        SecondaryButton("Sign out", {
            LocationSharingService.stop(context)
            viewModel.signOut()
        })
    }
}
