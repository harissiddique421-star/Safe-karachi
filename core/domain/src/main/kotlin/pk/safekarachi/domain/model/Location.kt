package pk.safekarachi.domain.model

import java.time.Duration
import java.time.Instant

/** A single device location fix. [capturedAt] is when the device obtained it. */
data class LocationFix(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float,
    val capturedAt: Instant,
    val isApproximate: Boolean = false,
) {
    init {
        require(latitude in -90.0..90.0) { "latitude out of range" }
        require(longitude in -180.0..180.0) { "longitude out of range" }
        require(accuracyMeters >= 0f) { "accuracy must be non-negative" }
    }

    /** Redacted form for logs and crash reports. Never log full coordinates. */
    override fun toString(): String =
        "LocationFix(lat≈%.1f, lng≈%.1f, accuracy=%.0fm, capturedAt=%s)".format(
            latitude, longitude, accuracyMeters, capturedAt,
        )
}

enum class LocationFreshness { FRESH, AGING, STALE }

object LocationFreshnessPolicy {
    val FRESH_LIMIT: Duration = Duration.ofMinutes(2)
    val STALE_AFTER: Duration = Duration.ofMinutes(10)

    fun evaluate(fix: LocationFix, now: Instant): LocationFreshness {
        val age = Duration.between(fix.capturedAt, now).coerceAtLeast(Duration.ZERO)
        return when {
            age <= FRESH_LIMIT -> LocationFreshness.FRESH
            age <= STALE_AFTER -> LocationFreshness.AGING
            else -> LocationFreshness.STALE
        }
    }
}

/** Outcome of asking the device for its current location. */
sealed interface LocationResult {
    data class Available(val fix: LocationFix) : LocationResult
    data object PermissionDenied : LocationResult
    data object LocationServicesDisabled : LocationResult
    data object Unavailable : LocationResult
}
