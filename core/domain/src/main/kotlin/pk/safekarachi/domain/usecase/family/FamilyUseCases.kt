package pk.safekarachi.domain.usecase.family

import pk.safekarachi.domain.model.InviteCodes
import pk.safekarachi.domain.model.ProtectedPerson
import pk.safekarachi.domain.repository.AuthRepository
import pk.safekarachi.domain.repository.FamilyRepository
import pk.safekarachi.domain.util.AppError
import pk.safekarachi.domain.util.Outcome
import javax.inject.Inject

class RedeemInviteUseCase @Inject constructor(
    private val auth: AuthRepository,
    private val family: FamilyRepository,
) {
    suspend operator fun invoke(rawCode: String, myDisplayName: String): Outcome<ProtectedPerson> {
        auth.currentUid() ?: return Outcome.Failure(AppError.NotSignedIn)
        val code = InviteCodes.normalize(rawCode)
        if (!InviteCodes.isWellFormed(code)) {
            return Outcome.Failure(AppError.Validation("Invite codes are ${InviteCodes.LENGTH} letters and numbers."))
        }
        val name = myDisplayName.trim()
        if (name.isEmpty() || name.length > 80) {
            return Outcome.Failure(AppError.Validation("Please enter your name (up to 80 characters)."))
        }
        return family.redeemInvite(code, name)
    }
}
