package pk.safekarachi.domain.model

import java.time.Instant

enum class JourneyStatus(val wireValue: String) {
    ACTIVE("active"), OVERDUE("overdue"), ARRIVED("arrived"), CANCELLED("cancelled");

    val isOpen: Boolean get() = this == ACTIVE || this == OVERDUE

    companion object {
        fun fromWire(value: String?): JourneyStatus = entries.firstOrNull { it.wireValue == value } ?: CANCELLED
    }
}

/**
 * What happens when a check-in is missed. Never escalates to emergency
 * services and never labels the person missing.
 */
enum class EscalationMode(val wireValue: String) {
    REMIND_ME_ONLY("remind_me_only"),
    NOTIFY_CONTACTS_AFTER_GRACE("notify_contacts_after_grace");

    companion object {
        fun fromWire(value: String?): EscalationMode =
            entries.firstOrNull { it.wireValue == value } ?: REMIND_ME_ONLY
    }
}

data class Journey(
    val journeyId: String,
    val ownerUid: String,
    val destinationLabel: String,
    val status: JourneyStatus,
    val expectedArrivalAt: Instant,
    val startedAt: Instant?,
    val arrivedAt: Instant?,
    val sharingContactIds: List<String>,
    val escalationMode: EscalationMode,
    val lastLocation: LocationFix?,
)

data class JourneyDraft(
    val destinationLabel: String,
    val expectedArrivalAt: Instant,
    val sharingContactIds: List<String>,
    val escalationMode: EscalationMode,
)
