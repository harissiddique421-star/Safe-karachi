package pk.safekarachi.domain.util

/** Result type for repository calls that can fail in expected ways. */
sealed interface Outcome<out T> {
    data class Success<T>(val value: T) : Outcome<T>
    data class Failure(val error: AppError) : Outcome<Nothing>
}

sealed interface AppError {
    data object Network : AppError
    data object NotSignedIn : AppError
    data object PermissionDenied : AppError
    data object NotFound : AppError
    data object RateLimited : AppError
    data object BackendNotDeployed : AppError
    data class Validation(val message: String) : AppError
    data class Unexpected(val message: String) : AppError
}

inline fun <T, R> Outcome<T>.map(transform: (T) -> R): Outcome<R> = when (this) {
    is Outcome.Success -> Outcome.Success(transform(value))
    is Outcome.Failure -> this
}
