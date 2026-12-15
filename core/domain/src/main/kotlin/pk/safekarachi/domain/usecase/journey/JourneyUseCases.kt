package pk.safekarachi.domain.usecase.journey

import pk.safekarachi.domain.model.JourneyDraft
import pk.safekarachi.domain.repository.JourneyRepository
import pk.safekarachi.domain.util.AppClock
import pk.safekarachi.domain.util.AppError
import pk.safekarachi.domain.util.Outcome
import java.time.Duration
import javax.inject.Inject

class StartJourneyUseCase @Inject constructor(
    private val journeys: JourneyRepository,
    private val clock: AppClock,
) {
    suspend operator fun invoke(draft: JourneyDraft): Outcome<String> {
        val label = draft.destinationLabel.trim()
        if (label.isEmpty() || label.length > 120) {
            return Outcome.Failure(AppError.Validation("Enter a destination (up to 120 characters)."))
        }
        val untilArrival = Duration.between(clock.now(), draft.expectedArrivalAt)
        if (untilArrival < MIN_DURATION) {
            return Outcome.Failure(AppError.Validation("Expected arrival must be at least 5 minutes from now."))
        }
        if (untilArrival > MAX_DURATION) {
            return Outcome.Failure(AppError.Validation("Journeys can last up to 24 hours."))
        }
        if (draft.sharingContactIds.size > MAX_CONTACTS) {
            return Outcome.Failure(AppError.Validation("Choose up to $MAX_CONTACTS contacts."))
        }
        return journeys.start(draft.copy(destinationLabel = label))
    }

    companion object {
        val MIN_DURATION: Duration = Duration.ofMinutes(5)
        val MAX_DURATION: Duration = Duration.ofHours(24)
        const val MAX_CONTACTS = 10
    }
}
