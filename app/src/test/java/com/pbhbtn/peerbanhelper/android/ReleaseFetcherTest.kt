package com.pbhbtn.peerbanhelper.android

import com.pbhbtn.peerbanhelper.android.core.ReleaseFetcher
import org.junit.Assert.assertEquals
import org.junit.Test

class ReleaseFetcherTest {

    @Test
    fun parsePbhReleaseAsset_selectsCrossPlatformGenericZip() {
        val sampleJson = """
            {
              "tag_name": "v9.7.2",
              "assets": [
                {
                  "name": "PeerBanHelper_windows-x64_9.7.2.exe",
                  "size": 125173000,
                  "browser_download_url": "https://github.com/PBH-BTN/PeerBanHelper/releases/download/v9.7.2/PeerBanHelper_windows-x64_9.7.2.exe"
                },
                {
                  "name": "PeerBanHelper_Windows_9.7.2_Portable_nojava.zip",
                  "size": 65250000,
                  "browser_download_url": "https://github.com/PBH-BTN/PeerBanHelper/releases/download/v9.7.2/PeerBanHelper_Windows_9.7.2_Portable_nojava.zip"
                },
                {
                  "name": "PeerBanHelper_9.7.2.zip",
                  "size": 65072000,
                  "browser_download_url": "https://github.com/PBH-BTN/PeerBanHelper/releases/download/v9.7.2/PeerBanHelper_9.7.2.zip"
                },
                {
                  "name": "peerbanhelper_9.7.2_all.deb",
                  "size": 64134000,
                  "browser_download_url": "https://github.com/PBH-BTN/PeerBanHelper/releases/download/v9.7.2/peerbanhelper_9.7.2_all.deb"
                }
              ]
            }
        """.trimIndent()

        val asset = ReleaseFetcher.parsePbhReleaseAsset(sampleJson)
        assertEquals("v9.7.2", asset.tagName)
        assertEquals("PeerBanHelper_9.7.2.zip", asset.assetName)
        assertEquals(
            "https://github.com/PBH-BTN/PeerBanHelper/releases/download/v9.7.2/PeerBanHelper_9.7.2.zip",
            asset.downloadUrl
        )
    }

    @Test
    fun applyMirror_prefixesGithubUrlsOnly() {
        val gh = "https://github.com/PBH-BTN/PeerBanHelper/releases/download/v9.7.2/PeerBanHelper_9.7.2.zip"
        assertEquals(
            "https://gh-proxy.com/$gh",
            ReleaseFetcher.applyMirror(gh, "https://gh-proxy.com")
        )
        assertEquals(gh, ReleaseFetcher.applyMirror(gh, ""))
    }
}
