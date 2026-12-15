package pk.safekarachi.app.feature.medical

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
import pk.safekarachi.domain.model.BloodGroup
import pk.safekarachi.domain.model.BloodRequest
import pk.safekarachi.domain.model.DonorMatch
import pk.safekarachi.domain.model.DonorProfile
import pk.safekarachi.domain.model.Urgency
import pk.safekarachi.domain.model.VerificationStatus
import pk.safekarachi.domain.repository.AuthRepository
import pk.safekarachi.domain.repository.BloodRepository
import pk.safekarachi.domain.util.Outcome
import javax.inject.Inject

@HiltViewModel
class BloodViewModel @Inject constructor(
    auth: AuthRepository,
    private val blood: BloodRepository,
) : ViewModel() {
    private val uid = auth.currentUid().orEmpty()

    /** null inside Success means "not registered". */
    val donor: StateFlow<UiState<DonorProfile?>> = blood.observeMyDonorProfile(uid)
        .map { UiState.Success(it) as UiState<DonorProfile?> }
        .catch { emit(UiState.Error("Could not load your donor profile.")) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState.Loading)

    val myRequests: StateFlow<UiState<List<BloodRequest>>> = blood.observeMyRequests(uid)
        .map { if (it.isEmpty()) UiState.Empty("You have not made any blood requests.") else UiState.Success(it) }
        .catch { emit(UiState.Error("Could not load your requests.")) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState.Loading)

    val community: StateFlow<UiState<List<BloodRequest>>> = blood.observeApprovedRequests()
        .map { r ->
            when (r) {
                is Outcome.Failure -> UiState.Error(r.error.userMessage())
                is Outcome.Success -> r.value.filter { it.requesterUid != uid }
                    .let { if (it.isEmpty()) UiState.Empty("No reviewed blood requests right now.") else UiState.Success(it) }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState.Loading)

    private val _matches = MutableStateFlow<UiState<List<DonorMatch>>?>(null)
    val matches = _matches.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    private val _message = MutableStateFlow<Pair<String, Boolean>?>(null)
    /** Text plus whether it is an error. */
    val message = _message.asStateFlow()

    private fun act(success: String, block: suspend () -> Outcome<*>) {
        if (_busy.value) return
        _busy.value = true; _message.value = null
        viewModelScope.launch {
            _message.value = when (val r = block()) {
                is Outcome.Success -> success to false
                is Outcome.Failure -> r.error.userMessage() to true
            }
            _busy.value = false
        }
    }

    fun saveDonor(group: BloodGroup, area: String, available: Boolean, consent: Boolean) {
        if (!consent) { _message.value = "Please agree to be contacted before registering." to true; return }
        if (area.isBlank()) { _message.value = "Enter your area (e.g. Gulshan-e-Iqbal)." to true; return }
        act("Saved. Verification is done by the SAFE KARACHI team.") {
            blood.saveDonorProfile(DonorProfile(group, area.trim().take(60), available, consent, VerificationStatus.PENDING))
        }
    }

    fun deleteDonor() = act("Your donor profile was deleted.") { blood.deleteDonorProfile() }

    fun submitRequest(group: BloodGroup, area: String, urgency: Urgency, facility: String) {
        if (area.isBlank()) { _message.value = "Enter the area where blood is needed." to true; return }
        act("Request submitted. It will be visible to others after review.") {
            blood.submitRequest(group, area.trim().take(60), urgency, facility.take(120))
        }
    }

    fun search(group: BloodGroup, area: String) {
        _matches.value = UiState.Loading
        viewModelScope.launch {
            _matches.value = when (val r = blood.searchDonors(group, area.trim())) {
                is Outcome.Failure -> UiState.Error(r.error.userMessage())
                is Outcome.Success -> if (r.value.isEmpty()) UiState.Empty("No available donors found for this group and area.") else UiState.Success(r.value)
            }
        }
    }

    fun requestContact(match: DonorMatch, requestId: String) =
        act("Request sent. The donor decides whether to share their contact details with you. No reply does not mean anything is wrong.") {
            blood.requestContact(match.matchToken, requestId)
        }

    /** targetType and reason values must match the abuseReports rules. */
    fun report(request: BloodRequest, reason: String) =
        act("Thank you. The request was reported for review.") { blood.report("blood_request", request.id, reason, null) }
}

private fun Urgency.label() = when (this) {
    Urgency.ROUTINE -> "Routine"
    Urgency.URGENT -> "Urgent"
    Urgency.CRITICAL -> "Critical"
}

private fun statusLabel(status: String): Pair<String, StatusTone> = when (status) {
    "approved" -> "Visible to others" to StatusTone.Success
    "pending_verification" -> "Waiting for review" to StatusTone.Warning
    "rejected" -> "Not approved" to StatusTone.Danger
    "fulfilled" -> "Fulfilled" to StatusTone.Success
    "cancelled" -> "Cancelled" to StatusTone.Neutral
    else -> status to StatusTone.Neutral
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GroupPicker(selected: BloodGroup, onSelect: (BloodGroup) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BloodGroup.entries.forEach { g -> FilterChip(selected = g == selected, onClick = { onSelect(g) }, label = { Text(g.label) }) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BloodScreen(onBack: () -> Unit, viewModel: BloodViewModel = hiltViewModel()) {
    val donor by viewModel.donor.collectAsStateWithLifecycle()
    val myRequests by viewModel.myRequests.collectAsStateWithLifecycle()
    val community by viewModel.community.collectAsStateWithLifecycle()
    val matches by viewModel.matches.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()

    var dGroup by rememberSaveable { mutableStateOf(BloodGroup.O_POS) }
    var dArea by rememberSaveable { mutableStateOf("") }
    var dAvailable by rememberSaveable { mutableStateOf(true) }
    var dConsent by rememberSaveable { mutableStateOf(false) }
    var rGroup by rememberSaveable { mutableStateOf(BloodGroup.O_POS) }
    var rArea by rememberSaveable { mutableStateOf("") }
    var rUrgency by rememberSaveable { mutableStateOf(Urgency.URGENT) }
    var rFacility by rememberSaveable { mutableStateOf("") }
    var chosenRequest by rememberSaveable { mutableStateOf<String?>(null) }
    var reporting by remember { mutableStateOf<BloodRequest?>(null) }

    LaunchedEffect(donor) {
        (donor as? UiState.Success)?.data?.let { d ->
            dGroup = d.bloodGroup; dArea = d.area; dAvailable = d.available; dConsent = d.consentToContact
        }
    }

    ScreenScaffold("Blood donors", onBack = onBack) {
        NoticeCard(
            "SAFE KARACHI only connects people. It does not check whether a donor is medically suitable. Blood must be screened and cross-matched by a hospital or licensed blood bank.",
            StatusTone.Warning,
        )
        message?.let { (text, isError) -> NoticeCard(text, if (isError) StatusTone.Danger else StatusTone.Success) }

        SectionCard("My donor profile", subtitle = "Searchers see only your blood group, area and verification. Your name and phone are never shown in search.") {
            UiStateContent(donor) { profile ->
                if (profile != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatusChip(if (profile.verification == VerificationStatus.VERIFIED) "Verified donor" else "Not verified yet",
                            if (profile.verification == VerificationStatus.VERIFIED) StatusTone.Success else StatusTone.Warning)
                        StatusChip(if (profile.available) "Available" else "Not available", if (profile.available) StatusTone.Info else StatusTone.Neutral)
                    }
                }
                GroupPicker(dGroup) { dGroup = it }
                OutlinedTextField(dArea, { dArea = it.take(60) }, label = { Text("Area (not your full address)") }, singleLine = true)
                Row(verticalAlignment = Alignment.CenterVertically) { Switch(dAvailable, { dAvailable = it }); Text("  Available to donate") }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(dConsent, { dConsent = it })
                    Text("I agree that people with a reviewed blood request may ask to contact me. I choose each time whether to share my details.")
                }
                PrimaryButton(if (profile == null) "Register as donor" else "Save changes", { viewModel.saveDonor(dGroup, dArea, dAvailable, dConsent) }, loading = busy)
                if (profile != null) TextButton(onClick = viewModel::deleteDonor) { Text("Delete my donor profile") }
            }
        }

        SectionCard("Request blood", subtitle = "Requests are reviewed before others can see them.") {
            GroupPicker(rGroup) { rGroup = it }
            OutlinedTextField(rArea, { rArea = it.take(60) }, label = { Text("Area") }, singleLine = true)
            OutlinedTextField(rFacility, { rFacility = it.take(120) }, label = { Text("Hospital or blood bank (optional)") }, singleLine = true)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Urgency.entries.forEach { u -> FilterChip(selected = u == rUrgency, onClick = { rUrgency = u }, label = { Text(u.label()) }) }
            }
            Text("Do not include patient names or medical details.", style = MaterialTheme.typography.bodySmall)
            PrimaryButton("Submit request", { viewModel.submitRequest(rGroup, rArea, rUrgency, rFacility) }, loading = busy)
        }

        SectionCard("My requests") {
            UiStateContent(myRequests) { list ->
                list.forEach { r ->
                    val (label, tone) = statusLabel(r.status)
                    Text("${r.bloodGroup.label} · ${r.area} · ${r.urgency.label()}", style = MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatusChip(label, tone)
                        if (r.status == "approved") FilterChip(selected = chosenRequest == r.id, onClick = { chosenRequest = r.id }, label = { Text("Use for donor search") })
                    }
                }
            }
        }

        SectionCard("Find donors", subtitle = "Choose one of your reviewed requests above before contacting a donor.") {
            SecondaryButton("Search ${rGroup.label} donors in ${rArea.ifBlank { "any area" }}", { viewModel.search(rGroup, rArea) })
            matches?.let { m ->
                UiStateContent(m) { list ->
                    list.forEach { d ->
                        Text("${d.bloodGroup.label} donor · ${d.area}", style = MaterialTheme.typography.titleSmall)
                        StatusChip(if (d.verified) "Verified donor" else "Not verified", if (d.verified) StatusTone.Success else StatusTone.Warning)
                        SecondaryButton("Ask to contact", { chosenRequest?.let { viewModel.requestContact(d, it) } }, enabled = chosenRequest != null && !busy)
                    }
                }
            }
        }

        SectionCard("Requests from others", subtitle = "Reviewed requests only. Report anything that looks wrong.") {
            UiStateContent(community) { list ->
                list.forEach { r ->
                    Text("${r.bloodGroup.label} needed · ${r.area}", style = MaterialTheme.typography.titleSmall)
                    Text("${r.urgency.label()} · ${r.facilityName ?: "Facility not given"} · ${r.createdAt.display()}", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { reporting = r }) { Text("Report") }
                }
            }
        }
    }

    reporting?.let { r ->
        AlertDialog(
            onDismissRequest = { reporting = null },
            title = { Text("Why are you reporting this?") },
            text = {
                Column {
                    reportReasons.forEach { (wire, label) ->
                        TextButton(onClick = { viewModel.report(r, wire); reporting = null }) { Text(label) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { reporting = null }) { Text("Cancel") } },
        )
    }
}

private val reportReasons = listOf(
    "fraud" to "Asking for money or looks like a scam",
    "spam" to "Spam or duplicate",
    "wrong_information" to "Wrong or misleading information",
    "harassment" to "Harassment",
    "other" to "Something else",
)
