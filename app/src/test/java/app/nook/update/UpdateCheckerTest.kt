package app.nook.update

import app.nook.log.DebugLog
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class UpdateCheckerTest {
    private val body = """{"tag_name":"v0.1.120","body":"n","assets":[{"name":"n.apk","size":10,"browser_download_url":"https://x/n.apk"}]}"""

    private fun checker(current: Int, respond: (okhttp3.Request) -> Response): UpdateChecker {
        val client = OkHttpClient.Builder().addInterceptor(Interceptor { respond(it.request()) }).build()
        return UpdateChecker(client, "aviato28", "sim1", current, DebugLog())
    }

    private fun okhttp3.Request.reply(code: Int, text: String) = Response.Builder()
        .request(this).protocol(Protocol.HTTP_1_1).code(code).message("m")
        .body(text.toResponseBody("application/json".toMediaType())).build()

    @Test
    fun availableWhenNewer() = runTest {
        var seen: okhttp3.Request? = null
        val result = checker(105) { seen = it; it.reply(200, body) }.check()
        assertTrue(result is CheckResult.Available)
        assertEquals("/repos/aviato28/sim1/releases/latest", seen!!.url.encodedPath)
        assertEquals("Nook-Android", seen!!.header("User-Agent"))
        assertEquals("application/vnd.github+json", seen!!.header("Accept"))
    }

    @Test
    fun upToDateWhenSameOrOlder() = runTest {
        assertEquals(CheckResult.UpToDate, checker(120) { it.reply(200, body) }.check())
        assertEquals(CheckResult.UpToDate, checker(500) { it.reply(200, body) }.check())
    }

    @Test
    fun notFoundMeansNoReleases() = runTest {
        assertEquals(CheckResult.NoReleases, checker(1) { it.reply(404, "{}") }.check())
    }

    @Test
    fun serverErrorAndNetworkErrorFail() = runTest {
        assertTrue(checker(1) { it.reply(500, "") }.check() is CheckResult.Failed)
        assertTrue(checker(1) { throw IOException("offline") }.check() is CheckResult.Failed)
    }
}
