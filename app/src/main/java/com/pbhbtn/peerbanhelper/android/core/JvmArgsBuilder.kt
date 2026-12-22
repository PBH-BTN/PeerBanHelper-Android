package com.pbhbtn.peerbanhelper.android.core

import java.io.File

object JvmArgsBuilder {
    const val MIN_HEAP_MB = 192
    const val MAX_HEAP_MB = 1024
    const val DEFAULT_PORT = 9898

    fun buildArgs(
        coreJar: File,
        dataDir: File,
        tmpDir: File,
        maxHeapMb: Int = 512,
        port: Int = DEFAULT_PORT
    ): Array<String> {
        val clampedHeap = maxHeapMb.coerceIn(MIN_HEAP_MB, MAX_HEAP_MB)
        val clampedPort = port.coerceIn(1024, 65535)
        val softMaxHeap = (clampedHeap * 85) / 100

        return arrayOf(
            "-XX:-UseBASE64Intrinsics",
            "-XX:+UseCompactObjectHeaders",
            "-XX:+UseG1GC",
            "-XX:G1PeriodicGCInterval=60000",
            "-XX:MaxHeapFreeRatio=15",
            "-XX:MinHeapFreeRatio=5",
            "-XX:+UseStringDeduplication",
            "-XX:+ShrinkHeapInSteps",
            "-Xss512k",
            "-Xmx${clampedHeap}M",
            "-XX:SoftMaxHeapSize=${softMaxHeap}M",
            "--enable-native-access=ALL-UNNAMED",
            "--add-opens=java.desktop/java.awt=ALL-UNNAMED",
            "-Djava.awt.headless=true",
            "-Djava.io.tmpdir=${tmpDir.absolutePath}",
            "-Dsun.net.useExclusiveBind=false",
            "-Dpbh.release=android",
            "-Dpbh.nogui=true",
            "-Dpbh.datadir=${dataDir.absolutePath}",
            "-Dpbh.port=$clampedPort",
            "-jar",
            coreJar.absolutePath,
            "nogui"
        )
    }
}
