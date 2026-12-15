package pk.safekarachi.app.feature.medical

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import pk.safekarachi.app.core.common.openUrl
import pk.safekarachi.app.core.designsystem.NoticeCard
import pk.safekarachi.app.core.designsystem.ScreenScaffold
import pk.safekarachi.app.core.designsystem.SecondaryButton
import pk.safekarachi.app.core.designsystem.StatusTone

/**
 * The app does not write its own medical instructions. It links to first-aid
 * guidance published by recognised organisations, which open in the browser.
 */
private val sources = listOf(
    "IFRC first aid (International Federation of Red Cross and Red Crescent)" to "https://www.ifrc.org/our-work/health-and-care/community-health/first-aid",
    "WHO emergency care" to "https://www.who.int/health-topics/emergency-care",
    "Rescue 1122 (Punjab Emergency Service) public guidance" to "https://rescue.gov.pk/",
)

@Composable
fun FirstAidScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    ScreenScaffold("First aid", onBack = onBack) {
        NoticeCard(
            "This is general information from official organisations, not medical advice. In an emergency, call for professional help first.",
            StatusTone.Warning,
        )
        sources.forEach { (label, url) -> SecondaryButton(label, { context.openUrl(url) }) }
        NoticeCard("These links need an internet connection. Links were chosen during development and must be reviewed before launch.", StatusTone.Info)
    }
}
