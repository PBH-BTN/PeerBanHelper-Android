package com.pbhbtn.peerbanhelper.android.core

import java.io.File
import java.io.RandomAccessFile

object LogTailer {
    /**
     * Reads up to [maxBytes] from the end of [logFile] safely without loading huge logs into RAM.
     */
    fun readTail(logFile: File, maxBytes: Int = 32 * 1024): String {
        if (!logFile.isFile || logFile.length() == 0L) {
            return ""
        }
        return try {
            RandomAccessFile(logFile, "r").use { raf ->
                val len = raf.length()
                val start = (len - maxBytes).coerceAtLeast(0L)
                raf.seek(start)
                val bytes = ByteArray((len - start).toInt())
                raf.readFully(bytes)
                String(bytes, Charsets.UTF_8)
            }
        } catch (e: Exception) {
            "Failed to read log: ${e.message}"
        }
    }
}
