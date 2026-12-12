package app.aaps.ui.compose.overview.boost

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aaps.core.interfaces.resources.TextRefIdRegistry
import app.aaps.core.ui.CoreUiStringIds
import app.aaps.ui.UiStringIds
import app.aaps.ui.compose.testing.AapsScreenFixture
import app.aaps.ui.compose.testing.setAapsContent
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class BoostV2InteractionTest {

    @get:Rule
    val compose = createComposeRule()

    private val fixture = AapsScreenFixture()

    @Before
    fun setUp() {
        TextRefIdRegistry.register("ui") { name -> UiStringIds.idOf(name) }
        TextRefIdRegistry.register("coreUi") { name -> CoreUiStringIds.idOf(name) }
    }

    @Test
    fun v5DialogKeepsDebugTextBeyondOldTwoThousandCharacterCutoff() {
        val ending = "V5_DEBUG_COMPLETE_END_MARKER"
        val debug = "x".repeat(2_400) + "\n" + ending

        compose.setAapsContent(fixture) {
            BoostV2DetailDialog(
                panel = BoostV2Panel.V5,
                uiState = BoostUiState(scriptDebugText = debug),
                onDismiss = {}
            )
        }

        // The whole message is composed into one Text even when it must scroll; this fails if the
        // UI layer silently truncates the debug payload at its old 2000-character limit.
        compose.onNodeWithText("Boost decision", substring = false).assertIsDisplayed()
        compose.onNodeWithText(ending, substring = true).assertExists()
    }

    @Test
    fun topBarHasNoBackArrowTheLeaveFlowIsSystemBackAndTheDrawer() {
        compose.setAapsContent(fixture) {
            BoostV2Screen(
                uiState = BoostUiState(),
                pumpStatus = "",
                actions = BoostActionsState(),
                onBack = {}
            )
        }

        // The top bar carries no back arrow anymore: leaving is the system back gesture/key (host
        // leave-confirmation) or the drawer menu. The screen must not offer an arrow to tap.
        assertThat(compose.onAllNodesWithContentDescription("Back").fetchSemanticsNodes()).isEmpty()
    }

    @Test
    fun leaveConfirmationCancelDoesNotConfirm() {
        var confirms = 0
        var dismisses = 0
        compose.setAapsContent(fixture) {
            BoostLeaveConfirmation(
                onConfirm = { confirms++ },
                onDismiss = { dismisses++ }
            )
        }

        compose.onNodeWithText("Cancel").performClick()

        assertThat(confirms).isEqualTo(0)
        assertThat(dismisses).isEqualTo(1)
    }

    @Test
    fun leaveConfirmationConfirmUsesExplicitConfirmLabel() {
        var confirms = 0
        compose.setAapsContent(fixture) {
            BoostLeaveConfirmation(onConfirm = { confirms++ }, onDismiss = {})
        }

        compose.onNodeWithText("Leave Boost page?").assertIsDisplayed()
        compose.onNodeWithText("Confirm").performClick()

        assertThat(confirms).isEqualTo(1)
    }

    @Test
    fun leaveConfirmationIgnoresAFastSecondConfirmTap() {
        var confirms = 0
        compose.setAapsContent(fixture) {
            BoostLeaveConfirmation(onConfirm = { confirms++ }, onDismiss = {})
        }

        compose.onNodeWithText("Confirm").performClick()
        compose.onNodeWithText("Confirm").performClick()

        assertThat(confirms).isEqualTo(1)
    }
}
