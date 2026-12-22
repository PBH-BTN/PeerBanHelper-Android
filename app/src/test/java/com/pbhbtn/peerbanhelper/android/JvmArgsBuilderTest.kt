package com.pbhbtn.peerbanhelper.android

import com.pbhbtn.peerbanhelper.android.core.JvmArgsBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class JvmArgsBuilderTest {

    @Test
    fun buildArgs_includesRequiredJava25AndHeadlessFlags() {
        val args = JvmArgsBuilder.buildArgs(
            coreJar = File("/app/core/PeerBanHelper.jar"),
            dataDir = File("/app/pbh_data"),
            tmpDir = File("/app/core/tmp"),
            maxHeapMb = 512,
            port = 9898
        ).toList()

        assertTrue(args.contains("-XX:+UseCompactObjectHeaders"))
        assertTrue(args.contains("--enable-native-access=ALL-UNNAMED"))
        assertTrue(args.contains("-Djava.awt.headless=true"))
        assertTrue(args.contains("-Dpbh.release=android"))
        assertTrue(args.contains("-Dpbh.nogui=true"))
        assertTrue(args.contains("-Dpbh.datadir=/app/pbh_data"))
        assertTrue(args.contains("-Dpbh.port=9898"))
        assertTrue(args.contains("-Xmx512M"))
        assertEquals("-jar", args[args.size - 3])
        assertEquals("/app/core/PeerBanHelper.jar", args[args.size - 2])
        assertEquals("nogui", args.last())
    }

    @Test
    fun buildArgs_clampsHeapAndPortToSafeBounds() {
        val low = JvmArgsBuilder.buildArgs(
            coreJar = File("/a/PeerBanHelper.jar"),
            dataDir = File("/a/data"),
            tmpDir = File("/a/tmp"),
            maxHeapMb = 32,
            port = 80
        ).toList()

        assertTrue(low.contains("-Xmx${JvmArgsBuilder.MIN_HEAP_MB}M"))
        assertTrue(low.contains("-Dpbh.port=1024"))

        val high = JvmArgsBuilder.buildArgs(
            coreJar = File("/a/PeerBanHelper.jar"),
            dataDir = File("/a/data"),
            tmpDir = File("/a/tmp"),
            maxHeapMb = 8192,
            port = 99999
        ).toList()

        assertTrue(high.contains("-Xmx${JvmArgsBuilder.MAX_HEAP_MB}M"))
        assertTrue(high.contains("-Dpbh.port=65535"))
    }
}
