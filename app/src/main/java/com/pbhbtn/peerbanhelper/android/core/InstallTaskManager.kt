package com.pbhbtn.peerbanhelper.android.core

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.pbhbtn.peerbanhelper.android.MainActivity
import com.pbhbtn.peerbanhelper.android.R
import com.pbhbtn.peerbanhelper.android.service.PbhCoreService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

object InstallTaskManager {

    enum class Phase {
        IDLE,
        CHECKING,
        DOWNLOADING,
        EXTRACTING,
        COMPLETED,
        FAILED
    }

    data class InstallState(
        val phase: Phase = Phase.IDLE,
        val message: String = "",
        val progressPercent: Int = -1,
        val downloadedBytes: Long = 0L,
        val totalBytes: Long = -1L,
        val errorMessage: String? = null,
        val completedTag: String? = null,
        val startedService: Boolean = false
    ) {
        val isRunning: Boolean
            get() = phase == Phase.CHECKING || phase == Phase.DOWNLOADING || phase == Phase.EXTRACTING
    }

    private const val CHANNEL_ID = "pbh_download_progress"
    private const val NOTIFICATION_ID = 9899
    private const val NOTIF_UPDATE_INTERVAL_MS = 400L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = AtomicBoolean(false)
    private val _state = MutableStateFlow(InstallState())
    val state: StateFlow<InstallState> = _state.asStateFlow()

    @Volatile
    private var lastNotifUpdateMs = 0L

    @Volatile
    private var lastNotifPercent = -2

    fun startInstallOrUpdateAndLaunch(context: Context): Boolean {
        if (!running.compareAndSet(false, true)) {
            return false
        }
        val appContext = context.applicationContext
        val paths = WrapperPaths(appContext).also { it.ensureDirectories() }
        val prefs = WrapperPrefs(appContext)

        scope.launch {
            try {
                val needInstall = !paths.isJreInstalled() || !paths.isCoreInstalled()
                val shouldCheckUpdate = !needInstall &&
                    prefs.autoUpdateOnStart &&
                    prefs.installedPbhVersion != "custom-local"

                if (!paths.isJreInstalled()) {
                    val label = appContext.getString(R.string.downloading_jre25)
                    emitState(
                        appContext,
                        InstallState(phase = Phase.DOWNLOADING, message = label, progressPercent = -1),
                        forceNotify = true
                    )
                    val jreZip = File(paths.downloadCacheDir, "jre25-pojav.zip")
                    ReleaseFetcher.downloadFile(
                        urlString = ReleaseFetcher.JRE25_DOWNLOAD_URL,
                        targetFile = jreZip,
                        mirrorPrefix = prefs.githubMirrorPrefix
                    ) { done, total ->
                        emitProgress(appContext, done, total, label)
                    }
                    val extractMsg = appContext.getString(R.string.extracting_jre25)
                    emitState(
                        appContext,
                        InstallState(phase = Phase.EXTRACTING, message = extractMsg, progressPercent = -1),
                        forceNotify = true
                    )
                    val jreVer = ArchiveExtractor.extractPojavJre25Zip(jreZip, paths.jreDir)
                    prefs.installedJreVersion = jreVer
                    jreZip.delete()
                }

                if (!paths.isCoreInstalled()) {
                    val fetchMsg = appContext.getString(R.string.fetching_pbh_release)
                    emitState(
                        appContext,
                        InstallState(phase = Phase.CHECKING, message = fetchMsg, progressPercent = -1),
                        forceNotify = true
                    )
                    val release = ReleaseFetcher.fetchLatestPbhRelease()
                    val label = "PeerBanHelper ${release.tagName}"
                    val pbhZip = File(paths.downloadCacheDir, release.assetName)
                    ReleaseFetcher.downloadFile(
                        urlString = release.downloadUrl,
                        targetFile = pbhZip,
                        mirrorPrefix = prefs.githubMirrorPrefix
                    ) { done, total ->
                        emitProgress(appContext, done, total, label)
                    }
                    val extractMsg = appContext.getString(R.string.extracting_pbh_core)
                    emitState(
                        appContext,
                        InstallState(phase = Phase.EXTRACTING, message = extractMsg, progressPercent = -1),
                        forceNotify = true
                    )
                    ArchiveExtractor.extractPbhZip(pbhZip, paths.coreDir)
                    prefs.installedPbhVersion = release.tagName
                    pbhZip.delete()
                } else if (shouldCheckUpdate) {
                    try {
                        val checkMsg = appContext.getString(R.string.checking_pbh_update)
                        emitState(
                            appContext,
                            InstallState(phase = Phase.CHECKING, message = checkMsg, progressPercent = -1),
                            forceNotify = true
                        )
                        val release = ReleaseFetcher.fetchLatestPbhRelease()
                        if (release.tagName.isNotBlank() && release.tagName != prefs.installedPbhVersion) {
                            val updateMsg = appContext.getString(R.string.updating_pbh_version, release.tagName)
                            emitState(
                                appContext,
                                InstallState(phase = Phase.DOWNLOADING, message = updateMsg, progressPercent = -1),
                                forceNotify = true
                            )
                            val pbhZip = File(paths.downloadCacheDir, release.assetName)
                            ReleaseFetcher.downloadFile(
                                urlString = release.downloadUrl,
                                targetFile = pbhZip,
                                mirrorPrefix = prefs.githubMirrorPrefix
                            ) { done, total ->
                                emitProgress(appContext, done, total, "PeerBanHelper ${release.tagName}")
                            }
                            val extractMsg = appContext.getString(R.string.extracting_pbh_core)
                            emitState(
                                appContext,
                                InstallState(phase = Phase.EXTRACTING, message = extractMsg, progressPercent = -1),
                                forceNotify = true
                            )
                            paths.coreBackupDir.deleteRecursively()
                            paths.coreDir.copyRecursively(paths.coreBackupDir, overwrite = true)
                            paths.coreDir.deleteRecursively()
                            paths.coreDir.mkdirs()
                            ArchiveExtractor.extractPbhZip(pbhZip, paths.coreDir)
                            pbhZip.delete()
                            prefs.installedPbhVersion = release.tagName
                        }
                    } catch (updateErr: Exception) {
                        paths.wrapperLogFile.appendText(
                            "[Wrapper] Auto-update check skipped: ${updateErr.message}\n"
                        )
                    }
                }

                PbhCoreService.start(appContext)
                val doneMsg = appContext.getString(R.string.status_booting_jvm)
                _state.value = InstallState(
                    phase = Phase.COMPLETED,
                    message = doneMsg,
                    progressPercent = 100,
                    completedTag = prefs.installedPbhVersion.ifBlank { null },
                    startedService = true
                )
                postTerminalNotification(
                    appContext,
                    title = appContext.getString(R.string.download_notif_done_title),
                    text = appContext.getString(R.string.download_notif_done_text)
                )
            } catch (e: Exception) {
                val err = e.message ?: "Unknown error"
                val failMsg = appContext.getString(R.string.install_failed, err)
                _state.value = InstallState(
                    phase = Phase.FAILED,
                    message = failMsg,
                    errorMessage = err
                )
                postTerminalNotification(
                    appContext,
                    title = appContext.getString(R.string.download_notif_failed_title),
                    text = err
                )
            } finally {
                running.set(false)
            }
        }
        return true
    }

    fun startForceUpdateCore(context: Context): Boolean {
        if (!running.compareAndSet(false, true)) {
            return false
        }
        val appContext = context.applicationContext
        val paths = WrapperPaths(appContext).also { it.ensureDirectories() }
        val prefs = WrapperPrefs(appContext)

        PbhCoreService.stop(appContext)

        scope.launch {
            try {
                val fetchMsg = appContext.getString(R.string.fetching_pbh_release)
                emitState(
                    appContext,
                    InstallState(phase = Phase.CHECKING, message = fetchMsg, progressPercent = -1),
                    forceNotify = true
                )
                val release = ReleaseFetcher.fetchLatestPbhRelease()
                val label = "PeerBanHelper ${release.tagName}"
                val pbhZip = File(paths.downloadCacheDir, release.assetName)
                ReleaseFetcher.downloadFile(
                    urlString = release.downloadUrl,
                    targetFile = pbhZip,
                    mirrorPrefix = prefs.githubMirrorPrefix
                ) { done, total ->
                    emitProgress(appContext, done, total, label)
                }
                val extractMsg = appContext.getString(R.string.extracting_pbh_core)
                emitState(
                    appContext,
                    InstallState(phase = Phase.EXTRACTING, message = extractMsg, progressPercent = -1),
                    forceNotify = true
                )
                if (paths.isCoreInstalled()) {
                    paths.coreBackupDir.deleteRecursively()
                    paths.coreDir.copyRecursively(paths.coreBackupDir, overwrite = true)
                }
                paths.coreDir.deleteRecursively()
                paths.coreDir.mkdirs()
                ArchiveExtractor.extractPbhZip(pbhZip, paths.coreDir)
                pbhZip.delete()
                prefs.installedPbhVersion = release.tagName

                PbhCoreService.start(appContext)
                val successMsg = appContext.getString(R.string.update_success, release.tagName)
                _state.value = InstallState(
                    phase = Phase.COMPLETED,
                    message = successMsg,
                    progressPercent = 100,
                    completedTag = release.tagName,
                    startedService = true
                )
                postTerminalNotification(
                    appContext,
                    title = appContext.getString(R.string.download_notif_done_title),
                    text = successMsg
                )
            } catch (e: Exception) {
                val err = e.message ?: "Unknown error"
                val failMsg = appContext.getString(R.string.install_failed, err)
                _state.value = InstallState(
                    phase = Phase.FAILED,
                    message = failMsg,
                    errorMessage = err
                )
                postTerminalNotification(
                    appContext,
                    title = appContext.getString(R.string.download_notif_failed_title),
                    text = err
                )
            } finally {
                running.set(false)
            }
        }
        return true
    }

    fun acknowledgeTerminalState() {
        val current = _state.value
        if (current.phase == Phase.COMPLETED || current.phase == Phase.FAILED) {
            _state.value = InstallState()
        }
    }

    private fun emitProgress(context: Context, done: Long, total: Long, label: String) {
        val (pct, msg) = if (total > 0) {
            val p = ((done * 100) / total).toInt().coerceIn(0, 100)
            p to "$label ($p%)"
        } else {
            -1 to "$label (${done / 1024} KB)"
        }
        emitState(
            context,
            InstallState(
                phase = Phase.DOWNLOADING,
                message = msg,
                progressPercent = pct,
                downloadedBytes = done,
                totalBytes = total
            ),
            forceNotify = (pct == 100)
        )
    }

    private fun emitState(context: Context, state: InstallState, forceNotify: Boolean) {
        _state.value = state
        val now = System.currentTimeMillis()
        val shouldNotify = forceNotify ||
            (now - lastNotifUpdateMs >= NOTIF_UPDATE_INTERVAL_MS) ||
            (state.progressPercent >= 0 && state.progressPercent != lastNotifPercent && state.progressPercent % 5 == 0)
        if (shouldNotify) {
            lastNotifUpdateMs = now
            lastNotifPercent = state.progressPercent
            postProgressNotification(context, state)
        }
    }

    private fun canPostNotifications(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun ensureChannel(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.download_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = context.getString(R.string.download_channel_desc)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun openAppPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun postProgressNotification(context: Context, state: InstallState) {
        if (!canPostNotifications(context)) return
        ensureChannel(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val indeterminate = state.progressPercent < 0
        val progress = if (indeterminate) 0 else state.progressPercent
        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(context.getString(R.string.download_notif_title))
            .setContentText(state.message)
            .setProgress(100, progress, indeterminate)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setAutoCancel(false)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openAppPendingIntent(context))
            .build()
        nm.notify(NOTIFICATION_ID, notif)
    }

    private fun postTerminalNotification(context: Context, title: String, text: String) {
        if (!canPostNotifications(context)) return
        ensureChannel(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(text)
            .setProgress(0, 0, false)
            .setOngoing(false)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(openAppPendingIntent(context))
            .build()
        nm.notify(NOTIFICATION_ID, notif)
    }
}
