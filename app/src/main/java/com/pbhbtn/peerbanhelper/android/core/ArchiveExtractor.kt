package com.pbhbtn.peerbanhelper.android.core

import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream

object ArchiveExtractor {

    /**
     * Extracts PeerBanHelper_<version>.zip into [destDir], stripping a single top-level
     * `PeerBanHelper/` directory prefix if present so `PeerBanHelper.jar` lands directly in [destDir].
     */
    fun extractPbhZip(zipFile: File, destDir: File) {
        if (!destDir.exists()) destDir.mkdirs()
        val canonicalDest = destDir.canonicalFile

        ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                val normalized = stripLeadingFolder(entry.name, "PeerBanHelper/")
                if (normalized.isEmpty()) {
                    zis.closeEntry()
                    continue
                }
                val outFile = safeResolve(canonicalDest, normalized)
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { fos ->
                        zis.copyTo(fos)
                    }
                }
                zis.closeEntry()
            }
        }
    }

    /**
     * Extracts MojoLauncher `jre25-pojav.zip`, unpacking `universal.tar.xz` and `bin-arm64.tar.xz`
     * into [jreDir], and returns the `version` string embedded in the archive.
     */
    fun extractPojavJre25Zip(jreZipFile: File, jreDir: File): String {
        if (!jreDir.exists()) jreDir.mkdirs()
        var version = "unknown"

        ZipInputStream(BufferedInputStream(FileInputStream(jreZipFile))).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                when (entry.name) {
                    "version" -> {
                        version = zis.readBytes().toString(Charsets.UTF_8).trim()
                    }
                    "universal.tar.xz", "bin-arm64.tar.xz" -> {
                        // Extract nested tar.xz stream without closing the outer ZipInputStream
                        extractTarXzStream(NonClosingInputStream(zis), jreDir)
                    }
                }
                zis.closeEntry()
            }
        }

        // Ensure binaries and shared libraries have executable/readable permissions
        File(jreDir, "bin").listFiles()?.forEach { it.setExecutable(true, false) }
        File(jreDir, "lib").walkTopDown()
            .filter { it.isFile && (it.name.endsWith(".so") || it.name == "jexec") }
            .forEach { it.setExecutable(true, false) }

        return version
    }

    fun extractTarXzStream(input: InputStream, destDir: File) {
        val canonicalDest = destDir.canonicalFile
        XZCompressorInputStream(BufferedInputStream(input)).use { xz ->
            TarArchiveInputStream(xz).use { tis ->
                while (true) {
                    val entry = tis.nextEntry ?: break
                    val cleanName = entry.name.removePrefix("./").trimStart('/')
                    if (cleanName.isEmpty() || cleanName == ".") continue

                    val outFile = safeResolve(canonicalDest, cleanName)
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else if (entry.isSymbolicLink) {
                        // Best-effort symlink creation; ignore on filesystems that disallow symlinks
                        outFile.parentFile?.mkdirs()
                        try {
                            if (outFile.exists()) outFile.delete()
                            java.nio.file.Files.createSymbolicLink(
                                outFile.toPath(),
                                java.nio.file.Paths.get(entry.linkName)
                            )
                        } catch (_: Exception) {
                            // Ignore if symlink unsupported
                        }
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos ->
                            tis.copyTo(fos)
                        }
                        if ((entry.mode and 0b001_001_001) != 0) {
                            outFile.setExecutable(true, false)
                        }
                    }
                }
            }
        }
    }

    internal fun stripLeadingFolder(entryName: String, folderPrefix: String): String {
        val normalized = entryName.replace('\\', '/').trimStart('/')
        return if (normalized.startsWith(folderPrefix, ignoreCase = false)) {
            normalized.removePrefix(folderPrefix)
        } else {
            normalized
        }
    }

    internal fun safeResolve(canonicalBase: File, relativePath: String): File {
        val target = File(canonicalBase, relativePath).canonicalFile
        val basePath = canonicalBase.path
        val targetPath = target.path
        if (targetPath != basePath && !targetPath.startsWith(basePath + File.separator)) {
            throw IOException("Blocked ZipSlip path traversal: $relativePath")
        }
        return target
    }

    private class NonClosingInputStream(private val delegate: InputStream) : InputStream() {
        override fun read(): Int = delegate.read()
        override fun read(b: ByteArray, off: Int, len: Int): Int = delegate.read(b, off, len)
        override fun close() {
            // Intentionally keep outer ZipInputStream open
        }
    }
}
