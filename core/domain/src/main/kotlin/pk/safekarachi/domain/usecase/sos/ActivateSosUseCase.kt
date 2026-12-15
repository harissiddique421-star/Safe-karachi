package pk.safekarachi.domain.usecase.sos

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import pk.safekarachi.domain.model.LocationFix
import pk.safekarachi.domain.model.LocationFreshness
import pk.safekarachi.domain.model.LocationFreshnessPolicy
import pk.safekarachi.domain.model.LocationResult
import pk.safekarachi.domain.model.PendingSosOperation
import pk.safekarachi.domain.model.SosIncidentType
import pk.safekarachi.domain.model.SosSubmission
import pk.safekarachi.domain.model.SosSubmitResult
import pk.safekarachi.domain.repository.AuthRepository
import pk.safekarachi.domain.repository.LocationProvider
import pk.safekarachi.domain.repository.NetworkMonitor
import pk.safekarachi.domain.repository.PendingSosStore
import pk.safekarachi.domain.repository.SosRepository
import pk.safekarachi.domain.util.AppClock
import pk.safekarachi.domain.util.IdGenerator
import javax.inject.Inject
import javax.inject.Singleton

/** Location situation reported back to the UI alongside the activation result. */
sealed interface LocationNote {
    data class Included(val fix: LocationFix, val freshness: LocationFreshness) : LocationNote
    data object PermissionDenied : LocationNote
    data object ServicesDisabled : LocationNote
    data object Unavailable : LocationNote
}

sealed interface SosActivationResult {
    /** The backend accepted the incident. This is the only success state. */
    data class Accepted(
        val incidentId: String,
        val recipientsQueued: Int,
        val location: LocationNote,
    ) : SosActivationResult

    /** Could not transmit. The UI must tell the user to call emergency services directly. */
    data class NotTransmitted(val reason: Reason, val location: LocationNote) : SosActivationResult {
        enum class Reason { OFFLINE, SERVER_ERROR, BACKEND_NOT_DEPLOYED, RATE_LIMITED, REJECTED }
    }

    data object NotSignedIn : SosActivationResult
    data object AuthExpired : SosActivationResult

    /** An SOS is already running; the existing one is returned instead of a duplicate. */
    data class AlreadyActive(val incidentId: String?) : SosActivationResult
}

/**
 * Activates SOS after the countdown has completed.
 *
 * Order matters:
 *  1. Refuse duplicates (in-process mutex, persisted pending operation, active incident).
 *  2. Persist a pending operation before any network call so a crash or reboot
 *     can recover it. The same clientRequestId is reused on retry, and the
 *     backend treats it as an idempotency key.
 *  3. Get the best available location within a short timeout. Missing location
 *     never blocks the alert.
 *  4. Submit to the trusted backend. Only an Accepted response counts.
 */
@Singleton
class ActivateSosUseCase @Inject constructor(
    private val auth: AuthRepository,
    private val sos: SosRepository,
    private val pendingStore: PendingSosStore,
    private val locationProvider: LocationProvider,
    private val network: NetworkMonitor,
    private val clock: AppClock,
    private val ids: IdGenerator,
) {
    private val mutex = Mutex()

    suspend operator fun invoke(
        type: SosIncidentType,
        activeIncidentId: String? = null,
        locationTimeoutMillis: Long = DEFAULT_LOCATION_TIMEOUT_MS,
    ): SosActivationResult {
        if (mutex.isLocked) return SosActivationResult.AlreadyActive(null)
        return mutex.withLock { activate(type, activeIncidentId, locationTimeoutMillis) }
    }

    private suspend fun activate(
        type: SosIncidentType,
        activeIncidentId: String?,
        locationTimeoutMillis: Long,
    ): SosActivationResult {
        auth.currentUid() ?: return SosActivationResult.NotSignedIn
        if (activeIncidentId != null) return SosActivationResult.AlreadyActive(activeIncidentId)

        val existing = pendingStore.current()
        if (existing?.incidentId != null) return SosActivationResult.AlreadyActive(existing.incidentId)

        val operation = (existing?.copy(type = type) ?: PendingSosOperation(
            clientRequestId = ids.newId(),
            type = type,
            createdAt = clock.now(),
            attempts = 0,
            lastError = null,
            incidentId = null,
        )).let { it.copy(attempts = it.attempts + 1) }
        pendingStore.save(operation)

        val locationNote = resolveLocation(locationTimeoutMillis)
        val fix = (locationNote as? LocationNote.Included)?.fix

        if (!network.isOnlineNow()) {
            pendingStore.save(operation.copy(lastError = "offline"))
            return SosActivationResult.NotTransmitted(SosActivationResult.NotTransmitted.Reason.OFFLINE, locationNote)
        }

        val submission = SosSubmission(
            clientRequestId = operation.clientRequestId,
            type = operation.type,
            location = fix,
            locationUnavailableReason = when (locationNote) {
                is LocationNote.Included -> null
                LocationNote.PermissionDenied -> "permission_denied"
                LocationNote.ServicesDisabled -> "location_disabled"
                LocationNote.Unavailable -> "unavailable"
            },
        )

        return when (val result = sos.submit(submission)) {
            is SosSubmitResult.Accepted -> {
                pendingStore.save(operation.copy(incidentId = result.incidentId, lastError = null))
                SosActivationResult.Accepted(result.incidentId, result.recipientsQueued, locationNote)
            }
            SosSubmitResult.AuthExpired -> {
                pendingStore.save(operation.copy(lastError = "auth_expired"))
                SosActivationResult.AuthExpired
            }
            SosSubmitResult.NetworkUnavailable -> notTransmitted(operation, "offline",
                SosActivationResult.NotTransmitted.Reason.OFFLINE, locationNote)
            SosSubmitResult.BackendNotDeployed -> notTransmitted(operation, "backend_not_deployed",
                SosActivationResult.NotTransmitted.Reason.BACKEND_NOT_DEPLOYED, locationNote)
            SosSubmitResult.RateLimited -> notTransmitted(operation, "rate_limited",
                SosActivationResult.NotTransmitted.Reason.RATE_LIMITED, locationNote)
            is SosSubmitResult.Rejected -> notTransmitted(operation, result.reason,
                SosActivationResult.NotTransmitted.Reason.REJECTED, locationNote)
        }
    }

    private suspend fun notTransmitted(
        operation: PendingSosOperation,
        error: String,
        reason: SosActivationResult.NotTransmitted.Reason,
        location: LocationNote,
    ): SosActivationResult {
        pendingStore.save(operation.copy(lastError = error))
        return SosActivationResult.NotTransmitted(reason, location)
    }

    private suspend fun resolveLocation(timeoutMillis: Long): LocationNote =
        when (val result = locationProvider.currentLocation(timeoutMillis)) {
            is LocationResult.Available ->
                LocationNote.Included(result.fix, LocationFreshnessPolicy.evaluate(result.fix, clock.now()))
            LocationResult.PermissionDenied -> LocationNote.PermissionDenied
            LocationResult.LocationServicesDisabled -> LocationNote.ServicesDisabled
            LocationResult.Unavailable -> LocationNote.Unavailable
        }

    companion object {
        const val DEFAULT_LOCATION_TIMEOUT_MS = 8_000L
    }
}
