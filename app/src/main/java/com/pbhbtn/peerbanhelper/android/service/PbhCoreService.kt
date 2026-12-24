package com.pbhbtn.peerbanhelper.android.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.pbhbtn.peerbanhelper.android.MainActivity
import com.pbhbtn.peerbanhelper.android.R
import com.pbhbtn.peerbanhelper.android.core.JvmArgsBuilder
import com.pbhbtn.peerbanhelper.android.core.JvmNativeLauncher
import com.pbhbtn.peerbanhelper.android.core.NetworkUtils
import com.pbhbtn.peerbanhelper.android.core.WrapperPaths
import com.pbhbtn.peerbanhelper.android.core.WrapperPrefs
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

class PbhCoreService : Service() {

    private val running = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var overlayView: View? = null
    private var currentPort: Int = WrapperPrefs.DEFAULT_PORT

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopPbhProcess()
                return START_NOT_STICKY
            }
            ACTION_SYNC_OVERLAY -> {
                if (running.get()) {
                    val enabled = intent.getBooleanExtra(
                        EXTRA_OVERLAY_ENABLED,
                        WrapperPrefs(this).keepAliveOverlayEnabled
                    )
                    syncKeepAliveOverlay(enabled)
                    updateRunningNotification(currentPort)
                }
                return START_STICKY
            }
            ACTION_START, null -> {
                val overlayEnabled = if (intent?.hasExtra(EXTRA_OVERLAY_ENABLED) == true) {
                    intent.getBooleanExtra(EXTRA_OVERLAY_ENABLED, false)
                } else {
                    WrapperPrefs(this).keepAliveOverlayEnabled
                }
                startPbhProcess(overlayEnabled)
                return START_STICKY
            }
        }
        return START_NOT_STICKY
    }

    private fun startPbhProcess(overlayEnabled: Boolean) {
        val paths = WrapperPaths(this)
        paths.ensureDirectories()
        val prefs = WrapperPrefs(this)
        val port = prefs.port
        currentPort = port

        createNotificationChannel()
        syncKeepAliveOverlay(overlayEnabled)
        val notification = buildRunningNotification(port)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        if (!paths.isJreInstalled() || !paths.isCoreInstalled()) {
            paths.wrapperLogFile.appendText("[Wrapper] JRE 25 or PeerBanHelper core is not installed.\n")
            stopPbhProcess()
            return
        }

        if (!running.compareAndSet(false, true)) {
            return
        }

        acquireLocks()

        // Truncate wrapper log on fresh start so UI startup tail is clean
        paths.wrapperLogFile.writeText(
            "[Wrapper] Starting PeerBanHelper (${prefs.installedPbhVersion.ifBlank { "local" }}) " +
                "with -Xmx${prefs.maxHeapMb}M on port $port\n"
        )

        val jvmArgs = JvmArgsBuilder.buildArgs(
            coreJar = paths.coreJar,
            dataDir = paths.dataDir,
            tmpDir = paths.tmpDir,
            maxHeapMb = prefs.maxHeapMb,
            port = port
        )

        Thread({
            try {
                val exitCode = JvmNativeLauncher.launchJvm(
                    jreDir = paths.jreDir.absolutePath,
                    workDir = paths.coreDir.absolutePath,
                    logFile = paths.wrapperLogFile.absolutePath,
                    args = jvmArgs
                )
                paths.wrapperLogFile.appendText("\n[Wrapper] JVM exited with code $exitCode\n")
            } catch (t: Throwable) {
                paths.wrapperLogFile.appendText("\n[Wrapper] Fatal error: ${t.stackTraceToString()}\n")
            } finally {
                running.set(false)
                removeKeepAliveOverlay()
                releaseLocks()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                exitProcess(0)
            }
        }, "pbh-jvm-main").start()
    }

    private fun stopPbhProcess() {
        running.set(false)
        removeKeepAliveOverlay()
        releaseLocks()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        // Terminate dedicated :pbh_core process cleanly to reclaim 100% of JVM memory
        exitProcess(0)
    }

    private fun syncKeepAliveOverlay(enabled: Boolean) {
        if (enabled && Settings.canDrawOverlays(this)) {
            attachKeepAliveOverlay()
        } else {
            removeKeepAliveOverlay()
        }
    }

    private fun attachKeepAliveOverlay() {
        mainHandler.post {
            if (overlayView != null) return@post
            if (!Settings.canDrawOverlays(this)) return@post
            try {
                val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
                val view = View(this).apply {
                    setBackgroundColor(Color.TRANSPARENT)
                }
                val params = WindowManager.LayoutParams(
                    1,
                    1,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = 0
                    y = 0
                }
                wm.addView(view, params)
                overlayView = view
            } catch (_: Exception) {
                overlayView = null
            }
        }
    }

    private fun removeKeepAliveOverlay() {
        val removeAction = {
            val view = overlayView
            if (view != null) {
                try {
                    val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
                    wm.removeViewImmediate(view)
                } catch (_: Exception) {
                } finally {
                    overlayView = null
                }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            removeAction()
        } else {
            mainHandler.post(removeAction)
        }
    }

    private fun acquireLocks() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PeerBanHelper::CoreWakeLock").apply {
            setReferenceCounted(false)
            acquire()
        }

        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        @Suppress("DEPRECATION")
        val lockMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        } else {
            WifiManager.WIFI_MODE_FULL_HIGH_PERF
        }
        wifiLock = wm.createWifiLock(lockMode, "PeerBanHelper::CoreWifiLock").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun releaseLocks() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        }
        try {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        } catch (_: Exception) {
        }
        wakeLock = null
        wifiLock = null
    }

    private fun createNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_desc)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildRunningNotification(port: Int): Notification {
        val lanIp = NetworkUtils.getLanIpv4Address()
        val url = "http://$lanIp:$port"
        val contentText = if (overlayView != null || (WrapperPrefs(this).keepAliveOverlayEnabled && Settings.canDrawOverlays(this))) {
            getString(R.string.notification_content_running_overlay, url)
        } else {
            getString(R.string.notification_content_running, url)
        }
        return buildNotification(contentText)
    }

    private fun updateRunningNotification(port: Int) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildRunningNotification(port))
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, PbhCoreService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(contentText)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, getString(R.string.action_stop), stopIntent)
            .build()
    }

    override fun onDestroy() {
        removeKeepAliveOverlay()
        releaseLocks()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.pbhbtn.peerbanhelper.android.action.START"
        const val ACTION_STOP = "com.pbhbtn.peerbanhelper.android.action.STOP"
        const val ACTION_SYNC_OVERLAY = "com.pbhbtn.peerbanhelper.android.action.SYNC_OVERLAY"
        const val EXTRA_OVERLAY_ENABLED = "extra_overlay_enabled"
        private const val CHANNEL_ID = "pbh_core_daemon"
        private const val NOTIFICATION_ID = 9898

        fun start(context: Context) {
            val prefs = WrapperPrefs(context)
            val intent = Intent(context, PbhCoreService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_OVERLAY_ENABLED, prefs.keepAliveOverlayEnabled)
            context.startForegroundService(intent)
        }

        fun syncOverlay(context: Context, enabled: Boolean) {
            val intent = Intent(context, PbhCoreService::class.java)
                .setAction(ACTION_SYNC_OVERLAY)
                .putExtra(EXTRA_OVERLAY_ENABLED, enabled)
            context.startService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, PbhCoreService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }
}
