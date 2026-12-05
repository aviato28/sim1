package app.nook.update

data class ReleaseInfo(
    val versionCode: Int,
    val versionName: String,
    val notes: String,
    val apkUrl: String,
    val apkSize: Long,
)

sealed interface CheckResult {
    data class Available(val release: ReleaseInfo) : CheckResult
    data object UpToDate : CheckResult
    /** The repository has no releases yet (HTTP 404). */
    data object NoReleases : CheckResult
    data class Failed(val message: String) : CheckResult
}

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class CheckFailed(val message: String) : UpdateState
    data class Available(val release: ReleaseInfo) : UpdateState
    data class Downloading(val release: ReleaseInfo, val downloaded: Long, val total: Long) : UpdateState
    data class NeedsInstallPermission(val release: ReleaseInfo) : UpdateState
    data class Installing(val release: ReleaseInfo) : UpdateState
    data class InstallFailed(val release: ReleaseInfo, val message: String) : UpdateState
}

/** The release the user can act on in the current state, if any. */
val UpdateState.release: ReleaseInfo?
    get() = when (this) {
        is UpdateState.Available -> release
        is UpdateState.Downloading -> release
        is UpdateState.NeedsInstallPermission -> release
        is UpdateState.Installing -> release
        is UpdateState.InstallFailed -> release
        else -> null
    }
