package app.aaps.plugins.aps.compose

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.aaps.core.interfaces.aps.APS
import app.aaps.core.interfaces.aps.RT
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.plugins.aps.ApsStrings
import app.aaps.plugins.aps.events.EventOpenAPSUpdateGui
import app.aaps.plugins.aps.events.EventResetOpenAPSGui
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Integration test for the thin [OpenAPSComposeContent.Render] glue: it builds the real
 * [OpenAPSViewModel] from mocked collaborators and hands its state to [OpenAPSScreen].
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class OpenAPSComposeContentTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun render_showsNoLoopResult_whenNoApsResultAndNoSuggested() {
        val apsPlugin = mock<APS> { whenever(it.lastAPSResult).thenReturn(null) }
        val rxBus = mock<RxBus> {
            whenever(it.toFlow(EventOpenAPSUpdateGui::class)).thenReturn(emptyFlow())
            whenever(it.toFlow(EventResetOpenAPSGui::class)).thenReturn(emptyFlow())
        }
        val rh = mock<ResourceHelper> { whenever(it.gs(ApsStrings.openapsma_no_loop_result)).thenReturn("No loop result yet") }
        val content = OpenAPSComposeContent(apsPlugin, rxBus, rh, mock<DateUtil>())

        compose.setContent {
            MaterialTheme {
                content.Render(setToolbarConfig = {}, onNavigateBack = {}, onSettings = null)
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("No loop result yet").assertIsDisplayed()
    }

    @Test
    fun render_showsTheNsSuggestedResult_onClientWithoutApsResult() {
        val apsPlugin = mock<APS> { whenever(it.lastAPSResult).thenReturn(null) }
        val rxBus = mock<RxBus> {
            whenever(it.toFlow(EventOpenAPSUpdateGui::class)).thenReturn(emptyFlow())
            whenever(it.toFlow(EventResetOpenAPSGui::class)).thenReturn(emptyFlow())
        }
        val rh = mock<ResourceHelper> { whenever(it.gs(any<TextRef>())).thenReturn("") }
        val content = OpenAPSComposeContent(
            apsPlugin, rxBus, rh, mock<DateUtil>(),
            suggestedProvider = {
                RT(
                    runningDynamicIsf = false,
                    reason = StringBuilder("COB: 0; autocfg=applied=1; sleep=AWAKE; "),
                    eventualBG = 6.1,
                    targetBG = 5.6
                )
            }
        )

        compose.setContent {
            MaterialTheme {
                content.Render(setToolbarConfig = {}, onNavigateBack = {}, onSettings = null)
            }
        }
        compose.waitForIdle()

        // The NS-synced suggested RT stands in for the engine result: reason text and result rows show.
        compose.onNodeWithText("COB: 0; autocfg=applied=1; sleep=AWAKE; ", substring = true).assertExists()
    }
}
