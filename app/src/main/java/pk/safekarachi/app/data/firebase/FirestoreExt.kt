package pk.safekarachi.app.data.firebase

import com.google.firebase.FirebaseNetworkException
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.functions.FirebaseFunctionsException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import pk.safekarachi.app.core.common.SafeLog
import pk.safekarachi.domain.model.LocationFix
import pk.safekarachi.domain.util.AppError
import pk.safekarachi.domain.util.Outcome
import java.time.Instant

/** Firestore listener as a cold Flow. Errors are delivered to [onError] and end the flow. */
fun DocumentReference.observe(): Flow<DocumentSnapshot?> = callbackFlow {
    val reg = addSnapshotListener { snap, error ->
        if (error != null) close(error) else trySend(snap)
    }
    awaitClose { reg.remove() }
}

fun Query.observe(): Flow<QuerySnapshot> = callbackFlow {
    val reg = addSnapshotListener { snap, error ->
        if (error != null) close(error) else if (snap != null) trySend(snap)
    }
    awaitClose { reg.remove() }
}

/**
 * Logs a failed Firestore listener. Every observe flow must end in a catch that
 * calls this and emits a safe fallback: an uncaught listener error (for example
 * PERMISSION_DENIED before the security rules are deployed, or FAILED_PRECONDITION
 * when an index is missing) would otherwise crash the app from viewModelScope.
 */
fun logListenerError(what: String, error: Throwable) {
    val code = (error as? FirebaseFirestoreException)?.code?.name ?: error.javaClass.simpleName
    SafeLog.w("Firestore", "Listener for $what failed: $code", error)
}

fun Timestamp?.toInstant(): Instant? = this?.let { Instant.ofEpochSecond(it.seconds, it.nanoseconds.toLong()) }

fun Instant.toTimestamp(): Timestamp = Timestamp(epochSecond, nano)

fun LocationFix.toFirestore(): Map<String, Any> = mapOf(
    "latitude" to latitude,
    "longitude" to longitude,
    "accuracyMeters" to accuracyMeters.toDouble(),
    "capturedAt" to capturedAt.toTimestamp(),
)

@Suppress("UNCHECKED_CAST")
fun Any?.toLocationFix(): LocationFix? {
    val map = this as? Map<String, Any?> ?: return null
    val lat = (map["latitude"] as? Number)?.toDouble() ?: return null
    val lng = (map["longitude"] as? Number)?.toDouble() ?: return null
    val acc = (map["accuracyMeters"] as? Number)?.toFloat() ?: return null
    val at = (map["capturedAt"] as? Timestamp).toInstant() ?: return null
    return runCatching { LocationFix(lat, lng, acc, at) }.getOrNull()
}

fun Throwable.toAppError(): AppError = when (this) {
    is FirebaseNetworkException -> AppError.Network
    is FirebaseFirestoreException -> when (code) {
        FirebaseFirestoreException.Code.UNAVAILABLE -> AppError.Network
        FirebaseFirestoreException.Code.PERMISSION_DENIED -> AppError.PermissionDenied
        FirebaseFirestoreException.Code.UNAUTHENTICATED -> AppError.NotSignedIn
        FirebaseFirestoreException.Code.NOT_FOUND -> AppError.NotFound
        FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED -> AppError.RateLimited
        else -> AppError.Unexpected(code.name)
    }
    is FirebaseFunctionsException -> when (code) {
        FirebaseFunctionsException.Code.UNAVAILABLE, FirebaseFunctionsException.Code.DEADLINE_EXCEEDED -> AppError.Network
        FirebaseFunctionsException.Code.UNAUTHENTICATED -> AppError.NotSignedIn
        FirebaseFunctionsException.Code.PERMISSION_DENIED -> AppError.PermissionDenied
        FirebaseFunctionsException.Code.RESOURCE_EXHAUSTED -> AppError.RateLimited
        FirebaseFunctionsException.Code.NOT_FOUND -> AppError.BackendNotDeployed
        FirebaseFunctionsException.Code.INVALID_ARGUMENT, FirebaseFunctionsException.Code.FAILED_PRECONDITION ->
            AppError.Validation(message ?: "Invalid request")
        else -> AppError.Unexpected(code.name)
    }
    else -> AppError.Unexpected(javaClass.simpleName)
}

suspend fun <T> outcome(block: suspend () -> T): Outcome<T> =
    try {
        Outcome.Success(block())
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        Outcome.Failure(e.toAppError())
    }
