package com.pbhbtn.peerbanhelper.android.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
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
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopPbhProcess()
                return START_NOT_STICKY
            }
            ACTION_START, null -> {
                startPbhProcess()
                return START_STICKY
            }
        }
        return START_NOT_STICKY
    }

    private fun startPbhProcess() {
        val paths = WrapperPaths(this)
        paths.ensureDirectories()
        val prefs = WrapperPrefs(this)
        val port = prefs.port

        createNotificationChannel()
        val lanIp = NetworkUtils.getLanIpv4Address()
        val notification = buildNotification("WebUI: http://$lanIp:$port")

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
                releaseLocks()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                exitProcess(0)
            }
        }, "pbh-jvm-main").start()
    }

    private fun stopPbhProcess() {
        running.set(false)
        releaseLocks()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        // Terminate dedicated :pbh_core process cleanly to reclaim 100% of JVM memory
        exitProcess(0)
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
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, getString(R.string.action_stop), stopIntent)
            .build()
    }

    override fun onDestroy() {
        releaseLocks()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.pbhbtn.peerbanhelper.android.action.START"
        const val ACTION_STOP = "com.pbhbtn.peerbanhelper.android.action.STOP"
        private const val CHANNEL_ID = "pbh_core_daemon"
        private const val NOTIFICATION_ID = 9898

        fun start(context: Context) {
            val intent = Intent(context, PbhCoreService::class.java).setAction(ACTION_START)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, PbhCoreService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }
}
