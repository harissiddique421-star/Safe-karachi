package pk.safekarachi.app.core.designsystem

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Minimum touch target for emergency controls (larger than the 48dp guideline). */
val EmergencyTouchTarget = 56.dp

enum class StatusTone { Success, Warning, Info, Danger, Neutral }

private fun toneColors(tone: StatusTone): Pair<Color, Color> = when (tone) {
    StatusTone.Success -> SafeColors.Success.copy(alpha = 0.18f) to SafeColors.SuccessText
    StatusTone.Warning -> SafeColors.Warning.copy(alpha = 0.18f) to SafeColors.WarningText
    StatusTone.Info -> SafeColors.Info.copy(alpha = 0.18f) to SafeColors.InfoText
    StatusTone.Danger -> SafeColors.SosRed.copy(alpha = 0.22f) to Color(0xFFFF8A80)
    StatusTone.Neutral -> SafeColors.NavySurfaceHigh to SafeColors.TextSecondary
}

private fun toneIcon(tone: StatusTone): ImageVector = when (tone) {
    StatusTone.Success -> Icons.Filled.CheckCircle
    StatusTone.Warning -> Icons.Filled.Warning
    StatusTone.Danger -> Icons.Filled.ErrorOutline
    else -> Icons.Filled.Info
}

/** Status label that never relies on colour alone: always icon + text. */
@Composable
fun StatusChip(text: String, tone: StatusTone, modifier: Modifier = Modifier) {
    val (bg, fg) = toneColors(tone)
    Surface(color = bg, shape = RoundedCornerShape(50), modifier = modifier) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(toneIcon(tone), contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(text, color = fg, style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp))
        }
    }
}

/** Inline notice box for warnings and honest capability statements. */
@Composable
fun NoticeCard(text: String, tone: StatusTone, modifier: Modifier = Modifier, title: String? = null) {
    val (bg, fg) = toneColors(tone)
    Surface(color = bg, shape = MaterialTheme.shapes.medium, modifier = modifier.fillMaxWidth()) {
        Row(Modifier.padding(14.dp)) {
            Icon(toneIcon(tone), contentDescription = null, tint = fg)
            Spacer(Modifier.width(10.dp))
            Column {
                if (title != null) Text(title, color = fg, style = MaterialTheme.typography.titleMedium)
                Text(text, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
fun SectionCard(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }
}

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, loading: Boolean = false) {
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        modifier = modifier.fillMaxWidth().heightIn(min = EmergencyTouchTarget),
    ) {
        if (loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text(text)
    }
}

@Composable
fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    OutlinedButton(onClick = onClick, enabled = enabled, modifier = modifier.fillMaxWidth().heightIn(min = EmergencyTouchTarget)) {
        Text(text)
    }
}

@Composable
fun DangerButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(containerColor = SafeColors.SosRed, contentColor = SafeColors.OnSos),
        modifier = modifier.fillMaxWidth().heightIn(min = EmergencyTouchTarget),
    ) { Text(text, fontWeight = FontWeight.Bold) }
}

/** Large call button: opens the dialer, never places the call itself. */
@Composable
fun CallButton(label: String, number: String, onDial: (String) -> Unit, modifier: Modifier = Modifier) {
    Button(
        onClick = { onDial(number) },
        colors = ButtonDefaults.buttonColors(containerColor = SafeColors.Success, contentColor = Color.White),
        modifier = modifier.fillMaxWidth().heightIn(min = EmergencyTouchTarget)
            .semantics { contentDescription = "Open dialer for $label, $number" },
    ) {
        Icon(Icons.Filled.Call, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text("$label  $number")
    }
}

/** The big SOS control. Single tap starts a cancellable countdown. */
@Composable
fun SosButton(onPress: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(
        onClick = onPress,
        enabled = enabled,
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(containerColor = SafeColors.SosRed, contentColor = SafeColors.OnSos),
        elevation = ButtonDefaults.buttonElevation(defaultElevation = 6.dp),
        modifier = modifier.size(200.dp).semantics {
            role = Role.Button
            contentDescription = "SOS. Double tap to start the emergency countdown. You can cancel during the countdown."
        },
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("SOS", fontSize = 52.sp, fontWeight = FontWeight.Black)
            Text("Tap for help", fontSize = 15.sp)
        }
    }
}

@Composable
fun LoadingState(message: String = "Loading…", modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator()
        Spacer(Modifier.size(12.dp))
        Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun EmptyState(message: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Column(modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Filled.Inbox, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.size(8.dp))
        Text(message, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (action != null) { Spacer(Modifier.size(12.dp)); action() }
    }
}

@Composable
fun ErrorState(message: String, onRetry: (() -> Unit)?, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = SafeColors.SosRed)
        Spacer(Modifier.size(8.dp))
        Text(message, textAlign = TextAlign.Center)
        if (onRetry != null) { Spacer(Modifier.size(12.dp)); SecondaryButton("Try again", onRetry) }
    }
}

@Composable
fun FullScreenMessage(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) { content() }
}
