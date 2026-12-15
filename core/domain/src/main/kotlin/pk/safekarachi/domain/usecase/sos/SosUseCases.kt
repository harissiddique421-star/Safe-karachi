package pk.safekarachi.domain.usecase.sos

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import pk.safekarachi.domain.model.DeliverySummary
import pk.safekarachi.domain.model.LocationFix
import pk.safekarachi.domain.model.SosIncident
import pk.safekarachi.domain.model.SosIncidentStatus
import pk.safekarachi.domain.model.SosRecipient
import pk.safekarachi.domain.repository.AuthRepository
import pk.safekarachi.domain.repository.PendingSosStore
import pk.safekarachi.domain.repository.SosRepository
import pk.safekarachi.domain.util.AppError
import pk.safekarachi.domain.util.Outcome
import javax.inject.Inject

/** Drops a pending (not yet accepted) SOS attempt during or after the countdown. */
class CancelSosUseCase @Inject constructor(
    private val pendingStore: PendingSosStore,
    private val sos: SosRepository,
) {
    /**
     * Cancels a local attempt. If the backend already accepted it, the incident
     * is closed as "cancelled" so contacts see it was a false alarm. Accidental
     * activations are never penalised.
     */
    suspend operator fun invoke(): Outcome<Unit> {
        val pending = pendingStore.current() ?: return Outcome.Success(Unit)
        val incidentId = pending.incidentId
        if (incidentId != null) {
            val result = sos.close(incidentId, cancelled = true)
            if (result is Outcome.Failure) return result
        }
        pendingStore.clear(pending.clientRequestId)
        return Outcome.Success(Unit)
    }
}

class ResolveSosUseCase @Inject constructor(
    private val sos: SosRepository,
    private val pendingStore: PendingSosStore,
) {
    suspend operator fun invoke(incidentId: String): Outcome<Unit> {
        val result = sos.close(incidentId, cancelled = false)
        if (result is Outcome.Success) {
            pendingStore.current()?.takeIf { it.incidentId == incidentId }?.let {
                pendingStore.clear(it.clientRequestId)
            }
        }
        return result
    }
}

class UpdateIncidentLocationUseCase @Inject constructor(
    private val sos: SosRepository,
) {
    suspend operator fun invoke(incident: SosIncident, fix: LocationFix): Outcome<Unit> {
        if (incident.status != SosIncidentStatus.ACTIVE || !incident.locationSharingActive) {
            return Outcome.Failure(AppError.Validation("Location sharing is not active for this incident."))
        }
        return sos.updateLocation(incident.incidentId, fix)
    }
}

class AcknowledgeSosUseCase @Inject constructor(
    private val auth: AuthRepository,
    private val sos: SosRepository,
) {
    suspend operator fun invoke(incident: SosIncident, responding: Boolean): Outcome<Unit> {
        val uid = auth.currentUid() ?: return Outcome.Failure(AppError.NotSignedIn)
        if (uid == incident.ownerUid) {
            return Outcome.Failure(AppError.Validation("You cannot respond to your own alert."))
        }
        if (incident.status != SosIncidentStatus.ACTIVE) {
            return Outcome.Failure(AppError.Validation("This emergency has already been closed."))
        }
        return sos.respond(incident.incidentId, responding)
    }
}

data class IncidentWithDelivery(
    val incident: SosIncident,
    val recipients: List<SosRecipient>,
    val summary: DeliverySummary,
)

class GetActiveSosUseCase @Inject constructor(
    private val sos: SosRepository,
) {
    fun forOwner(uid: String): Flow<SosIncident?> = sos.observeActiveIncidentForOwner(uid)

    fun withDelivery(incidentId: String): Flow<IncidentWithDelivery?> =
        combine(sos.observeIncident(incidentId), sos.observeRecipients(incidentId)) { incident, recipients ->
            incident?.let { IncidentWithDelivery(it, recipients, DeliverySummary.from(recipients)) }
        }
}
