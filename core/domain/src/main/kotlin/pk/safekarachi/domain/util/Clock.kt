package pk.safekarachi.domain.util

import java.time.Instant
import java.util.UUID

/** Injectable time source so use cases are testable. */
fun interface AppClock {
    fun now(): Instant
}

fun interface IdGenerator {
    fun newId(): String

    companion object {
        val Random = IdGenerator { UUID.randomUUID().toString() }
    }
}
