package pk.safekarachi.domain.usecase.sos

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import pk.safekarachi.domain.model.SecuritySettings

/**
 * Countdown shown after the SOS button is pressed. Emits the remaining
 * seconds, ending with 0. The collector cancels the flow to cancel the SOS.
 */
object SosCountdown {
    fun ticks(seconds: Int): Flow<Int> = flow {
        val total = seconds.coerceIn(SecuritySettings.COUNTDOWN_RANGE)
        for (remaining in total downTo 1) {
            emit(remaining)
            delay(1_000)
        }
        emit(0)
    }
}
