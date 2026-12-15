package pk.safekarachi.app.core.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import pk.safekarachi.app.MainActivity
import pk.safekarachi.app.R

object Channels {
    const val SOS = "sos_alerts"
    const val UPDATES = "sos_updates"
    const val JOURNEY = "journey"
    const val SHARING = "location_sharing"
    const val GENERAL = "general"

    fun create(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        fun channel(id: String, name: Int, desc: Int, importance: Int, configure: NotificationChannel.() -> Unit = {}) =
            NotificationChannel(id, context.getString(name), importance).apply {
                description = context.getString(desc)
                // Lock screen shows only the generic public version.
                lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
                configure()
            }
        nm.createNotificationChannels(listOf(
            channel(SOS, R.string.channel_sos_name, R.string.channel_sos_description, NotificationManager.IMPORTANCE_HIGH) {
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 600, 300, 600, 300, 600)
            },
            channel(UPDATES, R.string.channel_updates_name, R.string.channel_updates_description, NotificationManager.IMPORTANCE_HIGH),
            channel(JOURNEY, R.string.channel_journey_name, R.string.channel_journey_description, NotificationManager.IMPORTANCE_DEFAULT),
            channel(SHARING, R.string.channel_sharing_name, R.string.channel_sharing_description, NotificationManager.IMPORTANCE_LOW),
            channel(GENERAL, R.string.channel_general_name, R.string.channel_general_description, NotificationManager.IMPORTANCE_DEFAULT),
        ))
    }
}

/** Deep-link extras understood by MainActivity. */
object DeepLinks {
    const val EXTRA_INCIDENT_ID = "incidentId"
    const val EXTRA_JOURNEY_ID = "journeyId"
    const val EXTRA_TARGET = "target"
    const val TARGET_ALERT = "alert"
    const val TARGET_MY_SOS = "my_sos"
    const val TARGET_JOURNEY = "journey"
    const val TARGET_DONOR_REQUESTS = "donor_requests"

    fun intent(context: Context, target: String, incidentId: String? = null, journeyId: String? = null) =
        Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_TARGET, target)
            incidentId?.let { putExtra(EXTRA_INCIDENT_ID, it) }
            journeyId?.let { putExtra(EXTRA_JOURNEY_ID, it) }
        }
}

object AlertNotifier {
    fun canPost(context: Context): Boolean =
        (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()

    /**
     * Shows a notification with a generic public version for the lock screen.
     * The detailed text (still without coordinates) appears only when unlocked.
     * The notification id is stable per subject, which also prevents duplicates.
     */
    @Suppress("MissingPermission")
    fun show(
        context: Context,
        channel: String,
        notificationKey: String,
        title: String,
        body: String,
        target: String,
        incidentId: String? = null,
        journeyId: String? = null,
        urgent: Boolean = false,
    ) {
        if (!canPost(context)) return
        val pending = PendingIntent.getActivity(
            context, notificationKey.hashCode(),
            DeepLinks.intent(context, target, incidentId, journeyId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val publicVersion = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.notification_public_title))
            .setContentText(context.getString(R.string.notification_public_body))
            .build()
        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setPriority(if (urgent) NotificationCompat.PRIORITY_MAX else NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(if (urgent) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        NotificationManagerCompat.from(context).notify(notificationKey.hashCode(), notification)
    }
}
