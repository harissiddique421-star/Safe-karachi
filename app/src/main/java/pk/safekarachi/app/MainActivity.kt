package pk.safekarachi.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.unit.dp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow
import pk.safekarachi.app.core.designsystem.FullScreenMessage
import pk.safekarachi.app.core.designsystem.SafeKarachiTheme
import pk.safekarachi.app.core.notifications.DeepLinks
import pk.safekarachi.app.ui.SafeKarachiRoot

/** A deep link from a notification, consumed once by the navigation host. */
data class PendingDeepLink(val target: String, val incidentId: String?, val journeyId: String?)

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val deepLinks = MutableStateFlow<PendingDeepLink?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handle(intent)
        setContent {
            SafeKarachiTheme {
                if (!BuildConfig.FIREBASE_CONFIGURED) FirebaseNotConfigured()
                else SafeKarachiRoot(deepLinks = deepLinks, onDeepLinkConsumed = { deepLinks.value = null })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        val target = intent?.getStringExtra(DeepLinks.EXTRA_TARGET) ?: return
        deepLinks.value = PendingDeepLink(
            target,
            intent.getStringExtra(DeepLinks.EXTRA_INCIDENT_ID),
            intent.getStringExtra(DeepLinks.EXTRA_JOURNEY_ID),
        )
    }
}

@androidx.compose.runtime.Composable
private fun FirebaseNotConfigured() {
    FullScreenMessage {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("SAFE KARACHI is not configured", style = MaterialTheme.typography.titleLarge)
            Text(
                "This build has no Firebase configuration, so alerts cannot be sent. " +
                    "Add app/google-services.json (see docs/deployment.md) and rebuild. " +
                    "In an emergency, call 15 (Police) or 1122 (Rescue) directly.",
            )
        }
    }
}
