package com.pbhbtn.peerbanhelper.android.core

import java.io.File

object PbhConfigReader {

    /**
     * Reads `server.token` from PeerBanHelper's `config/config.yml` without requiring a YAML library.
     * Returns null if the file does not exist or `server.token` is blank (e.g. during OOBE).
     */
    fun readServerToken(configFile: File): String? {
        if (!configFile.isFile) return null
        return try {
            parseServerToken(configFile.readText(Charsets.UTF_8))
        } catch (_: Exception) {
            null
        }
    }

    internal fun parseServerToken(yamlContent: String): String? {
        var inServerSection = false
        var serverIndent = -1

        for (rawLine in yamlContent.lineSequence()) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue

            val indent = rawLine.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)

            if (!inServerSection) {
                if (indent == 0 && (trimmed == "server:" || trimmed.startsWith("server: "))) {
                    inServerSection = true
                    serverIndent = indent
                }
                continue
            }

            // Left the `server:` block when encountering a key at the same or shallower indent
            if (indent <= serverIndent) {
                inServerSection = false
                continue
            }

            if (trimmed.startsWith("token:")) {
                val rawValue = trimmed.removePrefix("token:").trim()
                val cleaned = stripQuotesAndComment(rawValue)
                return cleaned.ifBlank { null }
            }
        }
        return null
    }

    private fun stripQuotesAndComment(raw: String): String {
        if (raw.isEmpty()) return ""
        val first = raw.first()
        if (first == '"' || first == '\'') {
            val closingIdx = raw.indexOf(first, startIndex = 1)
            return if (closingIdx > 0) {
                raw.substring(1, closingIdx)
            } else {
                raw.substring(1)
            }
        }
        // Unquoted value: strip trailing inline comment (` #...`)
        val commentIdx = raw.indexOf(" #")
        return (if (commentIdx >= 0) raw.substring(0, commentIdx) else raw).trim()
    }
}
