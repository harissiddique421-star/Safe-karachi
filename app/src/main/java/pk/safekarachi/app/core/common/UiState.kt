package pk.safekarachi.app.core.common

import androidx.compose.runtime.Composable
import pk.safekarachi.app.core.designsystem.EmptyState
import pk.safekarachi.app.core.designsystem.ErrorState
import pk.safekarachi.app.core.designsystem.LoadingState
import pk.safekarachi.domain.util.AppError

/** Every screen section renders one of these four states. */
sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Empty(val message: String) : UiState<Nothing>
    data class Error(val message: String) : UiState<Nothing>
}

@Composable
fun <T> UiStateContent(
    state: UiState<T>,
    onRetry: (() -> Unit)? = null,
    loadingMessage: String = "Loading…",
    content: @Composable (T) -> Unit,
) {
    when (state) {
        UiState.Loading -> LoadingState(loadingMessage)
        is UiState.Empty -> EmptyState(state.message)
        is UiState.Error -> ErrorState(state.message, onRetry)
        is UiState.Success -> content(state.data)
    }
}

fun AppError.userMessage(): String = when (this) {
    AppError.Network -> "No internet connection. Check your connection and try again."
    AppError.NotSignedIn -> "Please sign in again."
    AppError.PermissionDenied -> "You don't have access to this."
    AppError.NotFound -> "This item no longer exists."
    AppError.RateLimited -> "Too many attempts. Please wait a little and try again."
    AppError.BackendNotDeployed -> "This feature's server is not deployed yet."
    is AppError.Validation -> message
    is AppError.Unexpected -> "Something went wrong. Please try again."
}
