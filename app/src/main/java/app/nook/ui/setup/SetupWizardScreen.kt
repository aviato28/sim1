package app.nook.ui.setup

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nook.devices.driver.SetupStatus
import app.nook.ui.components.OutlineButton
import app.nook.ui.theme.FrauncesFamily
import app.nook.ui.theme.NookColors
import app.nook.ui.theme.WordmarkStyle

private val WizardStateSaver = listSaver<WizardState, Int>(
    save = { listOf(it.step.ordinal) + it.skipped.map { s -> s.ordinal } },
    restore = { WizardState(WizardStep.entries[it[0]], it.drop(1).map { o -> WizardStep.entries[o] }.toSet()) },
)

/**
 * Thin frame around the existing setup screens: progress dots, title, a one-line "why", and
 * Continue / Skip. The step's own button opens the real setup screen through [onOpenRoute].
 */
@Composable
fun SetupWizardScreen(
    setupStatus: SetupStatus,
    onOpenRoute: (String) -> Unit,
    onFinish: () -> Unit,
) {
    var state by rememberSaveable(stateSaver = WizardStateSaver) { mutableStateOf(WizardState()) }
    val brand = state.step.brand
    val status = brand?.let { setupStatus.of(it).collectAsState().value }
    SetupWizardContent(
        state = state,
        status = status?.takeIf { it != SetupStatus.NOT_SET_UP },
        onAction = { state.step.route?.let(onOpenRoute) },
        onContinue = { if (state.finished) onFinish() else state = state.continueStep() },
        onSkip = { state = state.skipStep() },
    )
}

private class StepText(val title: String, val why: String, val action: String?)

private fun textFor(step: WizardStep) = when (step) {
    WizardStep.WELCOME -> StepText("Everything in your nook.", "A quick setup to link your devices. Takes a minute, and you can skip any step.", null)
    WizardStep.BULB -> StepText("Your bulb", "Nook finds your Philips WiZ bulb on the Wi-Fi so you can dim and colour it.", "Find bulb")
    WizardStep.GEYSER -> StepText("Your geyser", "Sign in to TP-Link so Nook can switch the Tapo plug and show watts and cost.", "Sign in to Tapo")
    WizardStep.TV -> StepText("Your TV", "Pair with the Google TV once, using the code it shows.", "Pair TV")
    WizardStep.HOMEMATE -> StepText("Fan and TV backlight", "Link your HomeMate IR blaster so Nook can run the fan and the backlight.", "Link HomeMate")
    WizardStep.DONE -> StepText("You're all set", "Skipped steps are always in Settings, under Devices & accounts, or Run setup again.", null)
}

@Composable
fun SetupWizardContent(
    state: WizardState,
    status: String?,
    onAction: () -> Unit,
    onContinue: () -> Unit,
    onSkip: () -> Unit,
) {
    val step = state.step
    val text = textFor(step)
    val done = status != null
    Column(
        Modifier.fillMaxSize().background(NookColors.Ground)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 24.dp, vertical = 16.dp),
    ) {
        Row(Modifier.fillMaxWidth().height(32.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            WizardStep.entries.forEach { s ->
                val active = s == step
                Box(
                    Modifier.padding(horizontal = 4.dp).size(if (active) 10.dp else 8.dp)
                        .background(
                            when {
                                active -> NookColors.Amber
                                s.ordinal < step.ordinal -> NookColors.Amber.copy(alpha = 0.5f)
                                else -> NookColors.Hairline
                            },
                            CircleShape,
                        ),
                )
            }
        }
        Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            if (step == WizardStep.WELCOME) {
                Text("Nook", style = WordmarkStyle.copy(fontSize = 56.sp))
                Spacer(Modifier.height(20.dp))
            }
            Text(
                text.title,
                style = if (step == WizardStep.WELCOME) {
                    MaterialTheme.typography.headlineMedium.copy(fontFamily = FrauncesFamily)
                } else {
                    MaterialTheme.typography.headlineMedium
                },
                color = NookColors.Text,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(12.dp))
            Text(text.why, style = MaterialTheme.typography.bodyLarge, color = NookColors.Muted, textAlign = TextAlign.Center)
            if (status != null) {
                Spacer(Modifier.height(16.dp))
                Text(status, style = MaterialTheme.typography.titleMedium, color = NookColors.Amber, textAlign = TextAlign.Center)
            }
        }
        val actionText = text.action
        if (actionText != null) {
            if (done) {
                ContinueButton("Continue", onContinue)
                Spacer(Modifier.height(10.dp))
                OutlineButton(actionText, onAction, Modifier.fillMaxWidth())
            } else {
                ContinueButton(actionText, onAction)
            }
        } else {
            ContinueButton(
                when (step) {
                    WizardStep.WELCOME -> "Let's go"
                    else -> "Open Nook"
                },
                onContinue,
            )
        }
        Box(Modifier.fillMaxWidth().height(52.dp), contentAlignment = Alignment.Center) {
            if (step != WizardStep.DONE) {
                TextButton(onClick = onSkip) {
                    Text(
                        if (step == WizardStep.WELCOME) "Skip setup" else "Skip",
                        style = MaterialTheme.typography.labelLarge, color = NookColors.Muted,
                    )
                }
            }
        }
    }
}

@Composable
private fun ContinueButton(label: String, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(52.dp).background(NookColors.Amber, CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = NookColors.Ground)
    }
}
