package pk.safekarachi.app.core.common

/**
 * Numbers bundled in the app for when the verified directory cannot load (for
 * example offline). They are CANDIDATES that must be confirmed with an
 * authoritative source before public launch (docs/emergency-directory-verification.md)
 * and are always shown with an "unverified" label. The verified list comes from
 * the admin-managed directory in Firestore.
 */
object FallbackNumbers {
    data class Entry(val label: String, val number: String)

    val entries = listOf(
        Entry("Police", "15"),
        Entry("Rescue", "1122"),
    )

    const val DISCLAIMER =
        "Built-in numbers, not yet verified by SAFE KARACHI. If a number does not connect, ask someone nearby for help."
}
