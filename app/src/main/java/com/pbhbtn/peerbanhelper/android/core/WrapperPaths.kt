package com.pbhbtn.peerbanhelper.android.core

import android.content.Context
import java.io.File

class WrapperPaths(private val rootDir: File) {
    constructor(context: Context) : this(context.filesDir)

    val jreDir: File get() = File(rootDir, "jre25")
    val jreLibJli: File get() = File(jreDir, "lib/libjli.so")
    val jreLibJvm: File get() = File(jreDir, "lib/server/libjvm.so")

    val coreDir: File get() = File(rootDir, "pbh_core")
    val coreBackupDir: File get() = File(rootDir, "pbh_core_backup")
    val coreJar: File get() = File(coreDir, "PeerBanHelper.jar")

    val dataDir: File get() = File(rootDir, "pbh_data")
    val tmpDir: File get() = File(coreDir, "tmp")
    val logDir: File get() = File(rootDir, "wrapper_logs")
    val wrapperLogFile: File get() = File(logDir, "pbh-wrapper.log")
    val downloadCacheDir: File get() = File(rootDir, "downloads")

    fun ensureDirectories() {
        listOf(jreDir, coreDir, dataDir, tmpDir, logDir, downloadCacheDir).forEach { dir ->
            if (!dir.exists()) {
                dir.mkdirs()
            }
        }
    }

    fun isJreInstalled(): Boolean = jreLibJli.isFile && jreLibJvm.isFile

    fun isCoreInstalled(): Boolean = coreJar.isFile && File(coreDir, "libraries").isDirectory

    fun hasCoreBackup(): Boolean = File(coreBackupDir, "PeerBanHelper.jar").isFile
}
