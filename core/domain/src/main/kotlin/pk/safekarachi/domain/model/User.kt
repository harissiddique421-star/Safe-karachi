package pk.safekarachi.domain.model

enum class AppLanguage(val wireValue: String) {
    ENGLISH("en"), URDU("ur"), ROMAN_URDU("roman_ur");

    companion object {
        fun fromWire(value: String?): AppLanguage = entries.firstOrNull { it.wireValue == value } ?: ENGLISH
    }
}

data class UserProfile(
    val uid: String,
    val displayName: String,
    val email: String?,
    val phoneNumber: String?,
    val preferredLanguage: AppLanguage,
    val accountStatus: String,
)

data class SecuritySettings(
    val locationSharingEnabled: Boolean,
    val emergencyNotificationsEnabled: Boolean,
    val preferredAlertLanguage: AppLanguage,
    val sosCountdownSeconds: Int,
) {
    companion object {
        const val DEFAULT_COUNTDOWN_SECONDS = 5
        val COUNTDOWN_RANGE = 0..10
        val DEFAULT = SecuritySettings(
            locationSharingEnabled = false,
            emergencyNotificationsEnabled = true,
            preferredAlertLanguage = AppLanguage.ENGLISH,
            sosCountdownSeconds = DEFAULT_COUNTDOWN_SECONDS,
        )
    }
}

sealed interface AuthState {
    data object Unknown : AuthState
    data object SignedOut : AuthState
    data class SignedIn(val uid: String, val emailVerified: Boolean) : AuthState
}
