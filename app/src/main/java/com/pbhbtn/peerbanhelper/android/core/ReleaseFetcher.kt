package com.pbhbtn.peerbanhelper.android.core

import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class ReleaseAsset(
    val tagName: String,
    val assetName: String,
    val downloadUrl: String,
    val sizeBytes: Long
)

object ReleaseFetcher {
    const val PBH_LATEST_RELEASE_API =
        "https://api.github.com/repos/PBH-BTN/PeerBanHelper/releases/latest"
    const val JRE25_DOWNLOAD_URL =
        "https://github.com/MojoLauncher/android-openjdk-build-multiarch/releases/download/rolling/jre25-pojav.zip"

    private const val USER_AGENT = "PeerBanHelper-Android/0.1"
    private val GENERIC_ZIP_REGEX = Regex("^PeerBanHelper_[0-9]+\\.[0-9]+.*\\.zip$", RegexOption.IGNORE_CASE)

    /**
     * Parses a GitHub Releases API JSON response and selects the cross-platform
     * `PeerBanHelper_<version>.zip` asset (which ships PeerBanHelper.jar + libraries/,
     * including sqlite-jdbc-*-natives-android.jar).
     */
    fun parsePbhReleaseAsset(jsonText: String): ReleaseAsset {
        val root = JSONObject(jsonText)
        val tag = root.optString("tag_name", "unknown")
        val assets = root.optJSONArray("assets")
            ?: throw IOException("No assets found in PBH release $tag")

        var fallbackPortableNoJava: ReleaseAsset? = null

        for (i in 0 until assets.length()) {
            val item = assets.getJSONObject(i)
            val name = item.optString("name", "")
            val url = item.optString("browser_download_url", "")
            val size = item.optLong("size", -1L)

            if (url.isBlank() || name.isBlank()) continue

            // Exact match: PeerBanHelper_9.7.2.zip (excludes Windows/macOS/Linux platform bundles)
            if (GENERIC_ZIP_REGEX.matches(name) &&
                !name.contains("windows", ignoreCase = true) &&
                !name.contains("macos", ignoreCase = true) &&
                !name.contains("linux", ignoreCase = true)
            ) {
                return ReleaseAsset(tag, name, url, size)
            }

            if (name.contains("Portable_nojava", ignoreCase = true) && name.endsWith(".zip", ignoreCase = true)) {
                fallbackPortableNoJava = ReleaseAsset(tag, name, url, size)
            }
        }

        return fallbackPortableNoJava
            ?: throw IOException("Could not find PeerBanHelper_<version>.zip in release $tag")
    }

    fun applyMirror(url: String, mirrorPrefix: String): String {
        val clean = mirrorPrefix.trim()
        if (clean.isEmpty()) return url
        val normalized = if (clean.endsWith("/")) clean else "$clean/"
        return if (url.startsWith("https://github.com/")) {
            normalized + url
        } else {
            url
        }
    }

    fun fetchLatestPbhRelease(): ReleaseAsset {
        val conn = (URL(PBH_LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8_000
            readTimeout = 10_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", USER_AGENT)
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IOException("GitHub API returned HTTP $code")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            return parsePbhReleaseAsset(body)
        } finally {
            conn.disconnect()
        }
    }

    fun downloadFile(
        urlString: String,
        targetFile: File,
        mirrorPrefix: String = "",
        onProgress: ((downloadedBytes: Long, totalBytes: Long) -> Unit)? = null
    ) {
        val effectiveUrl = applyMirror(urlString, mirrorPrefix)
        targetFile.parentFile?.mkdirs()
        val tempFile = File(targetFile.parentFile, "${targetFile.name}.part")
        if (tempFile.exists()) tempFile.delete()

        val conn = (URL(effectiveUrl).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 20_000
            readTimeout = 60_000
            setRequestProperty("User-Agent", USER_AGENT)
        }

        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IOException("Download failed with HTTP $code for $effectiveUrl")
            }
            val total = conn.contentLengthLong
            var downloaded = 0L

            BufferedInputStream(conn.inputStream, 32 * 1024).use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        onProgress?.invoke(downloaded, total)
                    }
                    output.fd.sync()
                }
            }

            if (targetFile.exists()) targetFile.delete()
            if (!tempFile.renameTo(targetFile)) {
                throw IOException("Failed to move downloaded file to ${targetFile.absolutePath}")
            }
        } catch (e: Exception) {
            if (tempFile.exists()) tempFile.delete()
            throw e
        } finally {
            conn.disconnect()
        }
    }
}
