package pk.safekarachi.app.data.firebase

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.auth.UserProfileChangeRequest
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.google.firebase.functions.FirebaseFunctions
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import pk.safekarachi.app.core.database.PendingSosDao
import pk.safekarachi.domain.model.AppLanguage
import pk.safekarachi.domain.model.AuthState
import pk.safekarachi.domain.model.SecuritySettings
import pk.safekarachi.domain.model.UserProfile
import pk.safekarachi.domain.repository.AuthRepository
import pk.safekarachi.domain.repository.ProfileRepository
import pk.safekarachi.domain.util.AppError
import pk.safekarachi.domain.util.Outcome
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FirebaseAuthRepository @Inject constructor(
    private val auth: FirebaseAuth,
    private val db: FirebaseFirestore,
    private val tokens: FcmTokenRegistrar,
    private val pendingSos: PendingSosDao,
) : AuthRepository {

    override val authState: Flow<AuthState> = callbackFlow {
        val listener = FirebaseAuth.AuthStateListener { a ->
            val user = a.currentUser
            trySend(if (user == null) AuthState.SignedOut else AuthState.SignedIn(user.uid, user.isEmailVerified))
        }
        auth.addAuthStateListener(listener)
        awaitClose { auth.removeAuthStateListener(listener) }
    }

    override fun currentUid(): String? = auth.currentUser?.uid

    override suspend fun signIn(email: String, password: String): Outcome<Unit> = authOutcome {
        auth.signInWithEmailAndPassword(email.trim(), password).await()
        tokens.registerCurrentToken()
    }

    override suspend fun register(email: String, password: String, displayName: String): Outcome<Unit> = authOutcome {
        val result = auth.createUserWithEmailAndPassword(email.trim(), password).await()
        val user = result.user ?: error("no user")
        user.updateProfile(UserProfileChangeRequest.Builder().setDisplayName(displayName).build()).await()
        db.document("users/${user.uid}").set(
            mapOf(
                "uid" to user.uid,
                "displayName" to displayName.trim(),
                "email" to user.email,
                "phoneNumber" to null,
                "photoUrl" to null,
                "preferredLanguage" to "en",
                "accountStatus" to "active",
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            ),
        ).await()
        db.document("users/${user.uid}/private/security").set(
            mapOf(
                "locationSharingEnabled" to false,
                "emergencyNotificationsEnabled" to true,
                "preferredAlertLanguage" to "en",
                "sosCountdownSeconds" to SecuritySettings.DEFAULT_COUNTDOWN_SECONDS,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            ),
        ).await()
        user.sendEmailVerification().await()
        tokens.registerCurrentToken()
    }

    override suspend fun sendPasswordReset(email: String): Outcome<Unit> = authOutcome {
        auth.sendPasswordResetEmail(email.trim()).await()
    }

    override suspend fun sendEmailVerification(): Outcome<Unit> = authOutcome {
        auth.currentUser?.sendEmailVerification()?.await() ?: error("not signed in")
    }

    override suspend fun reloadUser(): Outcome<Boolean> = authOutcome {
        val user = auth.currentUser ?: error("not signed in")
        user.reload().await()
        user.isEmailVerified
    }

    override suspend fun signOut() {
        // Remove this device's token so alerts stop arriving here.
        runCatching { tokens.unregisterCurrentToken() }
        pendingSos.clearAll()
        auth.signOut()
    }

    private suspend fun <T> authOutcome(block: suspend () -> T): Outcome<T> = try {
        Outcome.Success(block())
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: FirebaseAuthWeakPasswordException) {
        Outcome.Failure(AppError.Validation("Use a stronger password (at least 8 characters)."))
    } catch (e: FirebaseAuthUserCollisionException) {
        Outcome.Failure(AppError.Validation("An account already exists with this email."))
    } catch (e: FirebaseAuthInvalidUserException) {
        Outcome.Failure(AppError.Validation("Email or password is incorrect."))
    } catch (e: FirebaseAuthInvalidCredentialsException) {
        Outcome.Failure(AppError.Validation("Email or password is incorrect."))
    } catch (e: Exception) {
        Outcome.Failure(e.toAppError())
    }
}

@Singleton
class FirestoreProfileRepository @Inject constructor(
    private val auth: FirebaseAuth,
    private val db: FirebaseFirestore,
    private val functions: FirebaseFunctions,
    private val pendingSos: PendingSosDao,
) : ProfileRepository {

    override fun observeProfile(uid: String): Flow<UserProfile?> =
        db.document("users/$uid").observe().map { snap ->
            snap?.takeIf { it.exists() }?.let {
                UserProfile(
                    uid = uid,
                    displayName = it.getString("displayName").orEmpty(),
                    email = it.getString("email"),
                    phoneNumber = it.getString("phoneNumber"),
                    preferredLanguage = AppLanguage.fromWire(it.getString("preferredLanguage")),
                    accountStatus = it.getString("accountStatus") ?: "active",
                )
            }
        }

    override suspend fun updateProfile(profile: UserProfile): Outcome<Unit> = outcome {
        db.document("users/${profile.uid}").update(
            mapOf(
                "displayName" to profile.displayName.trim(),
                "phoneNumber" to profile.phoneNumber?.trim()?.ifEmpty { null },
                "preferredLanguage" to profile.preferredLanguage.wireValue,
                "updatedAt" to FieldValue.serverTimestamp(),
            ),
        ).await()
        Unit
    }

    override fun observeSecuritySettings(uid: String): Flow<SecuritySettings> =
        db.document("users/$uid/private/security").observe().map { snap ->
            if (snap == null || !snap.exists()) SecuritySettings.DEFAULT else SecuritySettings(
                locationSharingEnabled = snap.getBoolean("locationSharingEnabled") ?: false,
                emergencyNotificationsEnabled = snap.getBoolean("emergencyNotificationsEnabled") ?: true,
                preferredAlertLanguage = AppLanguage.fromWire(snap.getString("preferredAlertLanguage")),
                sosCountdownSeconds = (snap.getLong("sosCountdownSeconds")?.toInt()
                    ?: SecuritySettings.DEFAULT_COUNTDOWN_SECONDS).coerceIn(SecuritySettings.COUNTDOWN_RANGE),
            )
        }.catch { emit(SecuritySettings.DEFAULT) }

    override suspend fun updateSecuritySettings(uid: String, settings: SecuritySettings): Outcome<Unit> = outcome {
        val ref = db.document("users/$uid/private/security")
        val exists = ref.get().await().exists()
        val data = mutableMapOf<String, Any>(
            "locationSharingEnabled" to settings.locationSharingEnabled,
            "emergencyNotificationsEnabled" to settings.emergencyNotificationsEnabled,
            "preferredAlertLanguage" to settings.preferredAlertLanguage.wireValue,
            "sosCountdownSeconds" to settings.sosCountdownSeconds.coerceIn(SecuritySettings.COUNTDOWN_RANGE),
            "updatedAt" to FieldValue.serverTimestamp(),
        )
        if (!exists) data["createdAt"] = FieldValue.serverTimestamp()
        ref.set(data, SetOptions.merge()).await()
        Unit
    }

    override suspend fun requestAccountDeletion(): Outcome<Unit> = outcome {
        functions.getHttpsCallable("deleteMyAccount").call().await()
        pendingSos.clearAll()
        auth.signOut()
    }

    override suspend fun requestDataExport(): Outcome<String> = outcome {
        val result = functions.getHttpsCallable("exportMyData").call().await()
        @Suppress("UNCHECKED_CAST")
        JSONObject(result.data as Map<String, Any?>).toString(2)
    }
}
