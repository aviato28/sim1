package app.nook.update

import app.nook.log.DebugLog
import app.nook.store.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Owns the update lifecycle: check, download, install. One instance per process. */
class UpdateManager(
    private val checker: UpdateChecker,
    private val downloader: ApkDownloader,
    private val installer: ApkInstaller,
    private val settings: SettingsStore,
    private val log: DebugLog,
    private val scope: CoroutineScope,
    private val currentVersionCode: Int,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    val lastChecked: StateFlow<Long?> =
        settings.lastUpdateCheck.stateIn(scope, SharingStarted.Eagerly, null)

    private var job: Job? = null
    private var installingSince = 0L

    init {
        downloader.cleanOld(currentVersionCode)
        scope.launch { InstallEvents.events.collect(::onInstallEvent) }
    }

    /** Called on app start/foreground: checks at most once per [CHECK_INTERVAL_MILLIS]. */
    fun checkIfDue() {
        scope.launch {
            val last = settings.lastUpdateCheckNow()
            if (last == null || clock() - last >= CHECK_INTERVAL_MILLIS) checkNow()
            else log.log("update", "Skipping automatic check (checked recently)")
        }
    }

    fun checkNow() {
        recoverStaleInstall()
        if (isBusy()) return
        _state.value = UpdateState.Checking
        job = scope.launch {
            log.log("update", "Checking for updates (current code $currentVersionCode)")
            when (val result = checker.check()) {
                is CheckResult.Available -> {
                    log.log("update", "Update available: ${result.release.versionName}")
                    settings.setLastUpdateCheck(clock())
                    _state.value = UpdateState.Available(result.release)
                }
                CheckResult.UpToDate, CheckResult.NoReleases -> {
                    log.log("update", "No update available ($result)")
                    settings.setLastUpdateCheck(clock())
                    _state.value = UpdateState.UpToDate
                }
                is CheckResult.Failed -> {
                    log.log("update", "Check failed: ${result.message}")
                    _state.value = UpdateState.CheckFailed(result.message)
                }
            }
        }
    }

    /** Starts (or retries) download + install of the release currently on offer. */
    fun startUpdate() {
        val release = _state.value.release ?: return
        if (_state.value is UpdateState.Downloading || _state.value is UpdateState.Installing) return
        if (!installer.canInstall()) {
            log.log("update", "Install permission missing; opening settings")
            _state.value = UpdateState.NeedsInstallPermission(release)
            installer.openInstallPermissionSettings()
            return
        }
        job = scope.launch {
            _state.value = UpdateState.Downloading(release, 0, release.apkSize)
            val file = downloader.download(release) { done, total ->
                _state.value = UpdateState.Downloading(release, done, total)
            }.getOrElse {
                _state.value = UpdateState.InstallFailed(release, it.message ?: "Download failed")
                return@launch
            }
            installingSince = clock()
            _state.value = UpdateState.Installing(release)
            installer.install(file).onFailure {
                _state.value = UpdateState.InstallFailed(release, it.message ?: "Install failed")
            }
        }
    }

    /** Resumes the install after the user returns from the "unknown apps" settings page. */
    fun onResume() {
        recoverStaleInstall()
        if (_state.value is UpdateState.NeedsInstallPermission && installer.canInstall()) startUpdate()
    }

    /**
     * If the system install prompt was backgrounded or dropped, no [InstallEvent] ever arrives and we
     * would stay in Installing forever. After [INSTALL_STALE_MILLIS] go back to Available.
     */
    private fun recoverStaleInstall() {
        val current = _state.value as? UpdateState.Installing ?: return
        if (clock() - installingSince < INSTALL_STALE_MILLIS) return
        log.log("update", "Install got no result after ${INSTALL_STALE_MILLIS / 1000}s; returning to Available")
        _state.value = UpdateState.Available(current.release)
    }

    private fun onInstallEvent(event: InstallEvent) {
        val release = _state.value.release ?: return
        when (event) {
            InstallEvent.Success -> log.log("update", "Install succeeded")
            InstallEvent.Cancelled -> _state.value = UpdateState.Available(release)
            is InstallEvent.Failure -> _state.value = UpdateState.InstallFailed(release, event.message)
        }
    }

    private fun isBusy() = _state.value.let {
        it is UpdateState.Checking || it is UpdateState.Downloading || it is UpdateState.Installing
    }

    companion object {
        const val INSTALL_STALE_MILLIS = 30_000L
        const val CHECK_INTERVAL_MILLIS = 6 * 60 * 60 * 1000L
    }
}
