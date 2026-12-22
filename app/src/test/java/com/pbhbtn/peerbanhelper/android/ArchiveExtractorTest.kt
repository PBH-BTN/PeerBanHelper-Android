package com.pbhbtn.peerbanhelper.android

import com.pbhbtn.peerbanhelper.android.core.ArchiveExtractor
import com.pbhbtn.peerbanhelper.android.core.WrapperPaths
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.xz.XZCompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ArchiveExtractorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun extractPbhZip_stripsLeadingPeerBanHelperFolder() {
        val zipFile = tempFolder.newFile("PeerBanHelper_9.7.2.zip")
        ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
            zos.putNextEntry(ZipEntry("PeerBanHelper/PeerBanHelper.jar"))
            zos.write("fake-jar".toByteArray())
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("PeerBanHelper/libraries/sqlite-jdbc-natives-android.jar"))
            zos.write("fake-sqlite".toByteArray())
            zos.closeEntry()
        }

        val rootDir = tempFolder.newFolder("app_root")
        val paths = WrapperPaths(rootDir)
        ArchiveExtractor.extractPbhZip(zipFile, paths.coreDir)

        assertTrue(paths.isCoreInstalled())
        assertEquals("fake-jar", paths.coreJar.readText())
        assertEquals(
            "fake-sqlite",
            File(paths.coreDir, "libraries/sqlite-jdbc-natives-android.jar").readText()
        )
    }

    @Test
    fun extractPojavJre25Zip_unpacksUniversalAndArm64TarXz() {
        val jreZip = tempFolder.newFile("jre25-pojav.zip")
        val universalTarXz = buildTarXz(mapOf("./lib/modules" to "jimage-data".toByteArray()))
        val arm64TarXz = buildTarXz(
            mapOf(
                "./lib/libjli.so" to "fake-jli".toByteArray(),
                "./lib/server/libjvm.so" to "fake-jvm".toByteArray(),
                "./bin/java" to "fake-java".toByteArray()
            )
        )

        ZipOutputStream(FileOutputStream(jreZip)).use { zos ->
            zos.putNextEntry(ZipEntry("version"))
            zos.write("366dbc0d\n".toByteArray())
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("universal.tar.xz"))
            zos.write(universalTarXz)
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("bin-arm64.tar.xz"))
            zos.write(arm64TarXz)
            zos.closeEntry()
        }

        val rootDir = tempFolder.newFolder("jre_root")
        val paths = WrapperPaths(rootDir)
        val ver = ArchiveExtractor.extractPojavJre25Zip(jreZip, paths.jreDir)

        assertEquals("366dbc0d", ver)
        assertTrue(paths.isJreInstalled())
        assertTrue(File(paths.jreDir, "lib/modules").isFile)
        assertTrue(File(paths.jreDir, "bin/java").canExecute())
    }

    @Test(expected = IOException::class)
    fun extractPbhZip_blocksZipSlipTraversal() {
        val zipFile = tempFolder.newFile("malicious.zip")
        ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
            zos.putNextEntry(ZipEntry("PeerBanHelper/../../evil.txt"))
            zos.write("pwn".toByteArray())
            zos.closeEntry()
        }

        val destDir = tempFolder.newFolder("core_safe")
        ArchiveExtractor.extractPbhZip(zipFile, destDir)
    }

    private fun buildTarXz(entries: Map<String, ByteArray>): ByteArray {
        val baos = ByteArrayOutputStream()
        XZCompressorOutputStream(baos).use { xz ->
            TarArchiveOutputStream(xz).use { tos ->
                for ((name, bytes) in entries) {
                    val entry = TarArchiveEntry(name)
                    entry.size = bytes.size.toLong()
                    entry.mode = 0b111_101_101
                    tos.putArchiveEntry(entry)
                    tos.write(bytes)
                    tos.closeArchiveEntry()
                }
            }
        }
        return baos.toByteArray()
    }
}
