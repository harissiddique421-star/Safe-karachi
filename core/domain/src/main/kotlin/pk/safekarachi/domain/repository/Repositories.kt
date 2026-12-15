package pk.safekarachi.domain.repository

import kotlinx.coroutines.flow.Flow
import pk.safekarachi.domain.model.AuthState
import pk.safekarachi.domain.model.BloodGroup
import pk.safekarachi.domain.model.BloodRequest
import pk.safekarachi.domain.model.DonorMatch
import pk.safekarachi.domain.model.DonorProfile
import pk.safekarachi.domain.model.EmergencyService
import pk.safekarachi.domain.model.Invite
import pk.safekarachi.domain.model.Journey
import pk.safekarachi.domain.model.JourneyDraft
import pk.safekarachi.domain.model.LocationFix
import pk.safekarachi.domain.model.LocationResult
import pk.safekarachi.domain.model.MedicalFacility
import pk.safekarachi.domain.model.PendingSosOperation
import pk.safekarachi.domain.model.ProtectedPerson
import pk.safekarachi.domain.model.Relationship
import pk.safekarachi.domain.model.SecuritySettings
import pk.safekarachi.domain.model.SosIncident
import pk.safekarachi.domain.model.SosRecipient
import pk.safekarachi.domain.model.SosSubmission
import pk.safekarachi.domain.model.SosSubmitResult
import pk.safekarachi.domain.model.TrustedContact
import pk.safekarachi.domain.model.Urgency
import pk.safekarachi.domain.model.UserProfile
import pk.safekarachi.domain.util.Outcome

interface AuthRepository {
    val authState: Flow<AuthState>
    fun currentUid(): String?
    suspend fun signIn(email: String, password: String): Outcome<Unit>
    suspend fun register(email: String, password: String, displayName: String): Outcome<Unit>
    suspend fun sendPasswordReset(email: String): Outcome<Unit>
    suspend fun sendEmailVerification(): Outcome<Unit>
    suspend fun reloadUser(): Outcome<Boolean>
    suspend fun signOut()
}

interface ProfileRepository {
    fun observeProfile(uid: String): Flow<UserProfile?>
    suspend fun updateProfile(profile: UserProfile): Outcome<Unit>
    fun observeSecuritySettings(uid: String): Flow<SecuritySettings>
    suspend fun updateSecuritySettings(uid: String, settings: SecuritySettings): Outcome<Unit>
    /** Backend deletes the account and related data. */
    suspend fun requestAccountDeletion(): Outcome<Unit>
    /** Backend prepares a JSON export of the user's own data. */
    suspend fun requestDataExport(): Outcome<String>
}

/** Abstraction over Android location APIs so callers can be tested. */
interface LocationProvider {
    suspend fun currentLocation(timeoutMillis: Long): LocationResult
    fun hasPermission(): Boolean
    fun hasPreciseLocation(): Boolean
    fun isLocationEnabled(): Boolean
}

interface NetworkMonitor {
    val isOnline: Flow<Boolean>
    fun isOnlineNow(): Boolean
}

interface SosRepository {
    suspend fun submit(submission: SosSubmission): SosSubmitResult
    fun observeIncident(incidentId: String): Flow<SosIncident?>
    fun observeRecipients(incidentId: String): Flow<List<SosRecipient>>
    fun observeActiveIncidentForOwner(uid: String): Flow<SosIncident?>
    fun observeIncidentHistory(uid: String): Flow<List<SosIncident>>
    suspend fun updateLocation(incidentId: String, fix: LocationFix): Outcome<Unit>
    suspend fun close(incidentId: String, cancelled: Boolean): Outcome<Unit>
    /** Incidents where I am a recipient and that are still active. */
    fun observeAlertsForMe(uid: String): Flow<List<SosIncident>>
    suspend fun markDelivered(incidentId: String): Outcome<Unit>
    suspend fun markSeen(incidentId: String): Outcome<Unit>
    suspend fun respond(incidentId: String, responding: Boolean): Outcome<Unit>
}

/** Local, durable store for SOS attempts (Room in the data layer). */
interface PendingSosStore {
    suspend fun current(): PendingSosOperation?
    suspend fun save(operation: PendingSosOperation)
    suspend fun clear(clientRequestId: String)
}

interface FamilyRepository {
    fun observeMyContacts(uid: String): Flow<List<TrustedContact>>
    fun observePeopleITrustFor(uid: String): Flow<List<ProtectedPerson>>
    suspend fun createInvite(relationship: Relationship): Outcome<Invite>
    suspend fun redeemInvite(code: String, myDisplayName: String): Outcome<ProtectedPerson>
    suspend fun removeContact(contactUid: String): Outcome<Unit>
    suspend fun stopProtecting(ownerUid: String): Outcome<Unit>
    suspend fun blockUser(uid: String): Outcome<Unit>
}

interface JourneyRepository {
    fun observeActiveJourney(uid: String): Flow<Journey?>
    suspend fun start(draft: JourneyDraft): Outcome<String>
    suspend fun confirmArrival(journeyId: String): Outcome<Unit>
    suspend fun cancel(journeyId: String): Outcome<Unit>
    suspend fun extend(journeyId: String, minutes: Long): Outcome<Unit>
    suspend fun updateLocation(journeyId: String, fix: LocationFix): Outcome<Unit>
}

interface DirectoryRepository {
    fun observeEmergencyServices(): Flow<Outcome<List<EmergencyService>>>
    fun observeFacilities(): Flow<Outcome<List<MedicalFacility>>>
}

interface BloodRepository {
    fun observeMyDonorProfile(uid: String): Flow<DonorProfile?>
    suspend fun saveDonorProfile(profile: DonorProfile): Outcome<Unit>
    suspend fun deleteDonorProfile(): Outcome<Unit>
    suspend fun searchDonors(bloodGroup: BloodGroup, area: String): Outcome<List<DonorMatch>>
    suspend fun requestContact(matchToken: String, requestId: String): Outcome<Unit>
    suspend fun submitRequest(bloodGroup: BloodGroup, area: String, urgency: Urgency, facilityName: String?): Outcome<String>
    fun observeApprovedRequests(): Flow<Outcome<List<BloodRequest>>>
    fun observeMyRequests(uid: String): Flow<List<BloodRequest>>
    suspend fun report(targetType: String, targetId: String, reason: String, details: String?): Outcome<Unit>
}
