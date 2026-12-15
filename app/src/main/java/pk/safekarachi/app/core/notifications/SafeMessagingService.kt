package pk.safekarachi.app.core.notifications

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import pk.safekarachi.app.core.common.SafeLog
import pk.safekarachi.app.data.firebase.FcmTokenRegistrar
import pk.safekarachi.domain.repository.SosRepository
import javax.inject.Inject

/**
 * Receives data-only messages from the backend and builds the notification
 * locally so lock-screen redaction and channels apply. For SOS alerts it also
 * writes a device receipt ("delivered"), which is the only way an alert is
 * ever marked delivered.
 */
@AndroidEntryPoint
class SafeMessagingService : FirebaseMessagingService() {

    @Inject lateinit var sos: SosRepository
    @Inject lateinit var tokens: FcmTokenRegistrar

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNewToken(token: String) {
        scope.launch { runCatching { tokens.register(token) }.onFailure { SafeLog.w(TAG, "token register failed", it) } }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        val title = data["title"] ?: return
        val body = data["body"].orEmpty()
        when (data["type"]) {
            "sos_alert" -> {
                val incidentId = data["incidentId"] ?: return
                AlertNotifier.show(this, Channels.SOS, "sos_$incidentId", title, body,
                    DeepLinks.TARGET_ALERT, incidentId = incidentId, urgent = true)
                scope.launch { sos.markDelivered(incidentId) }
            }
            "sos_update", "sos_closed" -> {
                val incidentId = data["incidentId"] ?: return
                AlertNotifier.show(this, Channels.UPDATES, "sos_update_$incidentId", title, body,
                    DeepLinks.TARGET_ALERT, incidentId = incidentId)
            }
            "journey" -> AlertNotifier.show(this, Channels.JOURNEY, "journey_${data["journeyId"]}", title, body,
                DeepLinks.TARGET_JOURNEY, journeyId = data["journeyId"])
            "donor_request" -> AlertNotifier.show(this, Channels.GENERAL, "donor_${data["requestId"]}", title, body,
                DeepLinks.TARGET_DONOR_REQUESTS)
            else -> SafeLog.d(TAG, "ignored message type ${data["type"]}")
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private companion object { const val TAG = "Messaging" }
}
