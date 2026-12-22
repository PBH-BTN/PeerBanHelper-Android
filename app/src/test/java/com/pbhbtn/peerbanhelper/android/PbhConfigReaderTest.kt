package com.pbhbtn.peerbanhelper.android

import com.pbhbtn.peerbanhelper.android.core.PbhConfigReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PbhConfigReaderTest {

    @Test
    fun parseServerToken_readsDoubleQuotedTokenInServerBlock() {
        val yaml = """
            pbh-plus-key: []
            server:
              http: 9898
              address: "0.0.0.0"
              token: "my-secret-token-123"
            logger:
              token: "unrelated-other-section"
        """.trimIndent()

        assertEquals("my-secret-token-123", PbhConfigReader.parseServerToken(yaml))
    }

    @Test
    fun parseServerToken_readsSingleQuotedAndUnquotedTokens() {
        val singleQuoted = """
            server:
              token: 'abc-xyz' # inline comment
        """.trimIndent()
        assertEquals("abc-xyz", PbhConfigReader.parseServerToken(singleQuoted))

        val unquoted = """
            server:
              token: plainToken456 # comment
        """.trimIndent()
        assertEquals("plainToken456", PbhConfigReader.parseServerToken(unquoted))
    }

    @Test
    fun parseServerToken_returnsNullWhenEmptyOrOobe() {
        val emptyToken = """
            server:
              http: 9898
              token: ""
        """.trimIndent()
        assertNull(PbhConfigReader.parseServerToken(emptyToken))
    }
}
