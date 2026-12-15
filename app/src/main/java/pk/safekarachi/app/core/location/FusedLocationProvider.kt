package pk.safekarachi.app.core.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import pk.safekarachi.domain.model.LocationFix
import pk.safekarachi.domain.model.LocationResult
import pk.safekarachi.domain.repository.LocationProvider
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/** Fused Location Provider implementation. Foreground use only. */
@Singleton
class FusedLocationProvider @Inject constructor(
    @ApplicationContext private val context: Context,
) : LocationProvider {
    private val client = LocationServices.getFusedLocationProviderClient(context)
    private val locationManager = context.getSystemService(LocationManager::class.java)

    override fun hasPermission(): Boolean =
        granted(Manifest.permission.ACCESS_FINE_LOCATION) || granted(Manifest.permission.ACCESS_COARSE_LOCATION)

    override fun hasPreciseLocation(): Boolean = granted(Manifest.permission.ACCESS_FINE_LOCATION)

    override fun isLocationEnabled(): Boolean = LocationManagerCompat.isLocationEnabled(locationManager)

    @SuppressLint("MissingPermission") // checked by hasPermission()
    override suspend fun currentLocation(timeoutMillis: Long): LocationResult {
        if (!hasPermission()) return LocationResult.PermissionDenied
        if (!isLocationEnabled()) return LocationResult.LocationServicesDisabled
        val precise = hasPreciseLocation()
        val request = CurrentLocationRequest.Builder()
            .setPriority(if (precise) Priority.PRIORITY_HIGH_ACCURACY else Priority.PRIORITY_BALANCED_POWER_ACCURACY)
            .setDurationMillis(timeoutMillis)
            .setMaxUpdateAgeMillis(60_000)
            .build()
        val cts = CancellationTokenSource()
        val location = withTimeoutOrNull(timeoutMillis) {
            runCatching { client.getCurrentLocation(request, cts.token).await() }.getOrNull()
        } ?: runCatching { client.lastLocation.await() }.getOrNull()
        cts.cancel()
        location ?: return LocationResult.Unavailable
        return LocationResult.Available(
            LocationFix(
                latitude = location.latitude,
                longitude = location.longitude,
                accuracyMeters = if (location.hasAccuracy()) location.accuracy else 5_000f,
                capturedAt = Instant.ofEpochMilli(location.time),
                isApproximate = !precise,
            ),
        )
    }

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}
