package app.nook.update

import app.nook.log.DebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Request

open class UpdateChecker(
    private val client: Call.Factory,
    private val owner: String,
    private val repo: String,
    private val currentVersionCode: Int,
    private val log: DebugLog,
    private val baseUrl: String = "https://api.github.com",
) {
    open suspend fun check(): CheckResult = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/repos/$owner/$repo/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", USER_AGENT)
            .build()
        try {
            client.newCall(request).execute().use { response ->
                when {
                    response.code == 404 -> CheckResult.NoReleases
                    !response.isSuccessful -> CheckResult.Failed("GitHub answered HTTP ${response.code}")
                    else -> evaluate(response.body.string())
                }
            }
        } catch (e: java.io.IOException) {
            log.log("update", "Check failed: ${e.javaClass.simpleName}: ${e.message}")
            CheckResult.Failed("Couldn't reach GitHub. Check your connection.")
        }
    }

    private fun evaluate(body: String): CheckResult =
        ReleaseParser.parse(body).fold(
            onSuccess = {
                if (ReleaseParser.isNewer(it, currentVersionCode)) CheckResult.Available(it)
                else CheckResult.UpToDate
            },
            onFailure = { CheckResult.Failed(it.message ?: "Unreadable release data") },
        )

    companion object {
        const val USER_AGENT = "Nook-Android"
    }
}
