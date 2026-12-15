package pk.safekarachi.app.data.firebase

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.functions.FirebaseFunctions
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import pk.safekarachi.domain.model.BloodGroup
import pk.safekarachi.domain.model.BloodRequest
import pk.safekarachi.domain.model.DonorMatch
import pk.safekarachi.domain.model.DonorProfile
import pk.safekarachi.domain.model.EmergencyService
import pk.safekarachi.domain.model.FacilityType
import pk.safekarachi.domain.model.MedicalFacility
import pk.safekarachi.domain.model.ServiceCategory
import pk.safekarachi.domain.model.Urgency
import pk.safekarachi.domain.model.VerificationStatus
import pk.safekarachi.domain.repository.BloodRepository
import pk.safekarachi.domain.repository.DirectoryRepository
import pk.safekarachi.domain.util.Outcome
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FirestoreDirectoryRepository @Inject constructor(
    private val db: FirebaseFirestore,
) : DirectoryRepository {

    /** Only verified entries are queried, matching the security rules. */
    override fun observeEmergencyServices(): Flow<Outcome<List<EmergencyService>>> =
        db.collection("emergencyServices").whereEqualTo("verificationStatus", "verified")
            .orderBy("sortOrder").observe()
            .map<_, Outcome<List<EmergencyService>>> { q ->
                Outcome.Success(q.documents.map { d ->
                    EmergencyService(
                        id = d.id,
                        name = d.getString("name").orEmpty(),
                        phone = d.getString("phone").orEmpty(),
                        category = ServiceCategory.fromWire(d.getString("category")),
                        verification = VerificationStatus.fromWire(d.getString("verificationStatus")),
                        source = d.getString("sourceNote"),
                        lastVerifiedAt = d.getTimestamp("lastVerifiedAt").toInstant(),
                    )
                })
            }
            .catch { emit(Outcome.Failure(it.toAppError())) }

    override fun observeFacilities(): Flow<Outcome<List<MedicalFacility>>> =
        db.collection("medicalFacilities").whereEqualTo("verificationStatus", "verified")
            .orderBy("facilityType").orderBy("name").observe()
            .map<_, Outcome<List<MedicalFacility>>> { q ->
                Outcome.Success(q.documents.map { d ->
                    MedicalFacility(
                        id = d.id,
                        name = d.getString("name").orEmpty(),
                        address = d.getString("address").orEmpty(),
                        area = d.getString("area"),
                        phone = d.getString("phone"),
                        type = FacilityType.fromWire(d.getString("facilityType")),
                        latitude = d.getDouble("latitude"),
                        longitude = d.getDouble("longitude"),
                        verification = VerificationStatus.fromWire(d.getString("verificationStatus")),
                        lastVerifiedAt = d.getTimestamp("lastVerifiedAt").toInstant(),
                    )
                })
            }
            .catch { emit(Outcome.Failure(it.toAppError())) }
}

@Singleton
class FirebaseBloodRepository @Inject constructor(
    private val auth: FirebaseAuth,
    private val db: FirebaseFirestore,
    private val functions: FirebaseFunctions,
) : BloodRepository {
    private fun me() = auth.currentUser?.uid ?: error("not signed in")

    override fun observeMyDonorProfile(uid: String): Flow<DonorProfile?> =
        db.document("bloodDonors/$uid").observe().map { d ->
            if (d == null || !d.exists()) null else BloodGroup.fromLabel(d.getString("bloodGroup"))?.let {
                DonorProfile(
                    bloodGroup = it,
                    area = d.getString("area").orEmpty(),
                    available = d.getBoolean("availability") ?: false,
                    consentToContact = d.getBoolean("consentToContact") ?: false,
                    verification = VerificationStatus.fromWire(d.getString("verificationStatus")),
                )
            }
        }.catch { emit(null) }

    override suspend fun saveDonorProfile(profile: DonorProfile): Outcome<Unit> = outcome {
        val uid = me()
        val ref = db.document("bloodDonors/$uid")
        val fields = mapOf(
            "bloodGroup" to profile.bloodGroup.label,
            "area" to profile.area,
            "availability" to profile.available,
            "consentToContact" to profile.consentToContact,
            "updatedAt" to FieldValue.serverTimestamp(),
        )
        if (ref.get().await().exists()) ref.update(fields).await()
        else ref.set(fields + mapOf("ownerUid" to uid, "verificationStatus" to "pending")).await()
        Unit
    }

    override suspend fun deleteDonorProfile(): Outcome<Unit> = outcome {
        db.document("bloodDonors/${me()}").delete().await(); Unit
    }

    override suspend fun searchDonors(bloodGroup: BloodGroup, area: String): Outcome<List<DonorMatch>> = outcome {
        val result = functions.getHttpsCallable("findDonors")
            .call(mapOf("bloodGroup" to bloodGroup.label, "area" to area)).await()
        @Suppress("UNCHECKED_CAST")
        val matches = ((result.data as? Map<String, Any?>)?.get("matches") as? List<Map<String, Any?>>).orEmpty()
        matches.mapNotNull { m ->
            val token = m["matchToken"] as? String ?: return@mapNotNull null
            DonorMatch(token, BloodGroup.fromLabel(m["bloodGroup"] as? String) ?: bloodGroup,
                m["area"] as? String ?: area, m["verified"] == true)
        }
    }

    override suspend fun requestContact(matchToken: String, requestId: String): Outcome<Unit> = outcome {
        functions.getHttpsCallable("requestDonor")
            .call(mapOf("matchToken" to matchToken, "bloodRequestId" to requestId)).await(); Unit
    }

    override suspend fun submitRequest(bloodGroup: BloodGroup, area: String, urgency: Urgency, facilityName: String?): Outcome<String> = outcome {
        val ref = db.collection("bloodRequests").document()
        ref.set(mapOf(
            "requesterUid" to me(),
            "bloodGroup" to bloodGroup.label,
            "area" to area,
            "urgency" to urgency.wireValue,
            "facilityName" to facilityName?.trim()?.ifEmpty { null },
            "status" to "pending_verification",
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp(),
        )).await()
        ref.id
    }

    override fun observeApprovedRequests(): Flow<Outcome<List<BloodRequest>>> =
        db.collection("bloodRequests").whereEqualTo("status", "approved")
            .orderBy("createdAt", Query.Direction.DESCENDING).limit(50).observe()
            .map<_, Outcome<List<BloodRequest>>> { q -> Outcome.Success(q.documents.mapNotNull { it.toRequest() }) }
            .catch { emit(Outcome.Failure(it.toAppError())) }

    override fun observeMyRequests(uid: String): Flow<List<BloodRequest>> =
        db.collection("bloodRequests").whereEqualTo("requesterUid", uid)
            .orderBy("createdAt", Query.Direction.DESCENDING).limit(20).observe()
            .map { q -> q.documents.mapNotNull { it.toRequest() } }
            .catch { emit(emptyList()) }

    override suspend fun report(targetType: String, targetId: String, reason: String, details: String?): Outcome<Unit> = outcome {
        db.collection("abuseReports").add(mapOf(
            "reporterUid" to me(),
            "targetType" to targetType,
            "targetId" to targetId,
            "reason" to reason,
            "details" to details?.take(1000),
            "status" to "open",
            "createdAt" to FieldValue.serverTimestamp(),
        )).await(); Unit
    }

    private fun com.google.firebase.firestore.DocumentSnapshot.toRequest(): BloodRequest? {
        val group = BloodGroup.fromLabel(getString("bloodGroup")) ?: return null
        return BloodRequest(
            id = id,
            requesterUid = getString("requesterUid").orEmpty(),
            bloodGroup = group,
            area = getString("area").orEmpty(),
            urgency = Urgency.fromWire(getString("urgency")),
            facilityName = getString("facilityName"),
            status = getString("status").orEmpty(),
            createdAt = getTimestamp("createdAt").toInstant(),
        )
    }
}
