package app.nook.update

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
private data class GithubRelease(
    @SerialName("tag_name") val tagName: String,
    val body: String? = null,
    val assets: List<GithubAsset> = emptyList(),
)

@Serializable
private data class GithubAsset(
    val name: String,
    val size: Long = 0,
    @SerialName("browser_download_url") val url: String,
)

/** Parses the GitHub "latest release" payload; tags look like `v0.<minor>.<versionCode>`. */
object ReleaseParser {
    private val json = Json { ignoreUnknownKeys = true }
    private val tagPattern = Regex("""^v?(\d+\.\d+\.(\d+))$""")

    fun parse(body: String): Result<ReleaseInfo> = runCatching {
        val release = json.decodeFromString<GithubRelease>(body)
        val match = tagPattern.matchEntire(release.tagName.trim())
            ?: error("Unrecognised release tag '${release.tagName}'")
        val asset = release.assets.firstOrNull { it.name.endsWith(".apk", ignoreCase = true) }
            ?: error("Release ${release.tagName} has no APK attached")
        ReleaseInfo(
            versionCode = match.groupValues[2].toInt(),
            versionName = match.groupValues[1],
            notes = release.body.orEmpty().trim(),
            apkUrl = asset.url,
            apkSize = asset.size,
        )
    }

    fun isNewer(release: ReleaseInfo, currentVersionCode: Int): Boolean =
        release.versionCode > currentVersionCode
}
