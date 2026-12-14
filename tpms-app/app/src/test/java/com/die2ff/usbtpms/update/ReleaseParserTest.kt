package com.die2ff.usbtpms.update

import org.junit.Assert.*
import org.junit.Test

class ReleaseParserTest {

    private val releaseJson = """
        {"tag_name":"v1.14","name":"USB-TPMS v1.14","body":"### Fixes\n- **Faster** pairing\n- `USB` retry",
         "html_url":"https://github.com/diegofer2gh/USB-TPMS/releases/tag/v1.14",
         "assets":[
           {"name":"update.json","size":150,"browser_download_url":"https://example/update.json"},
           {"name":"USB-TPMS-v1.14.apk","size":10028237,"browser_download_url":"https://example/USB-TPMS-v1.14.apk"}
         ]}
    """.trimIndent()

    @Test
    fun parsesGitHubRelease() {
        val r = ReleaseParser.parseRelease(releaseJson)
        assertEquals("v1.14", r.tag)
        assertEquals(2, r.assets.size)
        assertEquals(10028237L, r.assets[1].size)
    }

    @Test
    fun manifestDrivesVersionAndChecksum() {
        val r = ReleaseParser.parseRelease(releaseJson)
        val m = ReleaseParser.parseManifest(
            """{"versionCode":14,"versionName":"1.14","apk":"USB-TPMS-v1.14.apk","sha256":"ABCDEF","minSdk":21}""")
        val info = ReleaseParser.buildUpdateInfo(r, m)!!
        assertEquals(14, info.versionCode)
        assertEquals("1.14", info.versionName)
        assertEquals("abcdef", info.sha256)
        assertEquals("https://example/USB-TPMS-v1.14.apk", info.apkUrl)
        assertTrue(ReleaseParser.isNewer(info, currentCode = 13, currentName = "1.13"))
        assertFalse(ReleaseParser.isNewer(info, currentCode = 14, currentName = "1.14"))
    }

    @Test
    fun withoutManifestFallsBackToTag() {
        val r = ReleaseParser.parseRelease(releaseJson)
        val info = ReleaseParser.buildUpdateInfo(r, null)!!
        assertEquals(-1, info.versionCode)
        assertEquals("1.14", info.versionName)
        assertNull(info.sha256)
        assertTrue(ReleaseParser.isNewer(info, currentCode = 13, currentName = "1.13"))
        assertFalse(ReleaseParser.isNewer(info, currentCode = 20, currentName = "1.20"))
    }

    @Test
    fun releaseWithoutApkIsIgnored() {
        val r = ReleaseParser.parseRelease("""{"tag_name":"v2.0","assets":[]}""")
        assertNull(ReleaseParser.buildUpdateInfo(r, null))
    }

    @Test
    fun compareVersionsIsNumeric() {
        assertTrue(ReleaseParser.compareVersions("1.12", "1.11") > 0)
        assertTrue(ReleaseParser.compareVersions("1.2", "1.11") < 0)
        assertTrue(ReleaseParser.compareVersions("1.2.1", "1.2") > 0)
        assertEquals(0, ReleaseParser.compareVersions("v1.3", "1.3"))
        assertEquals(0, ReleaseParser.compareVersions("1.3.0", "1.3"))
    }

    @Test
    fun notesAreStrippedOfMarkdown() {
        val notes = ReleaseParser.plainNotes("### Fixes\n- **Faster** pairing\n- `USB` retry")
        assertEquals("Fixes\n• Faster pairing\n• USB retry", notes)
    }
}
