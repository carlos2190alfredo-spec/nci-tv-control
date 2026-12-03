package com.nciautomation.tvcontrol

import com.nciautomation.tvcontrol.update.UpdateChecker
import org.junit.Assert.*
import org.junit.Test

class UpdateCheckerTest {
    @Test fun versions_compareNumerically() {
        assertTrue(UpdateChecker.isNewer("0.3.0", "0.2.1"))
        assertTrue(UpdateChecker.isNewer("v0.2.10", "0.2.9"))
        assertTrue(UpdateChecker.isNewer("1.0", "0.9.9"))
        assertFalse(UpdateChecker.isNewer("0.2.1", "0.2.1"))
        assertFalse(UpdateChecker.isNewer("0.2.0", "0.2.1"))
        assertFalse(UpdateChecker.isNewer("0.2.1-beta", "0.2.1"))
    }

    @Test fun parse_picksApkAssetAndDigest() {
        val json = """{"tag_name":"v0.3.0","draft":false,"prerelease":false,"body":"Novedades",
          "assets":[{"name":"notes.txt","browser_download_url":"https://github.com/x/y/releases/download/v0.3.0/notes.txt","size":3},
                    {"name":"nci-tv-control-0.3.0.apk","size":1234,"digest":"sha256:abc123",
                     "browser_download_url":"https://github.com/x/y/releases/download/v0.3.0/nci-tv-control-0.3.0.apk"}]}"""
        val r = UpdateChecker.parse(json)!!
        assertEquals("0.3.0", r.version)
        assertEquals("nci-tv-control-0.3.0.apk", r.apkName)
        assertEquals("abc123", r.sha256)
        assertEquals(1234L, r.sizeBytes)
    }

    @Test fun parse_rejectsPrereleaseAndForeignHosts() {
        assertNull(UpdateChecker.parse("""{"tag_name":"v9","prerelease":true,"assets":[{"name":"a.apk","browser_download_url":"https://github.com/a.apk"}]}"""))
        assertNull(UpdateChecker.parse("""{"tag_name":"v9","assets":[{"name":"a.apk","browser_download_url":"https://evil.example.com/a.apk"}]}"""))
    }
}
