package app.nook

import android.app.Application

class NookApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.log.log("app", "Nook ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) started")
    }
}
