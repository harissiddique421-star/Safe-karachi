package pk.safekarachi.domain.model

import java.time.Instant

enum class VerificationStatus(val wireValue: String) {
    VERIFIED("verified"), PENDING("pending"), REJECTED("rejected");

    companion object {
        /** Anything unknown is treated as not verified. */
        fun fromWire(value: String?): VerificationStatus =
            entries.firstOrNull { it.wireValue == value } ?: PENDING
    }
}

enum class ServiceCategory(val wireValue: String) {
    POLICE("police"), AMBULANCE("ambulance"), FIRE("fire"), RESCUE("rescue"),
    WOMEN_HELPLINE("women_helpline"), CHILD_HELPLINE("child_helpline"), OTHER("other");

    companion object {
        fun fromWire(value: String?): ServiceCategory = entries.firstOrNull { it.wireValue == value } ?: OTHER
    }
}

data class EmergencyService(
    val id: String,
    val name: String,
    val phone: String,
    val category: ServiceCategory,
    val verification: VerificationStatus,
    val source: String?,
    val lastVerifiedAt: Instant?,
) {
    /** Only verified entries with a verification date may be shown as verified. */
    val showAsVerified: Boolean get() = verification == VerificationStatus.VERIFIED && lastVerifiedAt != null
}

enum class FacilityType(val wireValue: String) {
    HOSPITAL("hospital"), CLINIC("clinic"), BLOOD_BANK("blood_bank"), PHARMACY("pharmacy"),
    TRAUMA_CENTRE("trauma_centre");

    companion object {
        fun fromWire(value: String?): FacilityType = entries.firstOrNull { it.wireValue == value } ?: CLINIC
    }
}

data class MedicalFacility(
    val id: String,
    val name: String,
    val address: String,
    val area: String?,
    val phone: String?,
    val type: FacilityType,
    val latitude: Double?,
    val longitude: Double?,
    val verification: VerificationStatus,
    val lastVerifiedAt: Instant?,
) {
    val showAsVerified: Boolean get() = verification == VerificationStatus.VERIFIED && lastVerifiedAt != null
}

enum class BloodGroup(val label: String) {
    A_POS("A+"), A_NEG("A-"), B_POS("B+"), B_NEG("B-"), AB_POS("AB+"), AB_NEG("AB-"), O_POS("O+"), O_NEG("O-");

    companion object {
        fun fromLabel(value: String?): BloodGroup? = entries.firstOrNull { it.label == value }
    }
}

enum class Urgency(val wireValue: String) {
    ROUTINE("routine"), URGENT("urgent"), CRITICAL("critical");

    companion object {
        fun fromWire(value: String?): Urgency = entries.firstOrNull { it.wireValue == value } ?: ROUTINE
    }
}

data class DonorProfile(
    val bloodGroup: BloodGroup,
    val area: String,
    val available: Boolean,
    val consentToContact: Boolean,
    val verification: VerificationStatus,
)

/** Anonymous search result: no name, phone, address or precise location. */
data class DonorMatch(
    val matchToken: String,
    val bloodGroup: BloodGroup,
    val area: String,
    val verified: Boolean,
)

data class BloodRequest(
    val id: String,
    val requesterUid: String,
    val bloodGroup: BloodGroup,
    val area: String,
    val urgency: Urgency,
    val facilityName: String?,
    val status: String,
    val createdAt: Instant?,
)
