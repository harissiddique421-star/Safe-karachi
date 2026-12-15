package pk.safekarachi.app.feature.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import pk.safekarachi.app.core.common.FallbackNumbers
import pk.safekarachi.app.core.common.userMessage
import pk.safekarachi.app.core.designsystem.NoticeCard
import pk.safekarachi.app.core.designsystem.PrimaryButton
import pk.safekarachi.app.core.designsystem.StatusTone
import pk.safekarachi.domain.repository.AuthRepository
import pk.safekarachi.domain.util.Outcome
import javax.inject.Inject

data class AuthUiState(
    val registering: Boolean = false,
    val busy: Boolean = false,
    val error: String? = null,
    val info: String? = null,
)

@HiltViewModel
class AuthViewModel @Inject constructor(private val auth: AuthRepository) : ViewModel() {
    private val _state = MutableStateFlow(AuthUiState())
    val state = _state.asStateFlow()

    fun toggleMode() = _state.update { it.copy(registering = !it.registering, error = null, info = null) }

    fun submit(email: String, password: String, name: String) {
        val s = _state.value
        val error = when {
            !email.contains('@') -> "Enter a valid email address."
            password.length < 8 -> "Password must be at least 8 characters."
            s.registering && name.isBlank() -> "Enter your name."
            s.registering && name.length > 80 -> "Name is too long."
            else -> null
        }
        if (error != null) { _state.update { it.copy(error = error) }; return }
        _state.update { it.copy(busy = true, error = null, info = null) }
        viewModelScope.launch {
            val result = if (s.registering) auth.register(email, password, name.trim()) else auth.signIn(email, password)
            _state.update {
                when (result) {
                    is Outcome.Success -> it.copy(busy = false)
                    is Outcome.Failure -> it.copy(busy = false, error = result.error.userMessage())
                }
            }
        }
    }

    fun resetPassword(email: String) {
        if (!email.contains('@')) { _state.update { it.copy(error = "Enter your email first.") }; return }
        viewModelScope.launch {
            auth.sendPasswordReset(email)
            // Same message either way, so the screen does not reveal which emails have accounts.
            _state.update { it.copy(info = "If an account exists for this email, a reset link has been sent.", error = null) }
        }
    }
}

@Composable
fun AuthScreen(viewModel: AuthViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("SAFE KARACHI", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
        Text("One Tap. Someone Knows. Help Starts.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        NoticeCard(
            "SAFE KARACHI alerts the people you trust. It is not a police or ambulance dispatch service. " +
                "In immediate danger, call ${FallbackNumbers.entries.joinToString { "${it.label} ${it.number}" }}.",
            StatusTone.Info,
        )
        Text(if (state.registering) "Create account" else "Sign in", style = MaterialTheme.typography.titleLarge)
        if (state.registering) {
            OutlinedTextField(name, { name = it }, label = { Text("Your name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        OutlinedTextField(
            email, { email = it }, label = { Text("Email") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
        )
        OutlinedTextField(
            password, { password = it }, label = { Text("Password") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        )
        state.error?.let { NoticeCard(it, StatusTone.Danger) }
        state.info?.let { NoticeCard(it, StatusTone.Success) }
        PrimaryButton(if (state.registering) "Create account" else "Sign in", { viewModel.submit(email, password, name) }, loading = state.busy)
        TextButton(onClick = viewModel::toggleMode) {
            Text(if (state.registering) "I already have an account" else "Create a new account")
        }
        if (!state.registering) TextButton(onClick = { viewModel.resetPassword(email) }) { Text("Forgot password?") }
        if (state.registering) {
            Text(
                "By creating an account you agree to the privacy policy. We store your name and email. " +
                    "Location is shared only when you start an SOS or journey.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
