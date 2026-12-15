package pk.safekarachi.app

import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import pk.safekarachi.app.core.designsystem.CallButton
import pk.safekarachi.app.core.designsystem.SafeKarachiTheme
import pk.safekarachi.app.core.designsystem.SosButton
import pk.safekarachi.app.core.designsystem.StatusChip
import pk.safekarachi.app.core.designsystem.StatusTone

@RunWith(AndroidJUnit4::class)
class DesignSystemTest {
    @get:Rule val compose = createComposeRule()

    @Test fun sosButtonIsAccessibleAndClickable() {
        var pressed = false
        compose.setContent { SafeKarachiTheme { SosButton(onPress = { pressed = true }) } }
        compose.onNodeWithContentDescription("SOS", substring = true).assertHasClickAction().performClick()
        assertTrue(pressed)
    }

    @Test fun callButtonOnlyHandsNumberToDialerCallback() {
        var dialled: String? = null
        compose.setContent { SafeKarachiTheme { CallButton("Rescue", "1122", { dialled = it }) } }
        compose.onNodeWithContentDescription("Open dialer for Rescue, 1122").performClick()
        assertEquals("1122", dialled)
    }

    @Test fun statusChipShowsTextNotOnlyColour() {
        compose.setContent { SafeKarachiTheme { StatusChip("Not verified", StatusTone.Warning) } }
        compose.onNodeWithText("Not verified").assertExists()
    }
}
