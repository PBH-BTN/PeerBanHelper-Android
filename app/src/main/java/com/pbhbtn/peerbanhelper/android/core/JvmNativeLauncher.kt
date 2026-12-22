package com.pbhbtn.peerbanhelper.android.core

object JvmNativeLauncher {
    init {
        System.loadLibrary("pbh_launcher")
    }

    /**
     * Loads libjli.so from [jreDir] and invokes JLI_Launch in the current process.
     * Must be called inside the dedicated :pbh_core process on a dedicated thread.
     */
    external fun launchJvm(
        jreDir: String,
        workDir: String,
        logFile: String,
        args: Array<String>
    ): Int
}
