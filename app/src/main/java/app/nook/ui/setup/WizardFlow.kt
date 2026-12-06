package app.nook.ui.setup

import app.nook.devices.driver.Brand

/** The first-run setup wizard's steps, in order. */
enum class WizardStep(val brand: Brand?, val route: String?) {
    WELCOME(null, null),
    BULB(Brand.WIZ, WizardRoutes.WIZ),
    GEYSER(Brand.TAPO, WizardRoutes.TAPO),
    TV(Brand.GOOGLE_TV, WizardRoutes.TV),
    HOMEMATE(Brand.TUYA_IR, WizardRoutes.TUYA),
    DONE(null, null),
}

object WizardRoutes {
    const val WIZARD = "setup/wizard"
    const val WIZ = "setup/wiz"
    const val TAPO = "setup/tapo"
    const val TV = "setup/tv"

    /** Added by the HomeMate step; may not exist on every branch, so navigation to it is guarded. */
    const val TUYA = "setup/tuya"
}

/**
 * Where the wizard is. Pure, so sequencing and skipping are unit-tested. "Continue" and "Skip"
 * both move to the next step; skipping also records the step. Skipping on the welcome screen
 * skips the whole wizard and goes straight to [WizardStep.DONE].
 */
data class WizardState(
    val step: WizardStep = WizardStep.WELCOME,
    val skipped: Set<WizardStep> = emptySet(),
) {
    val finished: Boolean get() = step == WizardStep.DONE

    /** Index among all steps, for the progress dots. */
    val position: Int get() = step.ordinal

    fun continueStep(): WizardState = if (finished) this else copy(step = next(step))

    fun skipStep(): WizardState = when (step) {
        WizardStep.DONE -> this
        WizardStep.WELCOME -> copy(
            step = WizardStep.DONE,
            skipped = skipped + WizardStep.entries.filter { it.brand != null },
        )
        else -> copy(step = next(step), skipped = skipped + step)
    }

    private fun next(s: WizardStep): WizardStep = WizardStep.entries[(s.ordinal + 1).coerceAtMost(WizardStep.entries.lastIndex)]
}
