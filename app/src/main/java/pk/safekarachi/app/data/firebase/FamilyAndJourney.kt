package pk.safekarachi.app.data.firebase

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import pk.safekarachi.domain.model.EscalationMode
import pk.safekarachi.domain.model.Invite
import pk.safekarachi.domain.model.InviteCodes
import pk.safekarachi.domain.model.Journey
import pk.safekarachi.domain.model.JourneyDraft
import pk.safekarachi.domain.model.JourneyStatus
import pk.safekarachi.domain.model.LocationFix
import pk.safekarachi.domain.model.ProtectedPerson
import pk.safekarachi.domain.model.Relationship
import pk.safekarachi.domain.model.TrustedContact
import pk.safekarachi.domain.repository.FamilyRepository
import pk.safekarachi.domain.repository.JourneyRepository
import pk.safekarachi.domain.util.AppError
import pk.safekarachi.domain.util.Outcome
import java.security.SecureRandom
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FirestoreFamilyRepository @Inject constructor(
    private val auth: FirebaseAuth,
    private val db: FirebaseFirestore,
) : FamilyRepository {
    private val random = SecureRandom()
    private fun me() = auth.currentUser?.uid ?: error("not signed in")

    override fun observeMyContacts(uid: String): Flow<List<TrustedContact>> =
        db.collection("users/$uid/trustedContacts").whereEqualTo("status", "accepted").observe().map { q ->
            q.documents.map {
                TrustedContact(
                    contactUid = it.id,
                    displayName = it.getString("displayName").orEmpty(),
                    relationship = Relationship.fromWire(it.getString("relationship")),
                    acceptedAt = it.getTimestamp("acceptedAt").toInstant(),
                )
            }
        }

    override fun observePeopleITrustFor(uid: String): Flow<List<ProtectedPerson>> =
        db.collectionGroup("trustedContacts").whereEqualTo("contactUserId", uid).observe().map { q ->
            q.documents.filter { it.getString("status") == "accepted" }.mapNotNull { doc ->
                val ownerUid = doc.reference.parent.parent?.id ?: return@mapNotNull null
                val name = runCatching { db.document("users/$ownerUid").get().await().getString("displayName") }.getOrNull()
                ProtectedPerson(ownerUid, name ?: "Trusted person", Relationship.fromWire(doc.getString("relationship")))
            }
        }

    override suspend fun createInvite(relationship: Relationship): Outcome<Invite> = outcome {
        val uid = me()
        val name = db.document("users/$uid").get().await().getString("displayName") ?: "SAFE KARACHI user"
        val code = (1..InviteCodes.LENGTH).map { InviteCodes.ALPHABET[random.nextInt(InviteCodes.ALPHABET.length)] }.joinToString("")
        val expiresAt = Instant.now().plus(Duration.ofHours(48))
        db.document("invites/$code").set(mapOf(
            "ownerUid" to uid,
            "ownerDisplayName" to name,
            "relationship" to relationship.wireValue,
            "status" to "open",
            "createdAt" to FieldValue.serverTimestamp(),
            "expiresAt" to expiresAt.toTimestamp(),
        )).await()
        Invite(code, relationship, Instant.now(), expiresAt, "open")
    }

    override suspend fun redeemInvite(code: String, myDisplayName: String): Outcome<ProtectedPerson> {
        val uid = auth.currentUser?.uid ?: return Outcome.Failure(AppError.NotSignedIn)
        return outcome {
            val invite = db.document("invites/$code").get().await()
            if (!invite.exists()) throw InviteException("This invite code was not found.")
            if (invite.getString("status") != "open") throw InviteException("This invite has already been used or revoked.")
            val expires = invite.getTimestamp("expiresAt").toInstant()
            if (expires == null || expires.isBefore(Instant.now())) throw InviteException("This invite has expired. Ask for a new one.")
            val ownerUid = invite.getString("ownerUid") ?: throw InviteException("Invalid invite.")
            if (ownerUid == uid) throw InviteException("You cannot accept your own invite.")
            db.runBatch { b ->
                b.set(db.document("users/$ownerUid/trustedContacts/$uid"), mapOf(
                    "contactUserId" to uid,
                    "displayName" to myDisplayName,
                    "relationship" to (invite.getString("relationship") ?: "other"),
                    "status" to "accepted",
                    "inviteCode" to code,
                    "invitationCreatedAt" to invite.getTimestamp("createdAt"),
                    "acceptedAt" to FieldValue.serverTimestamp(),
                ))
                b.update(db.document("invites/$code"), mapOf(
                    "status" to "redeemed",
                    "redeemedBy" to uid,
                    "redeemedAt" to FieldValue.serverTimestamp(),
                ))
            }.await()
            ProtectedPerson(ownerUid, invite.getString("ownerDisplayName") ?: "Trusted person",
                Relationship.fromWire(invite.getString("relationship")))
        }.let { result ->
            if (result is Outcome.Failure && result.error is AppError.Unexpected && lastInviteError != null) {
                Outcome.Failure(AppError.Validation(lastInviteError!!)).also { lastInviteError = null }
            } else result
        }
    }

    private var lastInviteError: String? = null
    private inner class InviteException(message: String) : Exception(message) { init { lastInviteError = message } }

    override suspend fun removeContact(contactUid: String): Outcome<Unit> = outcome {
        db.document("users/${me()}/trustedContacts/$contactUid").delete().await(); Unit
    }

    override suspend fun stopProtecting(ownerUid: String): Outcome<Unit> = outcome {
        db.document("users/$ownerUid/trustedContacts/${me()}").delete().await(); Unit
    }

    /** Blocks a user and ends any trust relationship in both directions. */
    override suspend fun blockUser(uid: String): Outcome<Unit> = outcome {
        val myUid = me()
        db.document("users/$myUid/blocks/$uid").set(mapOf("blockedAt" to FieldValue.serverTimestamp())).await()
        runCatching { db.document("users/$myUid/trustedContacts/$uid").delete().await() }
        runCatching { db.document("users/$uid/trustedContacts/$myUid").delete().await() }
        Unit
    }
}

@Singleton
class FirestoreJourneyRepository @Inject constructor(
    private val auth: FirebaseAuth,
    private val db: FirebaseFirestore,
) : JourneyRepository {

    override fun observeActiveJourney(uid: String): Flow<Journey?> =
        if (uid.isEmpty()) flowOf(null) else
            db.collection("journeys").whereEqualTo("ownerUid", uid)
                .orderBy("createdAt", Query.Direction.DESCENDING).limit(5).observe()
                .map { q ->
                    q.documents.firstOrNull { JourneyStatus.fromWire(it.getString("status")).isOpen }?.let { d ->
                        @Suppress("UNCHECKED_CAST")
                        Journey(
                            journeyId = d.id,
                            ownerUid = uid,
                            destinationLabel = d.getString("destinationLabel").orEmpty(),
                            status = JourneyStatus.fromWire(d.getString("status")),
                            expectedArrivalAt = d.getTimestamp("expectedArrivalAt").toInstant() ?: Instant.now(),
                            startedAt = d.getTimestamp("startedAt").toInstant(),
                            arrivedAt = d.getTimestamp("arrivedAt").toInstant(),
                            sharingContactIds = (d.get("sharingContactIds") as? List<String>).orEmpty(),
                            escalationMode = EscalationMode.fromWire(d.getString("escalationMode")),
                            lastLocation = d.get("lastLocation").toLocationFix(),
                        )
                    }
                }
                .catch { emit(null) }

    override suspend fun start(draft: JourneyDraft): Outcome<String> = outcome {
        val uid = auth.currentUser?.uid ?: error("not signed in")
        val ref = db.collection("journeys").document()
        ref.set(mapOf(
            "ownerUid" to uid,
            "destinationLabel" to draft.destinationLabel,
            "status" to "active",
            "expectedArrivalAt" to draft.expectedArrivalAt.toTimestamp(),
            "startedAt" to FieldValue.serverTimestamp(),
            "arrivedAt" to null,
            "sharingContactIds" to draft.sharingContactIds,
            "lastLocation" to null,
            "escalationMode" to draft.escalationMode.wireValue,
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp(),
        )).await()
        ref.id
    }

    override suspend fun confirmArrival(journeyId: String): Outcome<Unit> = outcome {
        db.document("journeys/$journeyId").update(mapOf(
            "status" to "arrived", "arrivedAt" to FieldValue.serverTimestamp(), "updatedAt" to FieldValue.serverTimestamp(),
        )).await(); Unit
    }

    override suspend fun cancel(journeyId: String): Outcome<Unit> = outcome {
        db.document("journeys/$journeyId").update(mapOf(
            "status" to "cancelled", "updatedAt" to FieldValue.serverTimestamp(),
        )).await(); Unit
    }

    override suspend fun extend(journeyId: String, minutes: Long): Outcome<Unit> = outcome {
        db.document("journeys/$journeyId").update(mapOf(
            "status" to "active",
            "expectedArrivalAt" to Instant.now().plus(Duration.ofMinutes(minutes)).toTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp(),
        )).await(); Unit
    }

    override suspend fun updateLocation(journeyId: String, fix: LocationFix): Outcome<Unit> = outcome {
        db.document("journeys/$journeyId").update(mapOf(
            "lastLocation" to fix.toFirestore(), "updatedAt" to FieldValue.serverTimestamp(),
        )).await(); Unit
    }
}
