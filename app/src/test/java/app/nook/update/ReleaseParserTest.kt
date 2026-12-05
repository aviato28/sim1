package app.nook.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseParserTest {
    private val sample = """
        {
          "tag_name": "v0.1.107",
          "name": "Nook 0.1.107",
          "draft": false,
          "body": "Add updater\nFix tiles",
          "assets": [
            {"name": "notes.txt", "size": 5, "browser_download_url": "https://example.com/notes.txt"},
            {"name": "nook-0.1.107.apk", "size": 4821733, "browser_download_url": "https://github.com/x/y/releases/download/v0.1.107/nook-0.1.107.apk"},
            {"name": "other.apk", "size": 1, "browser_download_url": "https://example.com/other.apk"}
          ]
        }
    """.trimIndent()

    @Test
    fun parsesTagNotesAndFirstApk() {
        val release = ReleaseParser.parse(sample).getOrThrow()
        assertEquals(107, release.versionCode)
        assertEquals("0.1.107", release.versionName)
        assertEquals("Add updater\nFix tiles", release.notes)
        assertEquals(4821733L, release.apkSize)
        assertTrue(release.apkUrl.endsWith("nook-0.1.107.apk"))
    }

    @Test
    fun missingBodyBecomesEmptyNotes() {
        val json = """{"tag_name":"v0.1.5","body":null,"assets":[{"name":"a.apk","size":1,"browser_download_url":"u"}]}"""
        assertEquals("", ReleaseParser.parse(json).getOrThrow().notes)
    }

    @Test
    fun failsWithoutApkAsset() {
        assertTrue(ReleaseParser.parse("""{"tag_name":"v0.1.5","assets":[]}""").isFailure)
    }

    @Test
    fun failsOnUnknownTagFormat() {
        val json = """{"tag_name":"nightly","assets":[{"name":"a.apk","size":1,"browser_download_url":"u"}]}"""
        assertTrue(ReleaseParser.parse(json).isFailure)
    }

    @Test
    fun failsOnGarbage() {
        assertTrue(ReleaseParser.parse("not json").isFailure)
    }

    @Test
    fun comparesVersionCodesNumerically() {
        val release = ReleaseParser.parse(sample).getOrThrow()
        assertTrue(ReleaseParser.isNewer(release, 106))
        assertTrue(ReleaseParser.isNewer(release, 9))
        assertFalse(ReleaseParser.isNewer(release, 107))
        assertFalse(ReleaseParser.isNewer(release, 200))
    }
}
