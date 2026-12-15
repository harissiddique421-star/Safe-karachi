package pk.safekarachi.domain.model

import java.time.Instant

enum class SosIncidentType(val wireValue: String) {
    PERSONAL_SAFETY("personal_safety"),
    MEDICAL("medical"),
    ACCIDENT("accident"),
    FIRE("fire"),
    OTHER("other");

    companion object {
        fun fromWire(value: String?): SosIncidentType =
            entries.firstOrNull { it.wireValue == value } ?: OTHER
    }
}

enum class SosIncidentStatus(val wireValue: String) {
    ACTIVE("active"),
    RESOLVED("resolved"),
    CANCELLED("cancelled");

    val isOpen: Boolean get() = this == ACTIVE

    companion object {
        fun fromWire(value: String?): SosIncidentStatus =
            entries.firstOrNull { it.wireValue == value } ?: RESOLVED
    }
}

/**
 * Transport state of an alert to one recipient. Kept separate from
 * [SosResponseStatus]. SENT means the push provider accepted the request; it
 * is not proof that the device received it. DELIVERED requires a receipt from
 * the recipient device.
 */
enum class SosDeliveryStatus(val wireValue: String) {
    QUEUED("queued"),
    SENT("sent"),
    DELIVERED("delivered"),
    FAILED("failed"),
    EXPIRED("expired");

    companion object {
        fun fromWire(value: String?): SosDeliveryStatus =
            entries.firstOrNull { it.wireValue == value } ?: QUEUED
    }
}

/** What the recipient did. Acknowledgement is not proof that help arrived. */
enum class SosResponseStatus(val wireValue: String) {
    PENDING("pending"),
    SEEN("seen"),
    ACKNOWLEDGED("acknowledged"),
    UNABLE_TO_HELP("unable_to_help");

    companion object {
        fun fromWire(value: String?): SosResponseStatus =
            entries.firstOrNull { it.wireValue == value } ?: PENDING
    }
}

data class SosIncident(
    val incidentId: String,
    val ownerUid: String,
    val ownerDisplayName: String,
    val type: SosIncidentType,
    val status: SosIncidentStatus,
    val createdAt: Instant?,
    val updatedAt: Instant?,
    val resolvedAt: Instant?,
    val locationSharingActive: Boolean,
    val lastLocation: LocationFix?,
)

data class SosRecipient(
    val recipientUid: String,
    val displayName: String,
    val deliveryStatus: SosDeliveryStatus,
    val responseStatus: SosResponseStatus,
    val sentAt: Instant?,
    val deliveredAt: Instant?,
    val seenAt: Instant?,
    val acknowledgedAt: Instant?,
)

/** Honest roll-up of recipient states for the incident status screen. */
data class DeliverySummary(
    val total: Int,
    val queued: Int,
    val sentNotConfirmed: Int,
    val deviceConfirmed: Int,
    val failed: Int,
    val seen: Int,
    val responding: Int,
    val unableToHelp: Int,
) {
    val anyoneResponding: Boolean get() = responding > 0
    val noRecipients: Boolean get() = total == 0
    val allFailed: Boolean get() = total > 0 && failed == total

    companion object {
        fun from(recipients: List<SosRecipient>): DeliverySummary = DeliverySummary(
            total = recipients.size,
            queued = recipients.count { it.deliveryStatus == SosDeliveryStatus.QUEUED },
            sentNotConfirmed = recipients.count { it.deliveryStatus == SosDeliveryStatus.SENT },
            // A response implies the device received the alert even if the
            // receipt write was lost, so count it as confirmed.
            deviceConfirmed = recipients.count {
                it.deliveryStatus == SosDeliveryStatus.DELIVERED ||
                    it.responseStatus != SosResponseStatus.PENDING
            },
            failed = recipients.count {
                (it.deliveryStatus == SosDeliveryStatus.FAILED || it.deliveryStatus == SosDeliveryStatus.EXPIRED) &&
                    it.responseStatus == SosResponseStatus.PENDING
            },
            seen = recipients.count { it.responseStatus != SosResponseStatus.PENDING },
            responding = recipients.count { it.responseStatus == SosResponseStatus.ACKNOWLEDGED },
            unableToHelp = recipients.count { it.responseStatus == SosResponseStatus.UNABLE_TO_HELP },
        )
    }
}

/** Request sent to the trusted backend. [clientRequestId] makes retries idempotent. */
data class SosSubmission(
    val clientRequestId: String,
    val type: SosIncidentType,
    val location: LocationFix?,
    val locationUnavailableReason: String?,
)

/** Result of a backend submission. Only [Accepted] means the incident exists. */
sealed interface SosSubmitResult {
    data class Accepted(val incidentId: String, val recipientsQueued: Int) : SosSubmitResult
    data object NetworkUnavailable : SosSubmitResult
    data object AuthExpired : SosSubmitResult
    data object RateLimited : SosSubmitResult
    /** Server-side fan-out has not been deployed (for example no Blaze plan). */
    data object BackendNotDeployed : SosSubmitResult
    data class Rejected(val reason: String) : SosSubmitResult
}

/** Locally persisted SOS attempt so a crash or reboot does not lose it. */
data class PendingSosOperation(
    val clientRequestId: String,
    val type: SosIncidentType,
    val createdAt: Instant,
    val attempts: Int,
    val lastError: String?,
    val incidentId: String?,
)
