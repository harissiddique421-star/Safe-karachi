package pk.safekarachi.app.data.firebase

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.functions.FirebaseFunctionsException
import pk.safekarachi.app.core.common.SafeLog
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import pk.safekarachi.domain.model.LocationFix
import pk.safekarachi.domain.model.SosDeliveryStatus
import pk.safekarachi.domain.model.SosIncident
import pk.safekarachi.domain.model.SosIncidentStatus
import pk.safekarachi.domain.model.SosIncidentType
import pk.safekarachi.domain.model.SosRecipient
import pk.safekarachi.domain.model.SosResponseStatus
import pk.safekarachi.domain.model.SosSubmission
import pk.safekarachi.domain.model.SosSubmitResult
import pk.safekarachi.domain.repository.SosRepository
import pk.safekarachi.domain.util.Outcome
import java.time.Instant
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FirebaseSosRepository @Inject constructor(
    private val auth: FirebaseAuth,
    private val db: FirebaseFirestore,
    private val backend: Backend,
) : SosRepository {

    /** Calls the trusted backend. Only a successful response means the incident exists. */
    override suspend fun submit(submission: SosSubmission): SosSubmitResult {
        if (auth.currentUser == null) return SosSubmitResult.AuthExpired
        val payload = mutableMapOf<String, Any?>(
            "clientRequestId" to submission.clientRequestId,
            "type" to submission.type.wireValue,
            "locationUnavailableReason" to submission.locationUnavailableReason,
        )
        submission.location?.let {
            payload["location"] = mapOf(
                "latitude" to it.latitude,
                "longitude" to it.longitude,
                "accuracyMeters" to it.accuracyMeters.toDouble(),
                "capturedAtMillis" to it.capturedAt.toEpochMilli(),
            )
        }
        return try {
            val result = backend.callable("createSos")
                .call(payload).await()
            @Suppress("UNCHECKED_CAST")
            val data = result.data as? Map<String, Any?> ?: return SosSubmitResult.Rejected("empty_response")
            val incidentId = data["incidentId"] as? String ?: return SosSubmitResult.Rejected("no_incident_id")
            SosSubmitResult.Accepted(incidentId, (data["recipientsQueued"] as? Number)?.toInt() ?: 0)
        } catch (e: FirebaseFunctionsException) {
            when (e.code) {
                FirebaseFunctionsException.Code.UNAVAILABLE,
                FirebaseFunctionsException.Code.DEADLINE_EXCEEDED -> SosSubmitResult.NetworkUnavailable
                FirebaseFunctionsException.Code.UNAUTHENTICATED -> SosSubmitResult.AuthExpired
                FirebaseFunctionsException.Code.RESOURCE_EXHAUSTED -> SosSubmitResult.RateLimited
                FirebaseFunctionsException.Code.NOT_FOUND -> SosSubmitResult.BackendNotDeployed
                else -> SosSubmitResult.Rejected(e.code.name.lowercase())
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            SosSubmitResult.NetworkUnavailable
        }
    }

    override fun observeIncident(incidentId: String): Flow<SosIncident?> =
        db.document("sosIncidents/$incidentId").observe()
            .map { snap -> snap?.takeIf { it.exists() }?.toIncident() }
            .catch { emit(null) }

    override fun observeRecipients(incidentId: String): Flow<List<SosRecipient>> =
        db.collection("sosIncidents/$incidentId/recipients").observe()
            .map { q -> q.documents.map { it.toRecipient() } }
            .catch { emit(emptyList()) }

    override fun observeActiveIncidentForOwner(uid: String): Flow<SosIncident?> =
        db.collection("sosIncidents").whereEqualTo("ownerUid", uid).whereEqualTo("status", "active").limit(1)
            .observe().map { q -> q.documents.firstOrNull()?.toIncident() }
            .catch { emit(null) }

    override fun observeIncidentHistory(uid: String): Flow<List<SosIncident>> =
        db.collection("sosIncidents").whereEqualTo("ownerUid", uid)
            .orderBy("createdAt", Query.Direction.DESCENDING).limit(50)
            .observe().map { q -> q.documents.map { it.toIncident() } }
            .catch { logListenerError("incidentHistory", it); emit(emptyList()) }

    override suspend fun updateLocation(incidentId: String, fix: LocationFix): Outcome<Unit> = outcome {
        val ref = db.document("sosIncidents/$incidentId")
        db.runBatch { b ->
            b.update(ref, mapOf(
                "lastLocation" to fix.toFirestore(),
                "locationAvailable" to true,
                "updatedAt" to FieldValue.serverTimestamp(),
            ))
            b.set(ref.collection("locations").document(), fix.toFirestore() + mapOf(
                "receivedAt" to FieldValue.serverTimestamp(),
                "expireAt" to Instant.now().plusSeconds(TimeUnit.DAYS.toSeconds(30)).toTimestamp(),
            ))
        }.await()
        Unit
    }

    override suspend fun close(incidentId: String, cancelled: Boolean): Outcome<Unit> = outcome {
        db.document("sosIncidents/$incidentId").update(mapOf(
            "status" to if (cancelled) "cancelled" else "resolved",
            "resolvedAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp(),
            "locationSharingActive" to false,
            "lastLocation" to null,
            "locationAvailable" to false,
        )).await()
        // Tells recipients it is over. If this call fails, the server's
        // scheduled sweep finishes it later; closing itself already succeeded.
        notifyBestEffort("notifySosClosed", incidentId)
        Unit
    }

    private suspend fun notifyBestEffort(name: String, incidentId: String) {
        try {
            backend.callable(name, timeoutSeconds = 15).call(mapOf("incidentId" to incidentId)).await()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            SafeLog.w("SosRepository", "$name failed: ${e.javaClass.simpleName}")
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeAlertsForMe(uid: String): Flow<List<SosIncident>> =
        db.collectionGroup("recipients").whereEqualTo("recipientUid", uid)
            .orderBy("queuedAt", Query.Direction.DESCENDING).limit(20)
            .observe()
            .flatMapLatest { q ->
                val ids = q.documents.mapNotNull { it.reference.parent.parent?.id }.distinct()
                if (ids.isEmpty()) flowOf(emptyList())
                else combine(ids.map { observeIncident(it) }) { arr -> arr.filterNotNull().filter { it.status.isOpen } }
            }
            .catch { emit(emptyList()) }

    private fun myRecipientRef(incidentId: String) =
        db.document("sosIncidents/$incidentId/recipients/${auth.currentUser?.uid ?: error("not signed in")}")

    override suspend fun markDelivered(incidentId: String): Outcome<Unit> = outcome {
        val ref = myRecipientRef(incidentId)
        val status = ref.get().await().getString("deliveryStatus")
        if (status == "queued" || status == "sent") {
            ref.update(mapOf(
                "deliveryStatus" to "delivered",
                "deliveredAt" to FieldValue.serverTimestamp(),
                "lastUpdatedAt" to FieldValue.serverTimestamp(),
            )).await()
        }
        Unit
    }

    override suspend fun markSeen(incidentId: String): Outcome<Unit> = outcome {
        val ref = myRecipientRef(incidentId)
        if (ref.get().await().getString("responseStatus") == "pending") {
            ref.update(mapOf(
                "responseStatus" to "seen",
                "seenAt" to FieldValue.serverTimestamp(),
                "lastUpdatedAt" to FieldValue.serverTimestamp(),
            )).await()
        }
        Unit
    }

    override suspend fun respond(incidentId: String, responding: Boolean): Outcome<Unit> = outcome {
        val ref = myRecipientRef(incidentId)
        val current = ref.get().await()
        val update = mutableMapOf<String, Any>(
            "responseStatus" to if (responding) "acknowledged" else "unable_to_help",
            "responseType" to if (responding) "responding" else "unable_to_help",
            "acknowledgedAt" to FieldValue.serverTimestamp(),
            "lastUpdatedAt" to FieldValue.serverTimestamp(),
        )
        if (current.getTimestamp("seenAt") == null) update["seenAt"] = FieldValue.serverTimestamp()
        ref.update(update).await()
        notifyBestEffort("notifySosResponse", incidentId)
        Unit
    }

    private fun DocumentSnapshot.toIncident() = SosIncident(
        incidentId = id,
        ownerUid = getString("ownerUid").orEmpty(),
        ownerDisplayName = getString("ownerDisplayName").orEmpty(),
        type = SosIncidentType.fromWire(getString("incidentType")),
        status = SosIncidentStatus.fromWire(getString("status")),
        createdAt = getTimestamp("createdAt").toInstant(),
        updatedAt = getTimestamp("updatedAt").toInstant(),
        resolvedAt = getTimestamp("resolvedAt").toInstant(),
        locationSharingActive = getBoolean("locationSharingActive") ?: false,
        lastLocation = get("lastLocation").toLocationFix(),
    )

    private fun DocumentSnapshot.toRecipient() = SosRecipient(
        recipientUid = id,
        displayName = getString("displayName").orEmpty(),
        deliveryStatus = SosDeliveryStatus.fromWire(getString("deliveryStatus")),
        responseStatus = SosResponseStatus.fromWire(getString("responseStatus")),
        sentAt = getTimestamp("sentAt").toInstant(),
        deliveredAt = getTimestamp("deliveredAt").toInstant(),
        seenAt = getTimestamp("seenAt").toInstant(),
        acknowledgedAt = getTimestamp("acknowledgedAt").toInstant(),
    )
}
