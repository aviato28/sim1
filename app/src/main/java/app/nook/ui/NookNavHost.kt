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
import app.nook.ui.home.HomeScreen
import app.nook.ui.home.HomeViewModel
import app.nook.ui.settings.SettingsScreen
import app.nook.ui.settings.SettingsViewModel
import app.nook.ui.theme.NookColors
import androidx.compose.foundation.background

private const val HOME = "home"
private const val SETTINGS = "settings"

@Composable
fun NookNavHost(container: AppContainer) {
    val nav = rememberNavController()
    val factory = viewModelFactory {
        initializer { HomeViewModel(container.devices, container.updates, container.log) }
        initializer { SettingsViewModel(container.updates, container.devices, container.log) }
    }
    NavHost(
        navController = nav,
        startDestination = HOME,
        modifier = Modifier.fillMaxSize().background(NookColors.Ground),
    ) {
        composable(HOME) {
            HomeScreen(viewModel(factory = factory), onOpenSettings = { nav.navigate(SETTINGS) })
        }
        composable(SETTINGS) {
            SettingsScreen(viewModel(factory = factory), container.log, onBack = { nav.popBackStack() })
        }
    }
}
