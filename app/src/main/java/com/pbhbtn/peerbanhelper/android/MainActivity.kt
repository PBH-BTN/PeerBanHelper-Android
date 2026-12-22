package com.pbhbtn.peerbanhelper.android

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.pbhbtn.peerbanhelper.android.core.ArchiveExtractor
import com.pbhbtn.peerbanhelper.android.core.LogTailer
import com.pbhbtn.peerbanhelper.android.core.NetworkUtils
import com.pbhbtn.peerbanhelper.android.core.PbhConfigReader
import com.pbhbtn.peerbanhelper.android.core.ReleaseFetcher
import com.pbhbtn.peerbanhelper.android.core.WrapperPaths
import com.pbhbtn.peerbanhelper.android.core.WrapperPrefs
import com.pbhbtn.peerbanhelper.android.service.PbhCoreService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

class MainActivity : AppCompatActivity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var pollJob: Job? = null

    private lateinit var paths: WrapperPaths
    private lateinit var prefs: WrapperPrefs

    private lateinit var statusText: TextView
    private lateinit var lanUrlBadge: TextView
    private lateinit var toggleBtn: Button
    private lateinit var viewModeBtn: Button
    private lateinit var logsBtn: Button
    private lateinit var settingsBtn: Button
    private lateinit var batteryWarningText: TextView

    private lateinit var setupPanel: View
    private lateinit var setupStatusText: TextView
    private lateinit var setupProgress: ProgressBar
    private lateinit var setupActionBtn: Button
    private lateinit var setupLogPreview: TextView
    private lateinit var webView: WebView

    private var webUiLoaded = false
    private var isInstalling = false
    private var isStarting = false
    private var startRequestedAtMs = 0L
    private var defaultMobileUserAgent: String = ""
    private var currentLanUrl: String = "http://127.0.0.1:9898"
    private var lastSyncedAutoLoginToken: String? = null

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Best-effort notification permission */ }

    private val importZipLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            importLocalPbhZip(uri)
        }
    }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)
            val tempC = tempTenths / 10.0
            if (tempC >= 42.0) {
                batteryWarningText.text = getString(R.string.battery_temp_warning, tempC)
                batteryWarningText.visibility = View.VISIBLE
            } else {
                batteryWarningText.visibility = View.GONE
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        applySystemBarInsets()

        paths = WrapperPaths(this).also { it.ensureDirectories() }
        prefs = WrapperPrefs(this)

        bindViews()
        setupWebView()
        requestNotificationPermissionIfNeeded()

        registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))

        refreshUiState()
        startPollingLoop()
    }

    private fun applySystemBarInsets() {
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = false
        val topBar = findViewById<View>(R.id.topControlBar)
        val contentContainer = findViewById<View>(R.id.contentContainer)
        val baseLeftPadding = topBar.paddingLeft
        val baseTopPadding = topBar.paddingTop
        val baseRightPadding = topBar.paddingRight
        val baseBottomPadding = contentContainer.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.rootContainer)) { _, windowInsets ->
            val bars = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            topBar.setPadding(
                baseLeftPadding + bars.left,
                baseTopPadding + bars.top,
                baseRightPadding + bars.right,
                topBar.paddingBottom
            )
            contentContainer.setPadding(
                bars.left,
                0,
                bars.right,
                baseBottomPadding + bars.bottom
            )
            windowInsets
        }
    }

    private fun bindViews() {
        statusText = findViewById(R.id.statusText)
        lanUrlBadge = findViewById(R.id.lanUrlBadge)
        toggleBtn = findViewById(R.id.toggleBtn)
        viewModeBtn = findViewById(R.id.viewModeBtn)
        logsBtn = findViewById(R.id.logsBtn)
        settingsBtn = findViewById(R.id.settingsBtn)
        batteryWarningText = findViewById(R.id.batteryWarningText)

        setupPanel = findViewById(R.id.setupPanel)
        setupStatusText = findViewById(R.id.setupStatusText)
        setupProgress = findViewById(R.id.setupProgress)
        setupActionBtn = findViewById(R.id.setupActionBtn)
        setupLogPreview = findViewById(R.id.setupLogPreview)
        webView = findViewById(R.id.webView)

        lanUrlBadge.setOnClickListener {
            val url = currentLanUrl
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("PeerBanHelper WebUI", url))
            Toast.makeText(this, getString(R.string.copied_url, url), Toast.LENGTH_SHORT).show()
        }

        toggleBtn.setOnClickListener {
            scope.launch {
                val running = withContext(Dispatchers.IO) { NetworkUtils.isLocalPortOpen(prefs.port) }
                if (running || isStarting) {
                    isStarting = false
                    PbhCoreService.stop(this@MainActivity)
                    webUiLoaded = false
                    refreshUiState()
                    Toast.makeText(this@MainActivity, R.string.status_stopping, Toast.LENGTH_SHORT).show()
                } else {
                    ensureInstalledAndStart()
                }
            }
        }

        setupActionBtn.setOnClickListener {
            ensureInstalledAndStart()
        }

        viewModeBtn.setOnClickListener {
            val nextDesktop = !prefs.desktopWebViewMode
            prefs.desktopWebViewMode = nextDesktop
            applyWebViewMode(reload = webUiLoaded)
            Toast.makeText(
                this,
                if (nextDesktop) R.string.toast_switched_desktop else R.string.toast_switched_mobile,
                Toast.LENGTH_SHORT
            ).show()
        }
        logsBtn.setOnClickListener { showLogsDialog() }
        settingsBtn.setOnClickListener { showSettingsDialog() }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        defaultMobileUserAgent = webView.settings.userAgentString ?: ""
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
        }
        webView.webChromeClient = WebChromeClient()
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val host = request.url.host ?: return false
                if (host == "127.0.0.1" || host == "localhost") {
                    return false
                }
                startActivity(Intent(Intent.ACTION_VIEW, request.url))
                return true
            }

            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                CookieManager.getInstance().flush()
                injectViewportMeta(prefs.desktopWebViewMode)
                syncAutoLoginToken()
            }
        }
        applyWebViewMode(reload = false)
    }

    private fun applyWebViewMode(reload: Boolean) {
        val desktop = prefs.desktopWebViewMode
        // Button label shows the target mode user can switch to (or current mode clearly)
        viewModeBtn.text = getString(if (desktop) R.string.action_mode_mobile else R.string.action_mode_desktop)
        webView.settings.userAgentString = if (desktop) DESKTOP_USER_AGENT else defaultMobileUserAgent
        webView.settings.useWideViewPort = true
        webView.settings.loadWithOverviewMode = true
        if (reload) {
            injectViewportMeta(desktop)
            webView.reload()
        }
    }

    private fun injectViewportMeta(desktop: Boolean) {
        val content = if (desktop) {
            "width=1280, initial-scale=0.35, minimum-scale=0.25, maximum-scale=3.0, user-scalable=yes"
        } else {
            "width=device-width, initial-scale=1.0, user-scalable=yes"
        }
        val js = """
            (function() {
              var m = document.querySelector('meta[name="viewport"]');
              if (!m) {
                m = document.createElement('meta');
                m.name = 'viewport';
                document.head.appendChild(m);
              }
              m.setAttribute('content', '$content');
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun refreshUiState() {
        val lanIp = NetworkUtils.getLanIpv4Address()
        currentLanUrl = "http://$lanIp:${prefs.port}"
        lanUrlBadge.text = getString(R.string.lan_url_label, currentLanUrl)

        val jreReady = paths.isJreInstalled()
        val coreReady = paths.isCoreInstalled()

        if (!jreReady || !coreReady) {
            setupActionBtn.text = getString(R.string.action_download_and_start)
            setupStatusText.text = getString(
                R.string.setup_missing_components,
                if (jreReady) "OK" else "Missing",
                if (coreReady) prefs.installedPbhVersion.ifBlank { "OK" } else "Missing"
            )
        } else {
            setupActionBtn.text = getString(R.string.action_start_service)
            setupStatusText.text = getString(
                R.string.setup_ready_to_start,
                prefs.installedPbhVersion.ifBlank { "Local" },
                prefs.maxHeapMb
            )
        }
    }

    private fun startPollingLoop() {
        pollJob?.cancel()
        pollJob = scope.launch {
            while (isActive) {
                val port = prefs.port
                val portOpen = withContext(Dispatchers.IO) { NetworkUtils.isLocalPortOpen(port) }
                val lanIp = withContext(Dispatchers.IO) { NetworkUtils.getLanIpv4Address() }
                currentLanUrl = "http://$lanIp:$port"
                lanUrlBadge.text = getString(R.string.lan_url_label, currentLanUrl)

                if (portOpen) {
                    isStarting = false
                    statusText.text = getString(R.string.status_running_local, port)
                    toggleBtn.text = getString(R.string.action_stop)
                    setupPanel.visibility = View.GONE
                    webView.visibility = View.VISIBLE
                    if (!webUiLoaded) {
                        webUiLoaded = true
                        val token = withContext(Dispatchers.IO) { readPbhServerToken() }
                        val targetUrl = if (!token.isNullOrBlank()) {
                            "http://127.0.0.1:$port/?token=${Uri.encode(token)}"
                        } else {
                            "http://127.0.0.1:$port/"
                        }
                        webView.loadUrl(targetUrl)
                    }
                } else {
                    if (isStarting && System.currentTimeMillis() - startRequestedAtMs > 30_000L) {
                        isStarting = false
                    }
                    statusText.text = when {
                        isInstalling -> getString(R.string.status_downloading)
                        isStarting -> getString(R.string.status_starting)
                        else -> getString(R.string.status_stopped)
                    }
                    toggleBtn.text = if (isStarting) {
                        getString(R.string.action_stop)
                    } else {
                        getString(R.string.action_start)
                    }
                    webView.visibility = View.GONE
                    setupPanel.visibility = View.VISIBLE
                    if (!isInstalling && !isStarting) {
                        refreshUiState()
                    }
                    val tail = withContext(Dispatchers.IO) {
                        LogTailer.readTail(paths.wrapperLogFile, 4096)
                    }
                    if (tail.isNotBlank()) {
                        setupLogPreview.text = tail.takeLast(1200)
                    }
                }
                delay(2000)
            }
        }
    }

    private fun readPbhServerToken(): String? {
        val configFile = File(paths.dataDir, "config/config.yml")
        return PbhConfigReader.readServerToken(configFile)
    }

    private fun syncAutoLoginToken() {
        scope.launch {
            val token = withContext(Dispatchers.IO) { readPbhServerToken() } ?: return@launch
            val quoted = JSONObject.quote(token)
            val js = """
                (function() {
                  try {
                    var cur = localStorage.getItem('authToken');
                    if (cur !== $quoted) {
                      localStorage.setItem('authToken', $quoted);
                      return 'updated';
                    }
                    return 'same';
                  } catch (e) {
                    return 'err';
                  }
                })();
            """.trimIndent()
            webView.evaluateJavascript(js) { result ->
                if (result?.contains("updated") == true && lastSyncedAutoLoginToken != token) {
                    lastSyncedAutoLoginToken = token
                    CookieManager.getInstance().flush()
                    webView.reload()
                }
            }
        }
    }

    private fun ensureInstalledAndStart() {
        if (isInstalling) return

        val needInstall = !paths.isJreInstalled() || !paths.isCoreInstalled()
        val shouldCheckUpdate = !needInstall &&
            prefs.autoUpdateOnStart &&
            prefs.installedPbhVersion != "custom-local"

        if (!needInstall && !shouldCheckUpdate) {
            isStarting = true
            startRequestedAtMs = System.currentTimeMillis()
            setupStatusText.text = getString(R.string.status_booting_jvm)
            PbhCoreService.start(this)
            return
        }

        isInstalling = true
        setupActionBtn.isEnabled = false
        setupProgress.visibility = View.VISIBLE
        setupProgress.isIndeterminate = true

        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (!paths.isJreInstalled()) {
                        updateSetupMessage(getString(R.string.downloading_jre25))
                        val jreZip = File(paths.downloadCacheDir, "jre25-pojav.zip")
                        ReleaseFetcher.downloadFile(
                            urlString = ReleaseFetcher.JRE25_DOWNLOAD_URL,
                            targetFile = jreZip,
                            mirrorPrefix = prefs.githubMirrorPrefix
                        ) { done, total ->
                            updateProgress(done, total, getString(R.string.downloading_jre25))
                        }
                        updateSetupMessage(getString(R.string.extracting_jre25))
                        val jreVer = ArchiveExtractor.extractPojavJre25Zip(jreZip, paths.jreDir)
                        prefs.installedJreVersion = jreVer
                        jreZip.delete()
                    }

                    if (!paths.isCoreInstalled()) {
                        updateSetupMessage(getString(R.string.fetching_pbh_release))
                        val release = ReleaseFetcher.fetchLatestPbhRelease()
                        val pbhZip = File(paths.downloadCacheDir, release.assetName)
                        ReleaseFetcher.downloadFile(
                            urlString = release.downloadUrl,
                            targetFile = pbhZip,
                            mirrorPrefix = prefs.githubMirrorPrefix
                        ) { done, total ->
                            updateProgress(done, total, "PeerBanHelper ${release.tagName}")
                        }
                        updateSetupMessage(getString(R.string.extracting_pbh_core))
                        ArchiveExtractor.extractPbhZip(pbhZip, paths.coreDir)
                        prefs.installedPbhVersion = release.tagName
                        pbhZip.delete()
                    } else if (shouldCheckUpdate) {
                        try {
                            updateSetupMessage(getString(R.string.checking_pbh_update))
                            val release = ReleaseFetcher.fetchLatestPbhRelease()
                            if (release.tagName.isNotBlank() && release.tagName != prefs.installedPbhVersion) {
                                updateSetupMessage(getString(R.string.updating_pbh_version, release.tagName))
                                val pbhZip = File(paths.downloadCacheDir, release.assetName)
                                ReleaseFetcher.downloadFile(
                                    urlString = release.downloadUrl,
                                    targetFile = pbhZip,
                                    mirrorPrefix = prefs.githubMirrorPrefix
                                ) { done, total ->
                                    updateProgress(done, total, "PeerBanHelper ${release.tagName}")
                                }
                                updateSetupMessage(getString(R.string.extracting_pbh_core))
                                paths.coreBackupDir.deleteRecursively()
                                paths.coreDir.copyRecursively(paths.coreBackupDir, overwrite = true)
                                paths.coreDir.deleteRecursively()
                                paths.coreDir.mkdirs()
                                ArchiveExtractor.extractPbhZip(pbhZip, paths.coreDir)
                                pbhZip.delete()
                                prefs.installedPbhVersion = release.tagName
                            }
                        } catch (updateErr: Exception) {
                            // Never block startup if offline or GitHub API fails
                            paths.wrapperLogFile.appendText(
                                "[Wrapper] Auto-update check skipped: ${updateErr.message}\n"
                            )
                            withContext(Dispatchers.Main) {
                                Toast.makeText(
                                    this@MainActivity,
                                    R.string.update_check_skipped,
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                }
                isStarting = true
                startRequestedAtMs = System.currentTimeMillis()
                setupStatusText.text = getString(R.string.status_booting_jvm)
                PbhCoreService.start(this@MainActivity)
            } catch (e: Exception) {
                setupStatusText.text = getString(R.string.install_failed, e.message ?: "Unknown error")
                Toast.makeText(this@MainActivity, e.message, Toast.LENGTH_LONG).show()
            } finally {
                isInstalling = false
                setupActionBtn.isEnabled = true
                setupProgress.visibility = View.GONE
                if (!isStarting) {
                    refreshUiState()
                }
            }
        }
    }

    private fun updateLatestPbhCore() {
        if (isInstalling) return
        isInstalling = true
        PbhCoreService.stop(this)
        webUiLoaded = false
        setupProgress.visibility = View.VISIBLE
        setupProgress.isIndeterminate = true

        scope.launch {
            try {
                val tag = withContext(Dispatchers.IO) {
                    val release = ReleaseFetcher.fetchLatestPbhRelease()
                    val pbhZip = File(paths.downloadCacheDir, release.assetName)
                    ReleaseFetcher.downloadFile(
                        urlString = release.downloadUrl,
                        targetFile = pbhZip,
                        mirrorPrefix = prefs.githubMirrorPrefix
                    ) { done, total ->
                        updateProgress(done, total, "PeerBanHelper ${release.tagName}")
                    }
                    // Backup current core before replacing
                    if (paths.isCoreInstalled()) {
                        paths.coreBackupDir.deleteRecursively()
                        paths.coreDir.copyRecursively(paths.coreBackupDir, overwrite = true)
                    }
                    paths.coreDir.deleteRecursively()
                    paths.coreDir.mkdirs()
                    ArchiveExtractor.extractPbhZip(pbhZip, paths.coreDir)
                    pbhZip.delete()
                    prefs.installedPbhVersion = release.tagName
                    release.tagName
                }
                Toast.makeText(this@MainActivity, getString(R.string.update_success, tag), Toast.LENGTH_SHORT).show()
                PbhCoreService.start(this@MainActivity)
            } catch (e: Exception) {
                Toast.makeText(this@MainActivity, getString(R.string.install_failed, e.message ?: ""), Toast.LENGTH_LONG).show()
            } finally {
                isInstalling = false
                setupProgress.visibility = View.GONE
                refreshUiState()
            }
        }
    }

    private fun rollbackCore() {
        if (!paths.hasCoreBackup()) {
            Toast.makeText(this, R.string.no_backup_available, Toast.LENGTH_SHORT).show()
            return
        }
        PbhCoreService.stop(this)
        webUiLoaded = false
        scope.launch(Dispatchers.IO) {
            paths.coreDir.deleteRecursively()
            paths.coreBackupDir.copyRecursively(paths.coreDir, overwrite = true)
            withContext(Dispatchers.Main) {
                Toast.makeText(this@MainActivity, R.string.rollback_done, Toast.LENGTH_SHORT).show()
                PbhCoreService.start(this@MainActivity)
            }
        }
    }

    private fun importLocalPbhZip(uri: Uri) {
        PbhCoreService.stop(this)
        webUiLoaded = false
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val tempZip = File(paths.downloadCacheDir, "imported_pbh.zip")
                    contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(tempZip).use { output -> input.copyTo(output) }
                    }
                    paths.coreDir.deleteRecursively()
                    paths.coreDir.mkdirs()
                    ArchiveExtractor.extractPbhZip(tempZip, paths.coreDir)
                    tempZip.delete()
                    prefs.installedPbhVersion = "custom-local"
                }
                Toast.makeText(this@MainActivity, R.string.import_success, Toast.LENGTH_SHORT).show()
                refreshUiState()
            } catch (e: Exception) {
                Toast.makeText(this@MainActivity, getString(R.string.install_failed, e.message ?: ""), Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun updateSetupMessage(msg: String) {
        scope.launch(Dispatchers.Main) {
            setupStatusText.text = msg
        }
    }

    private fun updateProgress(done: Long, total: Long, label: String) {
        scope.launch(Dispatchers.Main) {
            if (total > 0) {
                val pct = ((done * 100) / total).toInt().coerceIn(0, 100)
                setupProgress.isIndeterminate = false
                setupProgress.progress = pct
                setupStatusText.text = "$label ($pct%)"
            } else {
                setupProgress.isIndeterminate = true
                setupStatusText.text = "$label (${done / 1024} KB)"
            }
        }
    }

    private fun showLogsDialog() {
        scope.launch {
            val content = withContext(Dispatchers.IO) {
                LogTailer.readTail(paths.wrapperLogFile, 48 * 1024).ifBlank {
                    getString(R.string.logs_empty)
                }
            }
            val tv = TextView(this@MainActivity).apply {
                text = content
                textSize = 11f
                setPadding(32, 24, 32, 24)
                setTextIsSelectable(true)
            }
            val scroll = ScrollView(this@MainActivity).apply {
                addView(tv)
                post { fullScroll(View.FOCUS_DOWN) }
            }
            AlertDialog.Builder(this@MainActivity)
                .setTitle(R.string.logs_title)
                .setView(scroll)
                .setPositiveButton(android.R.string.ok, null)
                .show()
        }
    }

    @SuppressLint("UseSwitchCompatOrMaterialCode")
    private fun showSettingsDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }

        val heapLabel = TextView(this).apply { text = getString(R.string.setting_heap_mb) }
        val heapInput = EditText(this).apply {
            setText(prefs.maxHeapMb.toString())
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }

        val portLabel = TextView(this).apply { text = getString(R.string.setting_port) }
        val portInput = EditText(this).apply {
            setText(prefs.port.toString())
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }

        val mirrorLabel = TextView(this).apply { text = getString(R.string.setting_github_mirror) }
        val mirrorInput = EditText(this).apply {
            hint = "https://gh-proxy.com/"
            setText(prefs.githubMirrorPrefix)
        }

        val autoUpdateSwitch = Switch(this).apply {
            text = getString(R.string.setting_auto_update_on_start)
            isChecked = prefs.autoUpdateOnStart
            setPadding(0, 16, 0, 8)
        }

        val bootSwitch = Switch(this).apply {
            text = getString(R.string.setting_auto_start_boot)
            isChecked = prefs.autoStartOnBoot
            setPadding(0, 8, 0, 16)
        }

        val batteryBtn = Button(this).apply {
            text = getString(R.string.setting_ignore_battery_opt)
            setOnClickListener { requestIgnoreBatteryOptimization() }
        }

        val updateBtn = Button(this).apply {
            text = getString(R.string.setting_update_core)
            setOnClickListener { updateLatestPbhCore() }
        }

        val importBtn = Button(this).apply {
            text = getString(R.string.setting_import_local_zip)
            setOnClickListener { importZipLauncher.launch(arrayOf("application/zip")) }
        }

        val rollbackBtn = Button(this).apply {
            text = getString(R.string.setting_rollback_core)
            isEnabled = paths.hasCoreBackup()
            setOnClickListener { rollbackCore() }
        }

        val githubBtn = Button(this).apply {
            text = getString(R.string.setting_github_repo)
            setOnClickListener {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(GITHUB_REPO_URL)))
                } catch (_: Exception) {
                    Toast.makeText(this@MainActivity, GITHUB_REPO_URL, Toast.LENGTH_LONG).show()
                }
            }
        }

        listOf(
            heapLabel, heapInput,
            portLabel, portInput,
            mirrorLabel, mirrorInput,
            autoUpdateSwitch, bootSwitch, batteryBtn, updateBtn, importBtn, rollbackBtn, githubBtn
        ).forEach { container.addView(it) }

        AlertDialog.Builder(this)
            .setTitle(R.string.settings_title)
            .setView(ScrollView(this).apply { addView(container) })
            .setPositiveButton(R.string.action_save) { _, _ ->
                heapInput.text.toString().toIntOrNull()?.let { prefs.maxHeapMb = it }
                portInput.text.toString().toIntOrNull()?.let { prefs.port = it }
                prefs.githubMirrorPrefix = mirrorInput.text.toString()
                prefs.autoUpdateOnStart = autoUpdateSwitch.isChecked
                prefs.autoStartOnBoot = bootSwitch.isChecked
                refreshUiState()
                Toast.makeText(this, R.string.settings_saved_restart_hint, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    @SuppressLint("BatteryLife")
    private fun requestIgnoreBatteryOptimization() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            Toast.makeText(this, R.string.battery_opt_already_ignored, Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:$packageName")
        }
        startActivity(intent)
    }

    override fun onPause() {
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onStop() {
        CookieManager.getInstance().flush()
        super.onStop()
    }

    override fun onDestroy() {
        unregisterReceiver(batteryReceiver)
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val GITHUB_REPO_URL = "https://github.com/PBH-BTN/PeerBanHelper-Android"
        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
