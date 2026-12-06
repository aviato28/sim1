package app.nook

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import android.graphics.Color
import app.nook.ui.NookNavHost
import app.nook.ui.theme.NookTheme
import app.nook.ui.theme.rememberIsNight

class MainActivity : ComponentActivity() {
    private val container get() = (application as NookApp).container

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        setContent {
            val night = rememberIsNight(container.settings.nightSetting)
            NookTheme(night) { NookNavHost(container) }
        }
    }

    override fun onStart() {
        super.onStart()
        container.updates.checkIfDue()
    }

    override fun onResume() {
        super.onResume()
        container.updates.onResume()
    }
}
