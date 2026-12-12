package app.aaps.ui.compose.overview.boost

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.htmlToAnnotatedString
import app.aaps.core.ui.compose.stringResource
import app.aaps.core.interfaces.overview.BoostV5Brake
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.ui.compose.LocalDecimalFormatter
import app.aaps.ui.UiStrings

/**
 * Identifies which tappable element opened an in-screen detail dialog.
 * PROFILE / TARGET / LOOP / INSULIN / CALCULATOR are hoisted navigation/bolus actions handled by
 * the host (Stage E) and are NOT represented here.
 */
enum class BoostV2Panel { IOB, DYNISF, TDD, V5, EXERCISE }

/**
 * Renders the detail dialog for the tapped [panel] (null → nothing shown).
 * Pure Compose — all content is built from [BoostUiState]; each dialog dismisses via [onDismiss].
 * Reproduces the content of the source `BoostOverviewV2Fragment` onClick handlers and `showV5Detail`.
 */
@Composable
fun BoostV2DetailDialog(
    panel: BoostV2Panel?,
    uiState: BoostUiState,
    onDismiss: () -> Unit
) {
    when (panel) {
        BoostV2Panel.IOB      -> IobDialog(uiState, onDismiss)
        BoostV2Panel.DYNISF   -> DynIsfDialog(uiState, onDismiss)
        BoostV2Panel.TDD      -> TddDialog(uiState, onDismiss)
        BoostV2Panel.V5       -> V5Dialog(uiState, onDismiss)
        BoostV2Panel.EXERCISE -> ExerciseDialog(uiState, onDismiss)
        null                  -> Unit
    }
}

@Composable
private fun IobDialog(s: BoostUiState, onDismiss: () -> Unit) {
    BoostOkDialog(
        title = stringResource(UiStrings.boost_v2_dialog_iob_title),
        message = buildString {
            appendLine("Total: ${s.iobTotal}")
            appendLine("Bolus: ${s.iobBolus}U")
            append("Basal: ${s.iobBasal}U")
        },
        onDismiss = onDismiss
    )
}

@Composable
private fun DynIsfDialog(s: BoostUiState, onDismiss: () -> Unit) {
    BoostOkDialog(
        title = stringResource(UiStrings.boost_v2_dialog_dynisf_title),
        message = buildString {
            appendLine("Dynamic ISF: ${withUnits(s.variableSensDisplay, s.glucoseUnits + "/U")}")   // glucose units per unit of insulin
            appendLine()
            appendLine("Algorithm inputs:")
            appendLine("  BG: ${withUnits(s.lastBgDisplay, s.glucoseUnits)}")
            appendLine("  TDD (weighted): ${s.tddWeighted}")
            if (s.insulinDivisor != "---") appendLine("  Insulin divisor: ${s.insulinDivisor}")
            appendLine()
            appendLine("TDD 7d avg: ${s.tdd7d}")
            append("TDD 24h: ${s.tdd24h}")
        },
        onDismiss = onDismiss
    )
}

@Composable
private fun TddDialog(s: BoostUiState, onDismiss: () -> Unit) {
    BoostOkDialog(
        title = stringResource(UiStrings.boost_v2_dialog_tdd_title),
        message = buildString {
            appendLine("oapsProfile.TDD: ${s.tddWeighted}")
            appendLine("TDD from debug: ${s.tddFromDebug}")
            appendLine("TDD 7d avg: ${s.tdd7d}")
            append("TDD 24h: ${s.tdd24h}")
            appendScriptDebug(s.scriptDebugText)
        },
        onDismiss = onDismiss
    )
}

@Composable
private fun V5Dialog(s: BoostUiState, onDismiss: () -> Unit) {
    val formatter = LocalDecimalFormatter.current
    BoostOkDialog(
        title = stringResource(UiStrings.boost_v2_dialog_v5_title),
        message = buildString {
            appendLine("State: ${s.v5State.label} (${s.v5State.verb}) · age ${s.v5AgeDisplay}")
            appendLine()
            appendLine("Meal score: ${s.v5ScoreDisplay}   (enter 0.44 · confirm 0.55)")
            appendLine("Action multiplier: ×${s.v5ActionMultDisplay}")
            appendLine("Aggression budget: ${s.v5BudgetDisplay}U")
            appendLine("Dose this cycle: ${s.v5DoseDisplay}U")
            appendLine()
            append("Brakes:")
            if (s.v5Brakes.isEmpty()) append("\n  none")
            else s.v5Brakes.forEach { append("\n  ${brakeLine(it, formatter)}") }
            appendLine()
            appendLine()
            append("Delta accel: ${s.deltaAccl}%")
            appendScriptDebug(s.scriptDebugText)
        },
        onDismiss = onDismiss
    )
}

@Composable
private fun ExerciseDialog(s: BoostUiState, onDismiss: () -> Unit) {
    BoostOkDialog(
        title = stringResource(UiStrings.boost_v2_dialog_exercise_title),
        message = buildString {
            appendLine("Current: ${s.activityDetail}")
            appendLine()
            appendLine("Exercise target: ${withUnits(s.targetBgDisplay, s.glucoseUnits)}")
            appendLine()
            append("Profile: ${s.profilePercentage}%")
            appendScriptDebug(s.scriptDebugText)
        },
        onDismiss = onDismiss
    )
}

/** Appends the glucose-unit suffix to a formatted value, unless it is the "---" placeholder. */
private fun withUnits(value: String, units: String): String =
    if (value == "---") value else "$value $units"

private fun brakeLine(b: BoostV5Brake, formatter: DecimalFormatter): String =
    if (b.isHard) "⛔ ${b.label} (hard disable)"
    else "${b.label}: ×${formatter.to2Decimal(b.factor)}"

/** Appends the "--- Script Debug ---" trailer used by the TDD / V5 / Exercise dialogs. */
private fun StringBuilder.appendScriptDebug(debug: String) {
    appendLine()
    appendLine()
    appendLine("--- Script Debug ---")
    append(debug.ifBlank { "(no debug output)" })
}

/**
 * Boost's long decision/debug dialogs need a bounded, scrolling body. A plain AlertDialog lets a
 * long message measure beyond the window and pushes its confirm button off-screen. The title and
 * OK stay fixed while only the text scrolls.
 */
@Composable
fun BoostOkDialog(
    title: String,
    message: String,
    onDismiss: () -> Unit
) {
    // A hand-rolled Dialog instead of AlertDialog: the M3 text slot caps the body well below any
    // heightIn we apply (the whole dialog wraps to ~55% of a 368x448 window and clips the lower
    // lines), so there is no way to give the body room inside AlertDialog. Here the Column is ours:
    // title and OK stay fixed, the message scrolls, and the cap keeps everything on a watch-size
    // window.
    //
    // The cap is measured in the APP window at the call site, NOT from LocalConfiguration /
    // LocalWindowInfo inside the Dialog lambda: the dialog's own configuration re-derives from its
    // wrap-content window, so capping from it feeds back (window shrinks -> cap shrinks -> window
    // shrinks) and collapses to ~130dp on a 448dp-high screen, clipping the lower lines again.
    // The whole Surface is bounded to 92% of the app content area, and the message takes the
    // remaining height as a non-filling weight, so the OK button is always on-screen and only the
    // message scrolls when the text needs more room than that.
    val appWindowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            usePlatformDefaultWidth = false
        )
    ) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = appWindowHeight * 0.92f)
                .padding(horizontal = 24.dp)
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { heading() }
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    text = message.htmlToAnnotatedString(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onDismiss) {
                    Text(stringResource(CoreUiStrings.ok))
                }
            }
        }
    }
}
