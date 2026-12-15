package pk.safekarachi.domain

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import pk.safekarachi.domain.model.AuthState
import pk.safekarachi.domain.model.LocationFix
import pk.safekarachi.domain.model.LocationResult
import pk.safekarachi.domain.model.PendingSosOperation
import pk.safekarachi.domain.model.SosIncident
import pk.safekarachi.domain.model.SosRecipient
import pk.safekarachi.domain.model.SosSubmission
import pk.safekarachi.domain.model.SosSubmitResult
import pk.safekarachi.domain.repository.AuthRepository
import pk.safekarachi.domain.repository.LocationProvider
import pk.safekarachi.domain.repository.NetworkMonitor
import pk.safekarachi.domain.repository.PendingSosStore
import pk.safekarachi.domain.repository.SosRepository
import pk.safekarachi.domain.util.AppClock
import pk.safekarachi.domain.util.Outcome
import java.time.Instant

val T0: Instant = Instant.parse("2026-12-15T12:00:00Z")

class FakeClock(var now: Instant = T0) : AppClock {
    override fun now(): Instant = now
}

class FakeAuth(var uid: String? = "owner") : AuthRepository {
    override val authState: Flow<AuthState> = flowOf(uid?.let { AuthState.SignedIn(it, true) } ?: AuthState.SignedOut)
    override fun currentUid(): String? = uid
    override suspend fun signIn(email: String, password: String) = Outcome.Success(Unit)
    override suspend fun register(email: String, password: String, displayName: String) = Outcome.Success(Unit)
    override suspend fun sendPasswordReset(email: String) = Outcome.Success(Unit)
    override suspend fun sendEmailVerification() = Outcome.Success(Unit)
    override suspend fun reloadUser() = Outcome.Success(true)
    override suspend fun signOut() {}
}

class FakeLocation(var result: LocationResult) : LocationProvider {
    var calls = 0
    override suspend fun currentLocation(timeoutMillis: Long): LocationResult { calls++; return result }
    override fun hasPermission() = result != LocationResult.PermissionDenied
    override fun hasPreciseLocation() = true
    override fun isLocationEnabled() = result != LocationResult.LocationServicesDisabled
}

class FakeNetwork(var online: Boolean = true) : NetworkMonitor {
    override val isOnline: Flow<Boolean> = flowOf(online)
    override fun isOnlineNow() = online
}

class FakePendingStore : PendingSosStore {
    var op: PendingSosOperation? = null
    val history = mutableListOf<PendingSosOperation>()
    override suspend fun current() = op
    override suspend fun save(operation: PendingSosOperation) { op = operation; history += operation }
    override suspend fun clear(clientRequestId: String) { if (op?.clientRequestId == clientRequestId) op = null }
}

class FakeSos : SosRepository {
    val submissions = mutableListOf<SosSubmission>()
    var nextResult: SosSubmitResult = SosSubmitResult.Accepted("inc-1", 2)
    val closed = mutableListOf<Pair<String, Boolean>>()
    val responses = mutableListOf<Pair<String, Boolean>>()
    val incidents = MutableStateFlow<Map<String, SosIncident>>(emptyMap())
    val recipients = MutableStateFlow<List<SosRecipient>>(emptyList())

    override suspend fun submit(submission: SosSubmission): SosSubmitResult { submissions += submission; return nextResult }
    override fun observeIncident(incidentId: String) = incidents.map { it[incidentId] }
    override fun observeRecipients(incidentId: String): Flow<List<SosRecipient>> = recipients
    override fun observeActiveIncidentForOwner(uid: String) = incidents.map { m -> m.values.firstOrNull { it.ownerUid == uid && it.status.isOpen } }
    override fun observeIncidentHistory(uid: String) = incidents.map { m -> m.values.filter { it.ownerUid == uid } }
    override suspend fun updateLocation(incidentId: String, fix: LocationFix) = Outcome.Success(Unit)
    override suspend fun close(incidentId: String, cancelled: Boolean): Outcome<Unit> { closed += incidentId to cancelled; return Outcome.Success(Unit) }
    override fun observeAlertsForMe(uid: String) = flowOf(emptyList<SosIncident>())
    override suspend fun markDelivered(incidentId: String) = Outcome.Success(Unit)
    override suspend fun markSeen(incidentId: String) = Outcome.Success(Unit)
    override suspend fun respond(incidentId: String, responding: Boolean): Outcome<Unit> { responses += incidentId to responding; return Outcome.Success(Unit) }
}

fun fix(capturedAt: Instant = T0, accuracy: Float = 15f) =
    LocationFix(24.86, 67.00, accuracy, capturedAt)
