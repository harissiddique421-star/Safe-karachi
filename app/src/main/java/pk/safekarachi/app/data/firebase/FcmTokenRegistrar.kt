package pk.safekarachi.app.data.firebase

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.tasks.await
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Stores this device's FCM token under users/{uid}/fcmTokens, readable only by
 * the owner and the backend. The document id is a hash of the token, so the
 * token itself never appears in paths or logs.
 */
@Singleton
class FcmTokenRegistrar @Inject constructor(
    private val auth: FirebaseAuth,
    private val db: FirebaseFirestore,
) {
    suspend fun registerCurrentToken() {
        val token = FirebaseMessaging.getInstance().token.await()
        register(token)
    }

    suspend fun register(token: String) {
        val uid = auth.currentUser?.uid ?: return
        val ref = db.document("users/$uid/fcmTokens/${hash(token)}")
        val exists = ref.get().await().exists()
        val data = mutableMapOf<String, Any>(
            "token" to token,
            "platform" to "android",
            "updatedAt" to FieldValue.serverTimestamp(),
        )
        data["createdAt"] = if (exists) (ref.get().await().getTimestamp("createdAt") ?: FieldValue.serverTimestamp()) else FieldValue.serverTimestamp()
        ref.set(data).await()
    }

    suspend fun unregisterCurrentToken() {
        val uid = auth.currentUser?.uid ?: return
        val token = FirebaseMessaging.getInstance().token.await()
        db.document("users/$uid/fcmTokens/${hash(token)}").delete().await()
        FirebaseMessaging.getInstance().deleteToken().await()
    }

    private fun hash(token: String): String =
        MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).joinToString("") { "%02x".format(it) }.take(32)
}
