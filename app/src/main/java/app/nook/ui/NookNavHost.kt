package app.nook.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.nook.AppContainer
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavType
import androidx.navigation.navArgument
import app.nook.devices.Device
import app.nook.ui.bulb.BulbScreen
import app.nook.ui.geyser.GeyserScreen
import app.nook.ui.setup.SetupWizardScreen
import app.nook.ui.setup.TapoSetupScreen
import app.nook.ui.setup.WizardRoutes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import kotlinx.coroutines.flow.first
import app.nook.ui.setup.TuyaSetupScreen
import app.nook.ui.setup.TvSetupScreen
import app.nook.ui.setup.WizSetupScreen
import app.nook.ui.tv.TvScreen
import kotlinx.coroutines.launch
import app.nook.ui.home.HomeScreen
import app.nook.ui.home.HomeViewModel
import app.nook.ui.settings.SettingsScreen
import app.nook.ui.settings.SettingsViewModel
import app.nook.ui.theme.NookColors
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box

private const val HOME = "home"
private const val SETTINGS = "settings"
private const val DEVICE_ID = "deviceId"
private const val BULB = "bulb/{$DEVICE_ID}"
private const val GEYSER = "geyser/{$DEVICE_ID}"
private const val TV = "tv/{$DEVICE_ID}"
private const val SETUP_WIZ = "setup/wiz"
private const val SETUP_TAPO = "setup/tapo"
private const val SETUP_TV = "setup/tv"
private const val SETUP_TUYA = "setup/tuya"

@Composable
fun NookNavHost(container: AppContainer) {
    val nav = rememberNavController()
    val factory = viewModelFactory {
        initializer { HomeViewModel(container.devices, container.updates, container.log, offWifi = container.offHomeWifi) }
        initializer {
            SettingsViewModel(container.updates, container.fakeDevices, container.log, container.settings, container.setupStatus)
        }
    }
    // Once each time the app comes to the foreground; no polling.
    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        container.scope.launch { container.devices.refresh() }
    }
    // First run opens the setup wizard; wait for the flag before building the graph.
    val firstRun by produceState<Boolean?>(null, container) { value = !container.settings.setupWizardDone.first() }
    val start = when (firstRun) {
        null -> {
            Box(Modifier.fillMaxSize().background(NookColors.Ground))
            return
        }
        true -> WizardRoutes.WIZARD
        else -> HOME
    }
    NavHost(
        navController = nav,
        startDestination = start,
        modifier = Modifier.fillMaxSize().background(NookColors.Ground),
    ) {
        composable(HOME) {
            HomeScreen(
                viewModel(factory = factory),
                onOpenSettings = { nav.navigate(SETTINGS) },
                onOpenDevice = { device ->
                    when (device) {
                        is Device.Bulb -> nav.navigate("bulb/${device.id}")
                        is Device.Plug -> nav.navigate("geyser/${device.id}")
                        is Device.Tv -> nav.navigate("tv/${device.id}")
                        else -> Unit
                    }
                },
            )
        }
        composable(SETTINGS) {
            SettingsScreen(
                viewModel(factory = factory),
                container.log,
                onBack = { nav.popBackStack() },
                onOpenSetup = { route -> nav.navigate(route) },
                onRunSetup = { nav.navigate(WizardRoutes.WIZARD) },
            )
        }
        composable(WizardRoutes.WIZARD) {
            SetupWizardScreen(
                container.setupStatus,
                // The HomeMate screen may not exist on every branch; never crash the wizard over it.
                onOpenRoute = { route -> runCatching { nav.navigate(route) } },
                onFinish = {
                    container.scope.launch { container.settings.setSetupWizardDone(true) }
                    if (nav.previousBackStackEntry == null) {
                        nav.navigate(HOME) { popUpTo(WizardRoutes.WIZARD) { inclusive = true } }
                    } else {
                        nav.popBackStack()
                    }
                },
            )
        }
        composable(BULB, deviceArg) { BulbScreen(it.deviceId(), container) { nav.popBackStack() } }
        composable(GEYSER, deviceArg) { GeyserScreen(it.deviceId(), container) { nav.popBackStack() } }
        composable(TV, deviceArg) { TvScreen(it.deviceId(), container) { nav.popBackStack() } }
        composable(SETUP_WIZ) { WizSetupScreen(container) { nav.popBackStack() } }
        composable(SETUP_TAPO) { TapoSetupScreen(container) { nav.popBackStack() } }
        composable(SETUP_TV) { TvSetupScreen(container) { nav.popBackStack() } }
        composable(SETUP_TUYA) { TuyaSetupScreen(container) { nav.popBackStack() } }
    }
}

private val deviceArg = listOf(navArgument(DEVICE_ID) { type = NavType.StringType })

private fun NavBackStackEntry.deviceId(): String = arguments?.getString(DEVICE_ID).orEmpty()

/** Setup routes, used by Settings rows. */
object SetupRoutes {
    const val WIZ = SETUP_WIZ
    const val TAPO = SETUP_TAPO
    const val TV = SETUP_TV
    const val TUYA = SETUP_TUYA
}
