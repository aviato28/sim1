package app.nook.ui.setup

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import app.nook.store.SettingsStore
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WizardFlowTest {
    @Test fun continueWalksEveryStepInOrder() {
        var s = WizardState()
        val seen = mutableListOf(s.step)
        while (!s.finished) { s = s.continueStep(); seen += s.step }
        assertEquals(
            listOf(WizardStep.WELCOME, WizardStep.BULB, WizardStep.GEYSER, WizardStep.TV, WizardStep.HOMEMATE, WizardStep.DONE),
            seen,
        )
        assertTrue(s.skipped.isEmpty())
        assertEquals(s, s.continueStep())
    }

    @Test fun skipAdvancesAndRecordsTheStep() {
        val s = WizardState().continueStep().skipStep()
        assertEquals(WizardStep.GEYSER, s.step)
        assertEquals(setOf(WizardStep.BULB), s.skipped)
    }

    @Test fun skippingWelcomeSkipsEverything() {
        val s = WizardState().skipStep()
        assertTrue(s.finished)
        assertEquals(setOf(WizardStep.BULB, WizardStep.GEYSER, WizardStep.TV, WizardStep.HOMEMATE), s.skipped)
    }

    @Test fun everyDeviceStepHasARoute() {
        WizardStep.entries.filter { it.brand != null }.forEach { assertTrue(it.route != null) }
        assertEquals("setup/tuya", WizardStep.HOMEMATE.route)
    }

    @Test fun firstRunFlagDefaultsToNotDoneAndPersists() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val store = SettingsStore(
                PreferenceDataStoreFactory.create(scope = scope) { File.createTempFile("wiz", ".preferences_pb").also { it.delete() } },
            )
            runBlocking {
                assertFalse(store.setupWizardDone.first())
                store.setSetupWizardDone(true)
                assertTrue(store.setupWizardDone.first())
                store.setSetupWizardDone(false)
                assertFalse(store.setupWizardDone.first())
            }
        } finally {
            scope.cancel()
        }
    }
}
