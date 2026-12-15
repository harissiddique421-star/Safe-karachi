package pk.safekarachi.domain.model

import java.time.Instant

enum class Relationship(val wireValue: String) {
    FAMILY("family"), FRIEND("friend"), COLLEAGUE("colleague"), NEIGHBOUR("neighbour"), OTHER("other");

    companion object {
        fun fromWire(value: String?): Relationship = entries.firstOrNull { it.wireValue == value } ?: OTHER
    }
}

/** Someone who receives my alerts (stored under my user document). */
data class TrustedContact(
    val contactUid: String,
    val displayName: String,
    val relationship: Relationship,
    val acceptedAt: Instant?,
)

/** Someone whose alerts I receive. */
data class ProtectedPerson(
    val ownerUid: String,
    val displayName: String,
    val relationship: Relationship,
)

data class Invite(
    val code: String,
    val relationship: Relationship,
    val createdAt: Instant?,
    val expiresAt: Instant,
    val status: String,
)

object InviteCodes {
    /** Unambiguous alphabet: no 0/O, 1/I/L. Matches the rules regex ^[A-Z2-9]+$. */
    const val ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
    const val LENGTH = 12

    fun isWellFormed(code: String): Boolean =
        code.length == LENGTH && code.all { it in ALPHABET }

    fun normalize(input: String): String =
        input.uppercase().filter { it.isLetterOrDigit() }
}
