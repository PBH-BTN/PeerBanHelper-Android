package com.pbhbtn.peerbanhelper.android.core

import android.content.Context
import android.content.SharedPreferences

class WrapperPrefs(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var maxHeapMb: Int
        get() = prefs.getInt(KEY_MAX_HEAP_MB, DEFAULT_MAX_HEAP_MB)
        set(value) = prefs.edit().putInt(KEY_MAX_HEAP_MB, value.coerceIn(MIN_HEAP_MB, MAX_HEAP_MB)).apply()

    var port: Int
        get() = prefs.getInt(KEY_PORT, DEFAULT_PORT)
        set(value) = prefs.edit().putInt(KEY_PORT, value.coerceIn(1024, 65535)).apply()

    var autoUpdateOnStart: Boolean
        get() = prefs.getBoolean(KEY_AUTO_UPDATE_ON_START, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_UPDATE_ON_START, value).apply()

    var autoStartOnBoot: Boolean
        get() = prefs.getBoolean(KEY_AUTO_START_BOOT, false)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_START_BOOT, value).apply()

    var installedPbhVersion: String
        get() = prefs.getString(KEY_PBH_VERSION, "") ?: ""
        set(value) = prefs.edit().putString(KEY_PBH_VERSION, value).apply()

    var installedJreVersion: String
        get() = prefs.getString(KEY_JRE_VERSION, "") ?: ""
        set(value) = prefs.edit().putString(KEY_JRE_VERSION, value).apply()

    var desktopWebViewMode: Boolean
        get() = prefs.getBoolean(KEY_DESKTOP_WEBVIEW, false)
        set(value) = prefs.edit().putBoolean(KEY_DESKTOP_WEBVIEW, value).apply()

    var githubMirrorPrefix: String
        get() = prefs.getString(KEY_GITHUB_MIRROR, "") ?: ""
        set(value) = prefs.edit().putString(KEY_GITHUB_MIRROR, value.trim()).apply()

    var keepAliveOverlayEnabled: Boolean
        get() = prefs.getBoolean(KEY_KEEP_ALIVE_OVERLAY, false)
        set(value) = prefs.edit().putBoolean(KEY_KEEP_ALIVE_OVERLAY, value).apply()

    companion object {
        private const val PREFS_NAME = "pbh_wrapper_prefs"
        private const val KEY_MAX_HEAP_MB = "max_heap_mb"
        private const val KEY_PORT = "web_port"
        private const val KEY_AUTO_START_BOOT = "auto_start_boot"
        private const val KEY_AUTO_UPDATE_ON_START = "auto_update_on_start"
        private const val KEY_PBH_VERSION = "pbh_version"
        private const val KEY_JRE_VERSION = "jre_version"
        private const val KEY_GITHUB_MIRROR = "github_mirror"
        private const val KEY_DESKTOP_WEBVIEW = "desktop_webview_mode"
        private const val KEY_KEEP_ALIVE_OVERLAY = "keep_alive_overlay"

        const val DEFAULT_MAX_HEAP_MB = 512
        const val MIN_HEAP_MB = 192
        const val MAX_HEAP_MB = 1024
        const val DEFAULT_PORT = 9898
    }
}
