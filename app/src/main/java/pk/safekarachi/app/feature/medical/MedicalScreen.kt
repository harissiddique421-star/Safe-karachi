package pk.safekarachi.app.feature.medical

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import pk.safekarachi.app.core.common.FallbackNumbers
import pk.safekarachi.app.core.common.openDialer
import pk.safekarachi.app.core.designsystem.CallButton
import pk.safekarachi.app.core.designsystem.DangerButton
import pk.safekarachi.app.core.designsystem.NoticeCard
import pk.safekarachi.app.core.designsystem.ScreenScaffold
import pk.safekarachi.app.core.designsystem.SecondaryButton
import pk.safekarachi.app.core.designsystem.SectionCard
import pk.safekarachi.app.core.designsystem.StatusTone

@Composable
fun MedicalScreen(onSos: () -> Unit, onDirectory: () -> Unit, onBlood: () -> Unit, onFirstAid: () -> Unit) {
    val context = LocalContext.current
    ScreenScaffold("Medical help") {
        NoticeCard(
            "SAFE KARACHI does not give medical advice and does not dispatch ambulances. In a medical emergency, call an ambulance or rescue service and alert your family.",
            StatusTone.Warning,
        )
        DangerButton("Medical SOS to my family", onSos)
        SectionCard("Call for help", subtitle = FallbackNumbers.DISCLAIMER) {
            FallbackNumbers.entries.forEach { CallButton(it.label, it.number, { n -> context.openDialer(n) }) }
            Text("For more numbers and their verification status, open the emergency directory.", style = MaterialTheme.typography.bodySmall)
        }
        SecondaryButton("Emergency directory and hospitals", onDirectory)
        SecondaryButton("Blood donors and requests", onBlood)
        SecondaryButton("First aid guidance (official sources)", onFirstAid)
    }
}
