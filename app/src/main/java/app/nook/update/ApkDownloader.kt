package app.nook.update

import android.content.Context
import app.nook.log.DebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Request
import java.io.File
import java.io.IOException

/** Downloads release APKs into cacheDir/updates and sanity-checks them. */
open class ApkDownloader(
    private val context: Context,
    private val client: Call.Factory,
    private val log: DebugLog,
) {
    private val dir = File(context.cacheDir, "updates")

    open suspend fun download(
        release: ReleaseInfo,
        onProgress: (downloaded: Long, total: Long) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            dir.mkdirs()
            val target = File(dir, "nook-${release.versionCode}.apk")
            val part = File(dir, "nook-${release.versionCode}.apk.part")
            target.delete()
            part.delete()
            val request = Request.Builder()
                .url(release.apkUrl)
                .header("User-Agent", UpdateChecker.USER_AGENT)
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("Download failed: HTTP ${response.code}")
                val total = response.body.contentLength().takeIf { it > 0 } ?: release.apkSize
                response.body.byteStream().use { input ->
                    part.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        var done = 0L
                        var lastReport = 0L
                        while (true) {
                            ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            done += n
                            if (done - lastReport >= REPORT_STEP) {
                                lastReport = done
                                onProgress(done, total)
                            }
                        }
                        onProgress(done, total)
                    }
                }
            }
            if (release.apkSize > 0 && part.length() != release.apkSize) {
                val got = part.length()
                part.delete()
                throw IOException("Downloaded file is incomplete ($got of ${release.apkSize} bytes)")
            }
            verifyPackage(part, release)
            if (!part.renameTo(target)) throw IOException("Couldn't store the downloaded update")
            log.log("update", "Downloaded ${target.name} (${target.length()} bytes)")
            target
        }.onFailure { log.log("update", "Download failed: ${it.message}") }
    }

    private fun verifyPackage(file: File, release: ReleaseInfo) {
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageArchiveInfo(file.path, 0)
        if (info == null) {
            file.delete()
            throw IOException("Downloaded file is not a valid APK")
        }
        if (info.packageName != context.packageName) {
            file.delete()
            throw IOException("Downloaded APK belongs to a different app")
        }
        @Suppress("DEPRECATION")
        if (info.versionCode != release.versionCode) {
            file.delete()
            throw IOException("Downloaded APK version doesn't match the release")
        }
    }

    /** Deletes partial downloads and APKs that are not newer than the running version. */
    open fun cleanOld(currentVersionCode: Int) {
        dir.listFiles()?.forEach { file ->
            val code = Regex("""nook-(\d+)\.apk$""").find(file.name)?.groupValues?.get(1)?.toIntOrNull()
            if (code == null || code <= currentVersionCode) file.delete()
        }
    }

    private companion object {
        const val REPORT_STEP = 128 * 1024L
    }
}

