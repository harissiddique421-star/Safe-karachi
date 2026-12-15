package pk.safekarachi.app.core.location

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import pk.safekarachi.app.R
import pk.safekarachi.app.core.common.SafeLog
import pk.safekarachi.app.core.notifications.Channels
import pk.safekarachi.app.core.notifications.DeepLinks
import pk.safekarachi.domain.model.LocationFix
import pk.safekarachi.domain.repository.JourneyRepository
import pk.safekarachi.domain.repository.SosRepository
import java.time.Instant
import javax.inject.Inject

/**
 * Visible, user-started location sharing for one SOS incident or journey.
 *
 *  - Runs only as a foreground service with a persistent notification and a
 *    Stop action. No background location permission is used.
 *  - Stops itself when the incident is closed or the journey ends.
 *  - START_NOT_STICKY: if the system kills it, it is not silently restarted.
 *    The app asks the user to resume next time it opens.
 *  - Updates are limited to every 30 s (and 20 m) to save battery and data.
 */
@AndroidEntryPoint
class LocationSharingService : LifecycleService() {

    @Inject lateinit var sos: SosRepository
    @Inject lateinit var journeys: JourneyRepository

    private var watchJob: Job? = null
    private val client by lazy { LocationServices.getFusedLocationProviderClient(this) }

    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: com.google.android.gms.location.LocationResult) {
            val location = result.lastLocation ?: return
            val fix = LocationFix(
                latitude = location.latitude,
                longitude = location.longitude,
                accuracyMeters = if (location.hasAccuracy()) location.accuracy else 5_000f,
                capturedAt = Instant.ofEpochMilli(location.time),
            )
            val session = _session.value ?: return
            lifecycleScope.launch {
                val outcome = when (session.kind) {
                    Kind.SOS -> sos.updateLocation(session.id, fix)
                    Kind.JOURNEY -> journeys.updateLocation(session.id, fix)
                }
                SafeLog.d(TAG, "location update for ${session.kind}: $outcome")
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_STOP -> { stopSharing(); return START_NOT_STICKY }
            ACTION_START -> {
                val kind = intent.getStringExtra(EXTRA_KIND)?.let { Kind.valueOf(it) }
                val id = intent.getStringExtra(EXTRA_ID)
                if (kind == null || id == null || !hasLocationPermission()) {
                    stopSelf(); return START_NOT_STICKY
                }
                startSharing(Session(kind, id))
            }
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun startSharing(session: Session) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), type)
        _session.value = session
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, UPDATE_INTERVAL_MS)
            .setMinUpdateIntervalMillis(UPDATE_INTERVAL_MS)
            .setMinUpdateDistanceMeters(20f)
            .build()
        client.requestLocationUpdates(request, callback, Looper.getMainLooper())

        watchJob?.cancel()
        watchJob = lifecycleScope.launch {
            when (session.kind) {
                Kind.SOS -> sos.observeIncident(session.id).collect { incident ->
                    if (incident == null || !incident.status.isOpen || !incident.locationSharingActive) stopSharing()
                }
                // The journey screen stops sharing on arrival or cancel; the
                // backend also rejects updates for closed journeys.
                Kind.JOURNEY -> Unit
            }
        }
    }

    private fun stopSharing() {
        client.removeLocationUpdates(callback)
        watchJob?.cancel()
        _session.value = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        client.removeLocationUpdates(callback)
        _session.value = null
        super.onDestroy()
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 1, DeepLinks.intent(this, DeepLinks.TARGET_MY_SOS),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 2, Intent(this, LocationSharingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, Channels.SHARING)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.sharing_notification_title))
            .setContentText(getString(R.string.sharing_notification_body))
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, getString(R.string.stop_sharing), stop)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun hasLocationPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    enum class Kind { SOS, JOURNEY }
    data class Session(val kind: Kind, val id: String)

    companion object {
        private const val TAG = "LocationSharing"
        private const val NOTIFICATION_ID = 4210
        private const val UPDATE_INTERVAL_MS = 30_000L
        private const val ACTION_START = "pk.safekarachi.START_SHARING"
        private const val ACTION_STOP = "pk.safekarachi.STOP_SHARING"
        private const val EXTRA_KIND = "kind"
        private const val EXTRA_ID = "id"

        private val _session = MutableStateFlow<Session?>(null)
        /** Drives the in-app "sharing active" indicator. */
        val session: StateFlow<Session?> = _session.asStateFlow()

        /** Call only from a user action while the app is in the foreground. */
        fun start(context: Context, kind: Kind, id: String) {
            val intent = Intent(context, LocationSharingService::class.java)
                .setAction(ACTION_START).putExtra(EXTRA_KIND, kind.name).putExtra(EXTRA_ID, id)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, LocationSharingService::class.java).setAction(ACTION_STOP))
        }
    }
}
