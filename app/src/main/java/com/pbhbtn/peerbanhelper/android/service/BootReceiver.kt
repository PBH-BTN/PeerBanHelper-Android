package com.pbhbtn.peerbanhelper.android.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.pbhbtn.peerbanhelper.android.core.WrapperPaths
import com.pbhbtn.peerbanhelper.android.core.WrapperPrefs

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val prefs = WrapperPrefs(context)
        val paths = WrapperPaths(context)
        if (prefs.autoStartOnBoot && paths.isJreInstalled() && paths.isCoreInstalled()) {
            PbhCoreService.start(context)
        }
    }
}
