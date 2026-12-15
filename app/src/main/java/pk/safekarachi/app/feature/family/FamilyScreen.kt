package pk.safekarachi.app.feature.family

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import pk.safekarachi.app.core.common.UiState
import pk.safekarachi.app.core.common.UiStateContent
import pk.safekarachi.app.core.common.userMessage
import pk.safekarachi.app.core.designsystem.NoticeCard
import pk.safekarachi.app.core.designsystem.PrimaryButton
import pk.safekarachi.app.core.designsystem.ScreenScaffold
import pk.safekarachi.app.core.designsystem.SecondaryButton
import pk.safekarachi.app.core.designsystem.SectionCard
import pk.safekarachi.app.core.designsystem.StatusChip
import pk.safekarachi.app.core.designsystem.StatusTone
import pk.safekarachi.app.feature.sos.display
import pk.safekarachi.domain.model.Invite
import pk.safekarachi.domain.model.InviteCodes
import pk.safekarachi.domain.model.ProtectedPerson
import pk.safekarachi.domain.model.Relationship
import pk.safekarachi.domain.model.TrustedContact
import pk.safekarachi.domain.repository.AuthRepository
import pk.safekarachi.domain.repository.FamilyRepository
import pk.safekarachi.domain.repository.ProfileRepository
import pk.safekarachi.domain.usecase.family.RedeemInviteUseCase
import pk.safekarachi.domain.util.Outcome
import javax.inject.Inject

data class FamilyActionState(
    val busy: Boolean = false,
    val invite: Invite? = null,
    val message: String? = null,
    val error: String? = null,
)

@HiltViewModel
class FamilyViewModel @Inject constructor(
    auth: AuthRepository,
    profile: ProfileRepository,
    private val family: FamilyRepository,
    private val redeem: RedeemInviteUseCase,
) : ViewModel() {
    private val uid = auth.currentUid().orEmpty()

    val contacts: StateFlow<UiState<List<TrustedContact>>> = family.observeMyContacts(uid)
        .map { if (it.isEmpty()) UiState.Empty("No trusted contacts yet. Share an invite code with someone you trust.") else UiState.Success(it) }
        .catch { emit(UiState.Error("Could not load your contacts.")) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState.Loading)

    val protecting: StateFlow<UiState<List<ProtectedPerson>>> = family.observePeopleITrustFor(uid)
        .map { if (it.isEmpty()) UiState.Empty("You are not receiving anyone's alerts yet.") else UiState.Success(it) }
        .catch { emit(UiState.Error("Could not load this list.")) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState.Loading)

    private val myName = profile.observeProfile(uid).map { it?.displayName.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")

    private val _action = MutableStateFlow(FamilyActionState())
    val action: StateFlow<FamilyActionState> = _action.asStateFlow()

    private fun run(block: suspend () -> Outcome<*>, success: (Any?) -> FamilyActionState) {
        if (_action.value.busy) return
        _action.update { it.copy(busy = true, error = null, message = null) }
        viewModelScope.launch {
            _action.value = when (val r = block()) {
                is Outcome.Success -> success(r.value).copy(busy = false)
                is Outcome.Failure -> _action.value.copy(busy = false, error = r.error.userMessage())
            }
        }
    }

    fun createInvite(relationship: Relationship) =
        run({ family.createInvite(relationship) }) { FamilyActionState(invite = it as Invite) }

    fun redeem(code: String, name: String) =
        run({ redeem.invoke(code, name.ifBlank { myName.value }) }) {
            val person = it as ProtectedPerson
            FamilyActionState(message = "You will now receive SOS alerts from ${person.displayName}.")
        }

    fun removeContact(contactUid: String) =
        run({ family.removeContact(contactUid) }) { FamilyActionState(message = "Contact removed. They will no longer receive your alerts.") }

    fun stopProtecting(ownerUid: String) =
        run({ family.stopProtecting(ownerUid) }) { FamilyActionState(message = "You will no longer receive this person's alerts.") }

    fun block(uid: String) =
        run({ family.blockUser(uid) }) { FamilyActionState(message = "Blocked. This person cannot add you again.") }

    fun clearMessages() = _action.update { it.copy(message = null, error = null) }
}

private fun Relationship.label() = when (this) {
    Relationship.FAMILY -> "Family"
    Relationship.FRIEND -> "Friend"
    Relationship.COLLEAGUE -> "Colleague"
    Relationship.NEIGHBOUR -> "Neighbour"
    Relationship.OTHER -> "Other"
}

private sealed interface Confirm {
    data class Remove(val c: TrustedContact) : Confirm
    data class Stop(val p: ProtectedPerson) : Confirm
    data class Block(val uid: String, val name: String) : Confirm
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FamilyScreen(viewModel: FamilyViewModel = hiltViewModel()) {
    val contacts by viewModel.contacts.collectAsStateWithLifecycle()
    val protecting by viewModel.protecting.collectAsStateWithLifecycle()
    val action by viewModel.action.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var relationship by rememberSaveable { mutableStateOf(Relationship.FAMILY) }
    var code by rememberSaveable { mutableStateOf("") }
    var confirm by remember { mutableStateOf<Confirm?>(null) }

    ScreenScaffold("Family circle") {
        NoticeCard(
            "Only people who accept your invite code receive your SOS alerts. Nobody can see your location unless you have an active SOS or choose to share a journey with them.",
            StatusTone.Info,
        )
        action.error?.let { NoticeCard(it, StatusTone.Danger) }
        action.message?.let { NoticeCard(it, StatusTone.Success) }

        SectionCard("My trusted contacts", subtitle = "These people receive your SOS alerts.") {
            UiStateContent(contacts) { list ->
                list.forEach { c ->
                    Text(c.displayName, style = MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatusChip(c.relationship.label(), StatusTone.Neutral)
                        StatusChip("Accepted ${c.acceptedAt.display()}", StatusTone.Success)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { confirm = Confirm.Remove(c) }) { Text("Remove") }
                        TextButton(onClick = { confirm = Confirm.Block(c.contactUid, c.displayName) }) { Text("Block") }
                    }
                }
            }
        }

        SectionCard("Invite someone", subtitle = "Create a one-time code. It expires in 48 hours.") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Relationship.entries.forEach { r ->
                    FilterChip(selected = relationship == r, onClick = { relationship = r }, label = { Text(r.label()) })
                }
            }
            PrimaryButton("Create invite code", { viewModel.createInvite(relationship) }, loading = action.busy)
            action.invite?.let { invite ->
                Text(invite.code.chunked(4).joinToString("-"), style = MaterialTheme.typography.headlineSmall)
                Text("Expires ${invite.expiresAt.display()}", style = MaterialTheme.typography.bodySmall)
                SecondaryButton("Share code", {
                    val text = "Add me as a trusted contact on SAFE KARACHI. Open the app, go to Family, and enter this code: ${invite.code}. It expires in 48 hours."
                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share invite"))
                })
            }
        }

        SectionCard("Enter a code", subtitle = "Accept someone's invite to receive their SOS alerts.") {
            OutlinedTextField(
                value = code,
                onValueChange = { code = InviteCodes.normalize(it).take(InviteCodes.LENGTH) },
                label = { Text("Invite code") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
            )
            PrimaryButton("Accept invite", { viewModel.redeem(code, "") }, enabled = code.length == InviteCodes.LENGTH, loading = action.busy)
        }

        SectionCard("People I protect", subtitle = "You receive SOS alerts from these people.") {
            UiStateContent(protecting) { list ->
                list.forEach { p ->
                    Text(p.displayName, style = MaterialTheme.typography.titleSmall)
                    StatusChip(p.relationship.label(), StatusTone.Neutral)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { confirm = Confirm.Stop(p) }) { Text("Stop receiving alerts") }
                        TextButton(onClick = { confirm = Confirm.Block(p.ownerUid, p.displayName) }) { Text("Block") }
                    }
                }
            }
        }
    }

    confirm?.let { c ->
        val (title, body) = when (c) {
            is Confirm.Remove -> "Remove ${c.c.displayName}?" to "They will stop receiving your SOS alerts."
            is Confirm.Stop -> "Stop protecting ${c.p.displayName}?" to "You will stop receiving their SOS alerts."
            is Confirm.Block -> "Block ${c.name}?" to "This removes the connection in both directions and stops them adding you again."
        }
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(title) },
            text = { Text(body) },
            confirmButton = {
                TextButton(onClick = {
                    when (c) {
                        is Confirm.Remove -> viewModel.removeContact(c.c.contactUid)
                        is Confirm.Stop -> viewModel.stopProtecting(c.p.ownerUid)
                        is Confirm.Block -> viewModel.block(c.uid)
                    }
                    confirm = null
                }) { Text("Confirm") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Keep") } },
        )
    }
}
