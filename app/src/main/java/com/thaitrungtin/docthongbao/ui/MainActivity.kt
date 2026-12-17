package com.thaitrungtin.docthongbao.ui

import android.Manifest
import android.app.StatusBarManager
import android.app.TimePickerDialog
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.thaitrungtin.docthongbao.BuildConfig
import com.thaitrungtin.docthongbao.R
import com.thaitrungtin.docthongbao.core.AppUpdater
import com.thaitrungtin.docthongbao.core.AutoDismissEvaluator
import com.thaitrungtin.docthongbao.core.BankNotificationParser
import com.thaitrungtin.docthongbao.core.BankSpeechConfig
import com.thaitrungtin.docthongbao.core.DeviceCalendarReader
import com.thaitrungtin.docthongbao.core.DeviceStatusReader
import com.thaitrungtin.docthongbao.core.HyperIslandBridge
import com.thaitrungtin.docthongbao.core.NetBlockPolicy
import com.thaitrungtin.docthongbao.core.NotificationFormatter
import com.thaitrungtin.docthongbao.core.NotificationPayload
import com.thaitrungtin.docthongbao.core.OemSettingsHelper
import com.thaitrungtin.docthongbao.core.SpeechOptions
import com.thaitrungtin.docthongbao.core.TtsVoiceState
import com.thaitrungtin.docthongbao.core.UpdateCheckResult
import com.thaitrungtin.docthongbao.core.UpdateInfo
import com.thaitrungtin.docthongbao.core.VoiceSpeaker
import com.thaitrungtin.docthongbao.core.WeatherClient
import com.thaitrungtin.docthongbao.core.WeatherParser
import com.thaitrungtin.docthongbao.core.WidgetColorPalette
import com.thaitrungtin.docthongbao.data.AppPriority
import com.thaitrungtin.docthongbao.data.AppSettings
import com.thaitrungtin.docthongbao.data.AudioChannelMode
import com.thaitrungtin.docthongbao.data.BankReadStyle
import com.thaitrungtin.docthongbao.data.ImportantReadMode
import com.thaitrungtin.docthongbao.data.ScreenCondition
import com.thaitrungtin.docthongbao.data.SpeechLogStore
import com.thaitrungtin.docthongbao.data.WidgetLayoutStyle
import com.thaitrungtin.docthongbao.data.WidgetPrefs
import com.thaitrungtin.docthongbao.data.WidgetThemeStyle
import com.thaitrungtin.docthongbao.island.IslandOverlayManager
import com.thaitrungtin.docthongbao.service.AppNetBlockVpnService
import com.thaitrungtin.docthongbao.service.NetBlockTileService
import com.thaitrungtin.docthongbao.service.NotificationReaderService
import com.thaitrungtin.docthongbao.service.QuickToggleTileService
import com.thaitrungtin.docthongbao.widget.HomeInfoWidgetProvider
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private enum class Tab { VOICE, WIDGET, CONNECT }
    private enum class VoiceSubTab { OVERVIEW, APPS, SETTINGS }
    private enum class ConnectSubTab { NET_BLOCK, SYSTEM }
    private enum class AppFilter { ALL, ENABLED, BANK, IMPORTANT, MUTED }
    private enum class NetAppFilter { ALL, PINNED_OR_BLOCKED }

    private lateinit var settings: AppSettings
    private lateinit var widgetPrefs: WidgetPrefs
    private lateinit var speaker: VoiceSpeaker

    private val bgExecutor = Executors.newSingleThreadExecutor()
    private val updateExecutor = Executors.newSingleThreadExecutor()
    private val uiHandler = Handler(Looper.getMainLooper())
    private val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())

    private var isCheckingUpdate = false
    private var isRefreshingWidget = false
    private var isUiResumed = false
    private var pendingUpdateInfo: UpdateInfo? = null

    private val widgetTabTicker: Runnable = object : Runnable {
        override fun run() {
            if (!isUiResumed || activeTab != Tab.WIDGET) return
            refreshWidgetTabUi()
            uiHandler.postDelayed(this, 3_000L)
        }
    }

    private var activeTab = Tab.VOICE
    private var voiceSubTab = VoiceSubTab.OVERVIEW
    private var connectSubTab = ConnectSubTab.NET_BLOCK
    private var appFilter = AppFilter.ALL
    private var searchQuery = ""
    private var showSystemApps = false
    private var netAppFilter = NetAppFilter.ALL
    private var netSearchQuery = ""
    private var netShowSystemApps = false
    private var allInstalledApps: List<InstalledAppInfo> = emptyList()
    private var installedAppMap: Map<String, InstalledAppInfo> = emptyMap()
    private var displayedPackageOrder: List<String> = emptyList()
    private var displayedNetPackageOrder: List<String> = emptyList()
    private var appsLoaded = false

    private lateinit var appAdapter: AppListAdapter
    private lateinit var netAppAdapter: AppListAdapter

    // Top 3 Main Tabs & Header
    private lateinit var tvHeaderBadge: TextView
    private lateinit var tvTabVoice: TextView
    private lateinit var tvTabWidget: TextView
    private lateinit var tvTabConnect: TextView
    private lateinit var indTabVoice: View
    private lateinit var indTabWidget: View
    private lateinit var indTabConnect: View
    private lateinit var panelVoice: View
    private lateinit var panelWidget: View
    private lateinit var panelConnect: View

    // Voice sub-tabs & panels
    private lateinit var subTabVoiceOverview: TextView
    private lateinit var subTabVoiceApps: TextView
    private lateinit var subTabVoiceSettings: TextView
    private lateinit var panelHome: View
    private lateinit var panelApps: View
    private lateinit var panelSettings: View

    // Connect sub-tabs & panels
    private lateinit var subTabConnectNet: TextView
    private lateinit var subTabConnectSystem: TextView
    private lateinit var panelConnectNet: View
    private lateinit var panelConnectSystem: View

    // Widget views
    private lateinit var widgetPreviewInclude: View
    private lateinit var tvWidgetActiveCount: TextView
    private lateinit var btnPinWidget: TextView
    private lateinit var btnRefreshWidget: TextView
    private lateinit var optWidgetLight: TextView
    private lateinit var optWidgetDark: TextView
    private lateinit var optWidgetTranslucent: TextView
    private lateinit var optWidgetTransparent: TextView
    private lateinit var optWidgetAuto: TextView
    private lateinit var optWidgetTimeOfDay: TextView
    private lateinit var optLayoutHybrid: TextView
    private lateinit var optLayoutRings: TextView
    private lateinit var optLayoutBars: TextView
    private lateinit var tvWidgetHeadsetStatus: TextView
    private lateinit var tvWidgetMemoryStatus: TextView
    private lateinit var tvWidgetWeatherStatus: TextView
    private lateinit var tvWidgetLocPerm: TextView
    private lateinit var btnGrantWidgetLoc: TextView
    private lateinit var tvWidgetBtPerm: TextView
    private lateinit var btnGrantWidgetBt: TextView
    private lateinit var tvWidgetCalPerm: TextView
    private lateinit var btnGrantWidgetCal: TextView

    // Lockscreen pass-through Widget & Delivery views
    private lateinit var swLockscreenWidget: SwitchCompat
    private lateinit var swLockscreenDelivery: SwitchCompat
    private lateinit var tvLockscreenStatus: TextView
    private lateinit var btnCalibrateLockscreen: TextView
    private var syncingIslandModeSwitches = false

    // Native Xiaomi HyperIsland views (optional secondary mode)
    private lateinit var swHyperIslandNative: SwitchCompat
    private lateinit var tvHyperIslandStatus: TextView
    private lateinit var btnOpenHyperIslandSettings: TextView
    private lateinit var btnTestHyperIsland: TextView
    private lateinit var btnPreviewFloatingWidget: TextView

    // Dynamic Island views inside Widget tab
    private lateinit var swIslandEnabled: SwitchCompat
    private lateinit var tvIslandAccPerm: TextView
    private lateinit var btnGrantIslandAcc: TextView
    private lateinit var divIslandOverlayPerm: View
    private lateinit var rowIslandOverlayPerm: View
    private lateinit var tvIslandOverlayPerm: TextView
    private lateinit var btnGrantIslandOverlay: TextView
    private lateinit var islandOptionsContainer: View
    private lateinit var swIslandDelivery: SwitchCompat
    private lateinit var swIslandMusic: SwitchCompat
    private lateinit var swIslandAlwaysIdle: SwitchCompat
    private lateinit var tvIslandMeasureStatus: TextView
    private lateinit var btnCalibrateIsland: TextView
    private lateinit var tvIslandIdleMeasureStatus: TextView
    private lateinit var btnCalibrateIslandIdle: TextView
    private lateinit var btnTestIslandDelivery: TextView

    // Voice Overview views
    private lateinit var swMaster: SwitchCompat
    private lateinit var tvPermStatus: TextView
    private lateinit var btnGrantPerm: TextView
    private lateinit var tvTtsStatus: TextView
    private lateinit var btnOpenTtsHome: TextView
    private lateinit var tvRuleSummary: TextView
    private lateinit var tvRecentEmpty: TextView
    private lateinit var recentLogList: LinearLayout

    // Voice Apps views
    private lateinit var chipAll: TextView
    private lateinit var chipEnabled: TextView
    private lateinit var chipBank: TextView
    private lateinit var chipImportant: TextView
    private lateinit var chipMuted: TextView
    private lateinit var tvAppsState: TextView
    private lateinit var rvApps: RecyclerView

    // Connect / NetBlock views
    private lateinit var tvNetBlockStatus: TextView
    private lateinit var swNetBlockMaster: SwitchCompat
    private lateinit var chipNetAll: TextView
    private lateinit var chipNetPinned: TextView
    private lateinit var tvNetAppsState: TextView
    private lateinit var rvNetApps: RecyclerView
    private var syncingNetBlockSwitches = false

    private val vpnConsentLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            settings.netBlockEnabled = true
            val started = AppNetBlockVpnService.startOrRefresh(this)
            if (started) {
                Toast.makeText(
                    this,
                    "Đã bật Chặn mạng cục bộ (chỉ ngắt mạng các app đã chọn · FCM vẫn hoạt động)",
                    Toast.LENGTH_LONG
                ).show()
            }
        } else {
            settings.netBlockEnabled = false
            Toast.makeText(this, "Bạn chưa cấp quyền VPN cục bộ để chặn mạng ứng dụng", Toast.LENGTH_SHORT).show()
        }
        refreshNetBlockUi()
        if (appsLoaded) refreshNetFilteredApps(rebuildFilter = false)
    }

    private val netBlockStateListener: (Boolean) -> Unit = {
        runOnUiThread {
            refreshNetBlockUi()
            if (appsLoaded) refreshNetFilteredApps(rebuildFilter = false)
        }
    }

    // Settings views — Bank dedicated section
    private lateinit var swBankEnabled: SwitchCompat
    private lateinit var bankOptionsContainer: View
    private lateinit var rgBankStyle: RadioGroup
    private lateinit var swBankOnlyIn: SwitchCompat
    private lateinit var swBankSkipPromos: SwitchCompat

    // Settings views — General
    private lateinit var optDefaultNormal: TextView
    private lateinit var optDefaultMuted: TextView
    private lateinit var rgImportantMode: RadioGroup
    private lateinit var tvDelayValue: TextView
    private lateinit var sbDelay: SeekBar
    private lateinit var tvCooldownValue: TextView
    private lateinit var tvAutoDismissDesc: TextView
    private lateinit var tvAutoDismissValue: TextView
    private lateinit var swAutoDismissOnlyUnlocked: SwitchCompat
    private lateinit var tvRateValue: TextView
    private lateinit var sbRate: SeekBar
    private lateinit var tvPitchValue: TextView
    private lateinit var sbPitch: SeekBar
    private lateinit var optChannelMedia: TextView
    private lateinit var optChannelNotif: TextView
    private lateinit var swKeepAlive: SwitchCompat
    private lateinit var swRespectSilent: SwitchCompat
    private lateinit var swRespectDnd: SwitchCompat
    private lateinit var optScreenBoth: TextView
    private lateinit var optScreenOff: TextView
    private lateinit var optScreenOn: TextView
    private lateinit var swOnlyHeadphones: SwitchCompat
    private lateinit var swQuietHours: SwitchCompat
    private lateinit var quietHoursRangeContainer: View
    private lateinit var btnQuietStart: TextView
    private lateinit var btnQuietEnd: TextView
    private lateinit var tvPermSettingsStatus: TextView
    private lateinit var tvBatteryStatus: TextView
    private lateinit var tvUpdateStatus: TextView

    private val logListener: () -> Unit = {
        runOnUiThread { renderRecentLogs() }
    }

    private val connectionListener: (Boolean) -> Unit = {
        runOnUiThread { refreshStatusAndSummary() }
    }

    private val masterTileListener: (Boolean) -> Unit = { enabled ->
        runOnUiThread {
            if (swMaster.isChecked != enabled) {
                swMaster.isChecked = enabled
            }
            refreshStatusAndSummary()
        }
    }

    private data class InstalledAppInfo(
        val packageName: String,
        val rawName: String,
        val isSystem: Boolean
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        settings = AppSettings(this)
        widgetPrefs = WidgetPrefs(this)
        speaker = VoiceSpeaker.getInstance(this)

        applyEdgeToEdgeInsets()
        bindTabs()
        bindHomeTab()
        bindAppsTab()
        bindConnectTab()
        bindWidgetTab()
        bindSettingsTab()

        SpeechLogStore.addListener(logListener)
        NotificationReaderService.addConnectionListener(connectionListener)
        QuickToggleTileService.addMasterStateListener(masterTileListener)
        AppNetBlockVpnService.addStateListener(netBlockStateListener)

        if (settings.getNetBlockedPackages().isNotEmpty() || settings.getNetPinnedPackages().isNotEmpty()) {
            setNetAppFilter(NetAppFilter.PINNED_OR_BLOCKED)
        } else {
            setNetAppFilter(NetAppFilter.ALL)
        }

        val openTarget = intent?.getStringExtra(EXTRA_OPEN_TAB)
        when (openTarget) {
            "widget" -> switchTab(Tab.WIDGET)
            "apps" -> {
                switchTab(Tab.VOICE)
                switchVoiceSubTab(VoiceSubTab.APPS)
            }
            "net_blocked", "connect" -> {
                switchTab(Tab.CONNECT)
                switchConnectSubTab(ConnectSubTab.NET_BLOCK)
            }
            else -> {
                switchTab(Tab.VOICE)
                switchVoiceSubTab(VoiceSubTab.OVERVIEW)
            }
        }
        probeTtsStatus()
        loadInstalledAppsAsync()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        when (intent.getStringExtra(EXTRA_OPEN_TAB)) {
            "widget" -> switchTab(Tab.WIDGET)
            "apps" -> {
                switchTab(Tab.VOICE)
                switchVoiceSubTab(VoiceSubTab.APPS)
            }
            "net_blocked", "connect" -> {
                switchTab(Tab.CONNECT)
                switchConnectSubTab(ConnectSubTab.NET_BLOCK)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        isUiResumed = true
        if (swMaster.isChecked != settings.masterEnabled) {
            swMaster.isChecked = settings.masterEnabled
        }
        NotificationReaderService.syncServiceFromUi(this)
        QuickToggleTileService.requestSync(this)
        NetBlockTileService.requestSync(this)
        if (settings.netBlockEnabled && settings.getNetBlockedPackages().isNotEmpty() && !AppNetBlockVpnService.isRunning) {
            AppNetBlockVpnService.startOrRefresh(this)
        }
        refreshNetBlockUi()
        updateAutoDismissUi()
        refreshStatusAndSummary()
        renderRecentLogs()
        if (appsLoaded) {
            refreshFilteredApps()
            refreshNetFilteredApps()
        }
        if (activeTab == Tab.WIDGET) {
            refreshWidgetTabUi()
            startWidgetTabTicker()
        }
        if (HomeInfoWidgetProvider.hasActiveWidgets(this)) {
            HomeInfoWidgetProvider.updateNow(this)
        }
        IslandOverlayManager.onSettingsChanged(this)
        HyperIslandBridge.syncNow(this)

        // If the user just returned from granting "Install unknown apps", continue downloading/installing.
        val pending = pendingUpdateInfo
        if (pending != null && AppUpdater.canInstallApks(this)) {
            pendingUpdateInfo = null
            startUpdateDownloadAndInstall(pending)
        }
    }

    override fun onPause() {
        isUiResumed = false
        stopWidgetTabTicker()
        super.onPause()
    }

    override fun onDestroy() {
        stopWidgetTabTicker()
        SpeechLogStore.removeListener(logListener)
        NotificationReaderService.removeConnectionListener(connectionListener)
        QuickToggleTileService.removeMasterStateListener(masterTileListener)
        AppNetBlockVpnService.removeStateListener(netBlockStateListener)
        bgExecutor.shutdownNow()
        updateExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun applyEdgeToEdgeInsets() {
        val root = findViewById<View>(R.id.rootContainer)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    private fun bindTabs() {
        tvHeaderBadge = findViewById(R.id.tvHeaderBadge)
        tvTabVoice = findViewById(R.id.tvTabVoice)
        tvTabWidget = findViewById(R.id.tvTabWidget)
        tvTabConnect = findViewById(R.id.tvTabConnect)
        indTabVoice = findViewById(R.id.indTabVoice)
        indTabWidget = findViewById(R.id.indTabWidget)
        indTabConnect = findViewById(R.id.indTabConnect)
        panelVoice = findViewById(R.id.panelVoice)
        panelWidget = findViewById(R.id.panelWidget)
        panelConnect = findViewById(R.id.panelConnect)

        subTabVoiceOverview = findViewById(R.id.subTabVoiceOverview)
        subTabVoiceApps = findViewById(R.id.subTabVoiceApps)
        subTabVoiceSettings = findViewById(R.id.subTabVoiceSettings)
        panelHome = findViewById(R.id.panelHome)
        panelApps = findViewById(R.id.panelApps)
        panelSettings = findViewById(R.id.panelSettings)

        subTabConnectNet = findViewById(R.id.subTabConnectNet)
        subTabConnectSystem = findViewById(R.id.subTabConnectSystem)
        panelConnectNet = findViewById(R.id.panelConnectNet)
        panelConnectSystem = findViewById(R.id.panelConnectSystem)

        findViewById<View>(R.id.tabVoice).setOnClickListener { switchTab(Tab.VOICE) }
        findViewById<View>(R.id.tabWidget).setOnClickListener { switchTab(Tab.WIDGET) }
        findViewById<View>(R.id.tabConnect).setOnClickListener { switchTab(Tab.CONNECT) }

        subTabVoiceOverview.setOnClickListener { switchVoiceSubTab(VoiceSubTab.OVERVIEW) }
        subTabVoiceApps.setOnClickListener { switchVoiceSubTab(VoiceSubTab.APPS) }
        subTabVoiceSettings.setOnClickListener { switchVoiceSubTab(VoiceSubTab.SETTINGS) }

        subTabConnectNet.setOnClickListener { switchConnectSubTab(ConnectSubTab.NET_BLOCK) }
        subTabConnectSystem.setOnClickListener { switchConnectSubTab(ConnectSubTab.SYSTEM) }

        switchVoiceSubTab(VoiceSubTab.OVERVIEW)
        switchConnectSubTab(ConnectSubTab.NET_BLOCK)
    }

    private fun switchTab(tab: Tab) {
        activeTab = tab
        panelVoice.visibility = if (tab == Tab.VOICE) View.VISIBLE else View.GONE
        panelWidget.visibility = if (tab == Tab.WIDGET) View.VISIBLE else View.GONE
        panelConnect.visibility = if (tab == Tab.CONNECT) View.VISIBLE else View.GONE

        styleTab(tvTabVoice, indTabVoice, tab == Tab.VOICE)
        styleTab(tvTabWidget, indTabWidget, tab == Tab.WIDGET)
        styleTab(tvTabConnect, indTabConnect, tab == Tab.CONNECT)

        when (tab) {
            Tab.VOICE -> {
                stopWidgetTabTicker()
                refreshStatusAndSummary()
                renderRecentLogs()
                if (voiceSubTab == VoiceSubTab.APPS) refreshFilteredApps()
            }
            Tab.WIDGET -> {
                refreshWidgetTabUi()
                startWidgetTabTicker()
                DeviceStatusReader.triggerQuickBleBatteryProbeIfNeeded(this) {
                    runOnUiThread {
                        if (!isDestroyed && activeTab == Tab.WIDGET) refreshWidgetTabUi()
                    }
                }
                if ((widgetPrefs.loadWeather() == null || widgetPrefs.needsWeatherSchemaUpgrade()) && !isRefreshingWidget) {
                    HomeInfoWidgetProvider.refreshWeatherInBackground(this, forceNetwork = true) {
                        runOnUiThread {
                            if (!isDestroyed) refreshWidgetTabUi()
                        }
                    }
                }
            }
            Tab.CONNECT -> {
                stopWidgetTabTicker()
                refreshNetBlockUi()
                refreshStatusAndSummary()
                if (connectSubTab == ConnectSubTab.NET_BLOCK) refreshNetFilteredApps()
            }
        }
    }

    private fun switchVoiceSubTab(sub: VoiceSubTab) {
        voiceSubTab = sub
        panelHome.visibility = if (sub == VoiceSubTab.OVERVIEW) View.VISIBLE else View.GONE
        panelApps.visibility = if (sub == VoiceSubTab.APPS) View.VISIBLE else View.GONE
        panelSettings.visibility = if (sub == VoiceSubTab.SETTINGS) View.VISIBLE else View.GONE

        styleToggleOption(subTabVoiceOverview, sub == VoiceSubTab.OVERVIEW)
        styleToggleOption(subTabVoiceApps, sub == VoiceSubTab.APPS)
        styleToggleOption(subTabVoiceSettings, sub == VoiceSubTab.SETTINGS)

        if (sub == VoiceSubTab.OVERVIEW) {
            refreshStatusAndSummary()
            renderRecentLogs()
        } else if (sub == VoiceSubTab.APPS) {
            refreshFilteredApps()
        } else if (sub == VoiceSubTab.SETTINGS) {
            updateAutoDismissUi()
        }
    }

    private fun switchConnectSubTab(sub: ConnectSubTab) {
        connectSubTab = sub
        panelConnectNet.visibility = if (sub == ConnectSubTab.NET_BLOCK) View.VISIBLE else View.GONE
        panelConnectSystem.visibility = if (sub == ConnectSubTab.SYSTEM) View.VISIBLE else View.GONE

        styleToggleOption(subTabConnectNet, sub == ConnectSubTab.NET_BLOCK)
        styleToggleOption(subTabConnectSystem, sub == ConnectSubTab.SYSTEM)

        if (sub == ConnectSubTab.NET_BLOCK) {
            refreshNetBlockUi()
            refreshNetFilteredApps()
        } else {
            refreshStatusAndSummary()
        }
    }

    private fun styleTab(label: TextView, indicator: View, active: Boolean) {
        val color = ContextCompat.getColor(
            this,
            if (active) R.color.text_primary else R.color.text_secondary
        )
        label.setTextColor(color)
        label.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
        indicator.visibility = if (active) View.VISIBLE else View.INVISIBLE
    }

    private fun bindHomeTab() {
        swMaster = findViewById(R.id.swMaster)
        tvPermStatus = findViewById(R.id.tvPermStatus)
        btnGrantPerm = findViewById(R.id.btnGrantPerm)
        tvTtsStatus = findViewById(R.id.tvTtsStatus)
        btnOpenTtsHome = findViewById(R.id.btnOpenTtsHome)
        tvRuleSummary = findViewById(R.id.tvRuleSummary)
        tvRecentEmpty = findViewById(R.id.tvRecentEmpty)
        recentLogList = findViewById(R.id.recentLogList)

        swMaster.isChecked = settings.masterEnabled
        swMaster.setOnCheckedChangeListener { _, isChecked ->
            settings.masterEnabled = isChecked
            if (!isChecked) {
                NotificationReaderService.cancelAllPendingAndStop(this)
                speaker.shutdown()
            }
            NotificationReaderService.syncServiceFromUi(this)
            QuickToggleTileService.requestSync(this)
            refreshStatusAndSummary()
        }

        btnGrantPerm.setOnClickListener { openNotificationListenerSettings() }
        btnOpenTtsHome.setOnClickListener { openTtsSettings() }

        findViewById<View>(R.id.btnTestImportant).setOnClickListener {
            val sample = NotificationFormatter.formatSpeech(
                payload = NotificationPayload(
                    packageName = "com.zing.zalo",
                    rawAppName = "Zalo",
                    customAlias = settings.getCustomAlias("com.zing.zalo"),
                    title = "Nguyễn Văn A",
                    text = "Chiều nay anh rảnh không, mình gặp nhau chút nhé",
                    category = "msg",
                    hasMessagingStyle = true
                ),
                priority = AppPriority.IMPORTANT,
                importantReadMode = settings.importantReadMode
            ) ?: return@setOnClickListener
            speakPreview(sample)
        }

        findViewById<View>(R.id.btnTestNormal).setOnClickListener {
            val sample = NotificationFormatter.formatSpeech(
                payload = NotificationPayload(
                    packageName = "com.fpt.app",
                    rawAppName = "FPT",
                    customAlias = null,
                    title = "Thông báo khuyến mãi",
                    text = "Ưu đãi hôm nay",
                    category = null
                ),
                priority = AppPriority.NORMAL,
                importantReadMode = settings.importantReadMode
            ) ?: return@setOnClickListener
            speakPreview(sample)
        }

        findViewById<View>(R.id.btnTestBank).setOnClickListener {
            val sample = NotificationFormatter.formatSpeech(
                payload = NotificationPayload(
                    packageName = "com.VCB",
                    rawAppName = "VCB",
                    customAlias = null,
                    title = "Thông báo VCB",
                    text = "Số dư TK VCB 1018006758 +10,000 VND lúc 19:45. Số dư 15,000,000 VND. ND: NGUYEN VAN A chuyen khoan",
                    category = null
                ),
                priority = AppPriority.IMPORTANT,
                importantReadMode = settings.importantReadMode,
                bankConfig = BankSpeechConfig(
                    enabled = true,
                    style = settings.bankReadStyle,
                    onlyIncoming = false,
                    skipPromos = false
                )
            ) ?: return@setOnClickListener
            speakPreview(sample)
        }

        findViewById<View>(R.id.btnStopVoice).setOnClickListener {
            speaker.stop()
        }

        findViewById<View>(R.id.btnClearLogs).setOnClickListener {
            SpeechLogStore.clear()
        }
    }

    private fun bindAppsTab() {
        val etSearch = findViewById<EditText>(R.id.etSearchApp)
        val cbSystem = findViewById<CheckBox>(R.id.cbSystemApps)
        chipAll = findViewById(R.id.chipAll)
        chipEnabled = findViewById(R.id.chipEnabled)
        chipBank = findViewById(R.id.chipBank)
        chipImportant = findViewById(R.id.chipImportant)
        chipMuted = findViewById(R.id.chipMuted)
        tvAppsState = findViewById(R.id.tvAppsState)
        rvApps = findViewById(R.id.rvApps)

        appAdapter = AppListAdapter(
            packageManager = packageManager,
            iconExecutor = bgExecutor,
            onPriorityChanged = { item, newPriority ->
                settings.setAppPriority(item.packageName, newPriority)
                refreshFilteredApps(rebuildFilter = false)
                refreshStatusAndSummary()
            },
            onAliasClicked = { item ->
                startActivity(AppConfigActivity.createIntent(this, item.packageName, item.rawName))
            },
            onNetBlockToggled = { },
            onNetPinToggled = { }
        )

        rvApps.layoutManager = LinearLayoutManager(this)
        rvApps.itemAnimator = null
        rvApps.adapter = appAdapter

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString()?.trim().orEmpty()
                refreshFilteredApps()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        chipAll.setOnClickListener { setAppFilter(AppFilter.ALL) }
        chipEnabled.setOnClickListener { setAppFilter(AppFilter.ENABLED) }
        chipBank.setOnClickListener { setAppFilter(AppFilter.BANK) }
        chipImportant.setOnClickListener { setAppFilter(AppFilter.IMPORTANT) }
        chipMuted.setOnClickListener { setAppFilter(AppFilter.MUTED) }

        cbSystem.setOnCheckedChangeListener { _, isChecked ->
            showSystemApps = isChecked
            refreshFilteredApps()
        }
    }

    private fun bindConnectTab() {
        tvNetBlockStatus = findViewById(R.id.tvNetBlockStatus)
        swNetBlockMaster = findViewById(R.id.swNetBlockMaster)
        chipNetAll = findViewById(R.id.chipNetAll)
        chipNetPinned = findViewById(R.id.chipNetPinned)
        tvNetAppsState = findViewById(R.id.tvNetAppsState)
        rvNetApps = findViewById(R.id.rvNetApps)

        val etNetSearch = findViewById<EditText>(R.id.etSearchNetApp)
        val cbNetSystem = findViewById<CheckBox>(R.id.cbNetSystemApps)

        swNetBlockMaster.setOnCheckedChangeListener { _, checked ->
            if (syncingNetBlockSwitches) return@setOnCheckedChangeListener
            onMasterNetBlockToggled(checked)
        }
        findViewById<View>(R.id.btnAddNetBlockTileApps).setOnClickListener {
            requestAddNetBlockQuickTile()
        }

        netAppAdapter = AppListAdapter(
            packageManager = packageManager,
            iconExecutor = bgExecutor,
            onPriorityChanged = { _, _ -> },
            onAliasClicked = { item ->
                startActivity(AppConfigActivity.createIntent(this, item.packageName, item.rawName))
            },
            onNetBlockToggled = { item ->
                onAppNetBlockRowToggled(item)
            },
            onNetPinToggled = { item ->
                onAppNetPinToggled(item)
            }
        )

        rvNetApps.layoutManager = LinearLayoutManager(this)
        rvNetApps.itemAnimator = null
        rvNetApps.adapter = netAppAdapter

        etNetSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                netSearchQuery = s?.toString()?.trim().orEmpty()
                refreshNetFilteredApps()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        chipNetAll.setOnClickListener { setNetAppFilter(NetAppFilter.ALL) }
        chipNetPinned.setOnClickListener { setNetAppFilter(NetAppFilter.PINNED_OR_BLOCKED) }

        cbNetSystem.setOnCheckedChangeListener { _, isChecked ->
            netShowSystemApps = isChecked
            refreshNetFilteredApps()
        }
    }

    private fun onMasterNetBlockToggled(enable: Boolean) {
        if (!enable) {
            settings.netBlockEnabled = false
            AppNetBlockVpnService.stop(this)
            NetBlockTileService.requestSync(this)
            refreshNetBlockUi()
            if (appsLoaded) refreshNetFilteredApps(rebuildFilter = false)
            return
        }
        val blocked = settings.getNetBlockedPackages()
        if (blocked.isEmpty()) {
            refreshNetBlockUi()
            switchTab(Tab.CONNECT)
            switchConnectSubTab(ConnectSubTab.NET_BLOCK)
            val hasPinned = settings.getNetPinnedPackages().isNotEmpty()
            setNetAppFilter(if (hasPinned) NetAppFilter.PINNED_OR_BLOCKED else NetAppFilter.ALL)
            Toast.makeText(
                this,
                if (hasPinned) {
                    "Chưa có app nào ở trạng thái chờ chặn (Wi-Fi đỏ mờ). Chạm biểu tượng Wi-Fi bên cạnh app muốn chặn!"
                } else {
                    "Chạm biểu tượng Wi-Fi bên cạnh app muốn chặn trước nhé!"
                },
                Toast.LENGTH_LONG
            ).show()
            return
        }
        startOrPromptNetBlockVpn()
    }

    private fun onAppNetPinToggled(item: AppRowItem) {
        if (NetBlockPolicy.isProtectedPackage(item.packageName, packageName)) return
        val nextPinned = !item.isNetPinned
        settings.setNetPinned(item.packageName, nextPinned)
        Toast.makeText(
            this,
            if (nextPinned) "Đã ghim ${item.spokenName}" else "Đã bỏ ghim ${item.spokenName}",
            Toast.LENGTH_SHORT
        ).show()
        refreshNetBlockUi()
        refreshNetFilteredApps(rebuildFilter = false)
    }

    private fun onAppNetBlockRowToggled(item: AppRowItem) {
        if (NetBlockPolicy.isProtectedPackage(item.packageName, packageName)) return
        val nextBlocked = !item.isNetBlocked
        settings.setNetBlocked(item.packageName, nextBlocked)

        if (nextBlocked) {
            val needsConsent = AppNetBlockVpnService.prepareConsentIntent(this) != null
            startOrPromptNetBlockVpn()
            if (!needsConsent) {
                Toast.makeText(this, "Đã chặn mạng ${item.spokenName}", Toast.LENGTH_SHORT).show()
            }
        } else {
            val remaining = settings.getNetBlockedPackages()
            if (remaining.isEmpty()) {
                settings.netBlockEnabled = false
                AppNetBlockVpnService.stop(this)
            } else if (settings.netBlockEnabled) {
                AppNetBlockVpnService.startOrRefresh(this)
            }
            Toast.makeText(this, "Đã mở lại mạng ${item.spokenName}", Toast.LENGTH_SHORT).show()
        }
        NetBlockTileService.requestSync(this)
        refreshNetBlockUi()
        refreshNetFilteredApps(rebuildFilter = false)
    }

    private fun startOrPromptNetBlockVpn() {
        val consent = AppNetBlockVpnService.prepareConsentIntent(this)
        if (consent != null) {
            vpnConsentLauncher.launch(consent)
            return
        }
        settings.netBlockEnabled = true
        AppNetBlockVpnService.startOrRefresh(this)
        NetBlockTileService.requestSync(this)
        refreshNetBlockUi()
    }

    private fun refreshNetBlockUi() {
        val blockedPkgs = settings.getNetBlockedPackages()
        val pinnedPkgs = settings.getNetPinnedPackages()
        val isActive = settings.netBlockEnabled &&
            blockedPkgs.isNotEmpty() &&
            (AppNetBlockVpnService.isRunning || AppNetBlockVpnService.prepareConsentIntent(this) == null)
        val okColor = ContextCompat.getColor(this, R.color.status_ok)
        val secondaryColor = ContextCompat.getColor(this, R.color.text_secondary)

        val names = blockedPkgs.map { pkg ->
            installedAppMap[pkg]?.rawName ?: runCatching {
                val ai = packageManager.getApplicationInfo(pkg, 0)
                packageManager.getApplicationLabel(ai)?.toString()?.trim().orEmpty().ifEmpty { pkg }
            }.getOrDefault(pkg)
        }.sorted()
        val summary = NetBlockPolicy.formatBlockedSummary(names)

        syncingNetBlockSwitches = true
        swNetBlockMaster.isChecked = isActive
        syncingNetBlockSwitches = false

        when {
            isActive && blockedPkgs.isNotEmpty() -> {
                tvNetBlockStatus.text = "Đang chặn ${blockedPkgs.size} app: $summary"
                tvNetBlockStatus.setTextColor(okColor)
            }
            blockedPkgs.isNotEmpty() -> {
                tvNetBlockStatus.text = "Tạm tắt (đỏ mờ): $summary"
                tvNetBlockStatus.setTextColor(secondaryColor)
            }
            pinnedPkgs.isNotEmpty() -> {
                tvNetBlockStatus.text = "Đang tắt · ${pinnedPkgs.size} app đã ghim"
                tvNetBlockStatus.setTextColor(secondaryColor)
            }
            else -> {
                tvNetBlockStatus.text = getString(R.string.netblock_subtitle_off)
                tvNetBlockStatus.setTextColor(secondaryColor)
            }
        }
    }

    private fun bindSettingsTab() {
        swBankEnabled = findViewById(R.id.swBankEnabled)
        bankOptionsContainer = findViewById(R.id.bankOptionsContainer)
        rgBankStyle = findViewById(R.id.rgBankStyle)
        swBankOnlyIn = findViewById(R.id.swBankOnlyIn)
        swBankSkipPromos = findViewById(R.id.swBankSkipPromos)

        optDefaultNormal = findViewById(R.id.optDefaultNormal)
        optDefaultMuted = findViewById(R.id.optDefaultMuted)
        rgImportantMode = findViewById(R.id.rgImportantMode)
        tvDelayValue = findViewById(R.id.tvDelayValue)
        sbDelay = findViewById(R.id.sbDelay)
        tvCooldownValue = findViewById(R.id.tvCooldownValue)
        tvAutoDismissDesc = findViewById(R.id.tvAutoDismissDesc)
        tvAutoDismissValue = findViewById(R.id.tvAutoDismissValue)
        swAutoDismissOnlyUnlocked = findViewById(R.id.swAutoDismissOnlyUnlocked)
        tvRateValue = findViewById(R.id.tvRateValue)
        sbRate = findViewById(R.id.sbRate)
        tvPitchValue = findViewById(R.id.tvPitchValue)
        sbPitch = findViewById(R.id.sbPitch)
        optChannelMedia = findViewById(R.id.optChannelMedia)
        optChannelNotif = findViewById(R.id.optChannelNotif)
        swKeepAlive = findViewById(R.id.swKeepAlive)
        swRespectSilent = findViewById(R.id.swRespectSilent)
        swRespectDnd = findViewById(R.id.swRespectDnd)
        optScreenBoth = findViewById(R.id.optScreenBoth)
        optScreenOff = findViewById(R.id.optScreenOff)
        optScreenOn = findViewById(R.id.optScreenOn)
        swOnlyHeadphones = findViewById(R.id.swOnlyHeadphones)
        swQuietHours = findViewById(R.id.swQuietHours)
        quietHoursRangeContainer = findViewById(R.id.quietHoursRangeContainer)
        btnQuietStart = findViewById(R.id.btnQuietStart)
        btnQuietEnd = findViewById(R.id.btnQuietEnd)
        tvPermSettingsStatus = findViewById(R.id.tvPermSettingsStatus)
        tvBatteryStatus = findViewById(R.id.tvBatteryStatus)
        tvUpdateStatus = findViewById(R.id.tvUpdateStatus)

        // Bank dedicated section
        swBankEnabled.isChecked = settings.bankSectionEnabled
        setSectionInteractive(bankOptionsContainer, settings.bankSectionEnabled)
        swBankEnabled.setOnCheckedChangeListener { _, checked ->
            settings.bankSectionEnabled = checked
            setSectionInteractive(bankOptionsContainer, checked)
            refreshFilteredApps()
            refreshStatusAndSummary()
        }

        when (settings.bankReadStyle) {
            BankReadStyle.AMOUNT_ONLY -> rgBankStyle.check(R.id.rbBankAmountOnly)
            BankReadStyle.AMOUNT_WITH_APP -> rgBankStyle.check(R.id.rbBankWithApp)
            BankReadStyle.AMOUNT_AND_NOTE -> rgBankStyle.check(R.id.rbBankWithNote)
            BankReadStyle.FULL_BODY -> rgBankStyle.check(R.id.rbBankFull)
        }
        rgBankStyle.setOnCheckedChangeListener { _, checkedId ->
            settings.bankReadStyle = when (checkedId) {
                R.id.rbBankWithApp -> BankReadStyle.AMOUNT_WITH_APP
                R.id.rbBankWithNote -> BankReadStyle.AMOUNT_AND_NOTE
                R.id.rbBankFull -> BankReadStyle.FULL_BODY
                else -> BankReadStyle.AMOUNT_ONLY
            }
        }

        swBankOnlyIn.isChecked = settings.bankOnlyIncoming
        swBankOnlyIn.setOnCheckedChangeListener { _, checked ->
            settings.bankOnlyIncoming = checked
        }

        swBankSkipPromos.isChecked = settings.bankSkipPromos
        swBankSkipPromos.setOnCheckedChangeListener { _, checked ->
            settings.bankSkipPromos = checked
        }

        // Default unlisted rule
        updateDefaultRuleToggle()
        optDefaultNormal.setOnClickListener {
            settings.defaultUnlistedPriority = AppPriority.NORMAL
            updateDefaultRuleToggle()
            refreshFilteredApps()
            refreshStatusAndSummary()
        }
        optDefaultMuted.setOnClickListener {
            settings.defaultUnlistedPriority = AppPriority.MUTED
            updateDefaultRuleToggle()
            refreshFilteredApps()
            refreshStatusAndSummary()
        }

        // Important mode (general non-bank apps)
        when (settings.importantReadMode) {
            ImportantReadMode.TITLE_ONLY -> rgImportantMode.check(R.id.rbModeTitle)
            ImportantReadMode.TITLE_AND_BODY -> rgImportantMode.check(R.id.rbModeBody)
            else -> rgImportantMode.check(R.id.rbModeSender)
        }
        rgImportantMode.setOnCheckedChangeListener { _, checkedId ->
            settings.importantReadMode = when (checkedId) {
                R.id.rbModeTitle -> ImportantReadMode.TITLE_ONLY
                R.id.rbModeBody -> ImportantReadMode.TITLE_AND_BODY
                else -> ImportantReadMode.SENDER_MESSAGE
            }
        }

        // Delay seekbar: 0..15 => 0.0s .. 3.0s (step 0.2s)
        sbDelay.progress = (settings.delayAfterTingMs / 200L).toInt().coerceIn(0, 15)
        updateDelayLabel()
        sbDelay.setOnSeekBarChangeListener(simpleSeekListener { progress ->
            settings.delayAfterTingMs = progress * 200L
            updateDelayLabel()
            refreshStatusAndSummary()
        })

        // Cooldown selector
        updateCooldownLabel()
        findViewById<View>(R.id.rowCooldown).setOnClickListener { showCooldownDialog() }

        // Auto-dismiss notifications (global timer + lockscreen guard)
        updateAutoDismissUi()
        findViewById<View>(R.id.rowAutoDismiss).setOnClickListener { showAutoDismissDialog() }
        swAutoDismissOnlyUnlocked.isChecked = settings.autoDismissOnlyUnlocked
        swAutoDismissOnlyUnlocked.setOnCheckedChangeListener { _, checked ->
            settings.autoDismissOnlyUnlocked = checked
        }

        // Speech rate seekbar: 0..18 => 0.70 .. 1.60 (step 0.05)
        sbRate.progress = (((settings.speechRate - 0.70f) / 0.05f) + 0.5f).toInt().coerceIn(0, 18)
        updateRateLabel()
        sbRate.setOnSeekBarChangeListener(simpleSeekListener { progress ->
            settings.speechRate = 0.70f + progress * 0.05f
            updateRateLabel()
        })

        // Speech pitch seekbar: 0..10 => 0.80 .. 1.30 (step 0.05)
        sbPitch.progress = (((settings.speechPitch - 0.80f) / 0.05f) + 0.5f).toInt().coerceIn(0, 10)
        updatePitchLabel()
        sbPitch.setOnSeekBarChangeListener(simpleSeekListener { progress ->
            settings.speechPitch = 0.80f + progress * 0.05f
            updatePitchLabel()
        })

        // Audio channel
        updateChannelToggle()
        optChannelMedia.setOnClickListener {
            settings.audioChannelMode = AudioChannelMode.MEDIA
            updateChannelToggle()
        }
        optChannelNotif.setOnClickListener {
            settings.audioChannelMode = AudioChannelMode.NOTIFICATION
            updateChannelToggle()
        }

        findViewById<View>(R.id.rowSystemTts).setOnClickListener { openTtsSettings() }

        // Smart switches
        swKeepAlive.isChecked = settings.keepAliveForeground
        swKeepAlive.setOnCheckedChangeListener { _, checked ->
            settings.keepAliveForeground = checked
            NotificationReaderService.syncServiceFromUi(this)
        }

        swRespectSilent.isChecked = settings.respectSilentVibrate
        swRespectSilent.setOnCheckedChangeListener { _, checked ->
            settings.respectSilentVibrate = checked
        }

        swRespectDnd.isChecked = settings.respectDnd
        swRespectDnd.setOnCheckedChangeListener { _, checked ->
            settings.respectDnd = checked
        }

        updateGlobalScreenConditionToggle()
        optScreenBoth.setOnClickListener {
            settings.screenCondition = ScreenCondition.BOTH
            updateGlobalScreenConditionToggle()
        }
        optScreenOff.setOnClickListener {
            settings.screenCondition = ScreenCondition.SCREEN_OFF_ONLY
            updateGlobalScreenConditionToggle()
        }
        optScreenOn.setOnClickListener {
            settings.screenCondition = ScreenCondition.SCREEN_ON_ONLY
            updateGlobalScreenConditionToggle()
        }

        swOnlyHeadphones.isChecked = settings.onlyWhenHeadphonesConnected
        swOnlyHeadphones.setOnCheckedChangeListener { _, checked ->
            settings.onlyWhenHeadphonesConnected = checked
        }

        // Quiet hours
        swQuietHours.isChecked = settings.quietHoursEnabled
        updateQuietHoursUi()
        swQuietHours.setOnCheckedChangeListener { _, checked ->
            settings.quietHoursEnabled = checked
            updateQuietHoursUi()
        }
        btnQuietStart.setOnClickListener {
            pickQuietTime(isStart = true)
        }
        btnQuietEnd.setOnClickListener {
            pickQuietTime(isStart = false)
        }

        // System rows
        findViewById<View>(R.id.rowPermSettings).setOnClickListener {
            openNotificationListenerSettings()
        }
        findViewById<View>(R.id.rowAddQuickTile).setOnClickListener {
            requestAddQuickSettingsTile()
        }
        findViewById<View>(R.id.rowAddNetBlockTile).setOnClickListener {
            requestAddNetBlockQuickTile()
        }
        findViewById<View>(R.id.rowAutoStart).setOnClickListener {
            OemSettingsHelper.openAutoStartSettings(this)
        }
        findViewById<View>(R.id.rowBatteryOpt).setOnClickListener {
            requestBatteryOptimizationExemption()
        }
        findViewById<View>(R.id.rowKeepAliveNotif).setOnClickListener {
            OemSettingsHelper.openChannelSettings(this, NotificationReaderService.KEEP_ALIVE_CHANNEL_ID)
        }
        tvUpdateStatus.text = "Phiên bản hiện tại: v${BuildConfig.VERSION_NAME} · Chạm để kiểm tra"
        findViewById<View>(R.id.rowCheckUpdate).setOnClickListener {
            checkForAppUpdate()
        }
    }

    private fun probeTtsStatus() {
        tvTtsStatus.text = getString(R.string.tts_checking)
        speaker.probeVietnameseVoice { state ->
            runOnUiThread {
                val okColor = ContextCompat.getColor(this, R.color.status_ok)
                val warnColor = ContextCompat.getColor(this, R.color.status_warn)
                when (state) {
                    TtsVoiceState.READY_VIETNAMESE -> {
                        tvTtsStatus.text = getString(R.string.tts_ready)
                        tvTtsStatus.setTextColor(okColor)
                        btnOpenTtsHome.visibility = View.GONE
                    }
                    TtsVoiceState.MISSING_DATA -> {
                        tvTtsStatus.text = getString(R.string.tts_missing)
                        tvTtsStatus.setTextColor(warnColor)
                        btnOpenTtsHome.visibility = View.VISIBLE
                    }
                    TtsVoiceState.FALLBACK_DEFAULT -> {
                        tvTtsStatus.text = getString(R.string.tts_fallback)
                        tvTtsStatus.setTextColor(warnColor)
                        btnOpenTtsHome.visibility = View.VISIBLE
                    }
                    TtsVoiceState.UNAVAILABLE -> {
                        tvTtsStatus.text = getString(R.string.tts_error)
                        tvTtsStatus.setTextColor(warnColor)
                        btnOpenTtsHome.visibility = View.VISIBLE
                    }
                    TtsVoiceState.CHECKING -> {
                        tvTtsStatus.text = getString(R.string.tts_checking)
                    }
                }
            }
        }
    }

    private fun refreshStatusAndSummary() {
        val hasAccess = NotificationReaderService.hasNotificationAccess(this)
        val connected = NotificationReaderService.isConnected
        val okColor = ContextCompat.getColor(this, R.color.status_ok)
        val warnColor = ContextCompat.getColor(this, R.color.status_warn)
        val mutedColor = ContextCompat.getColor(this, R.color.text_muted)

        when {
            !hasAccess -> {
                tvHeaderBadge.text = getString(R.string.badge_no_perm)
                tvHeaderBadge.setTextColor(warnColor)
            }
            !settings.masterEnabled -> {
                tvHeaderBadge.text = getString(R.string.badge_paused)
                tvHeaderBadge.setTextColor(mutedColor)
            }
            else -> {
                tvHeaderBadge.text = getString(R.string.badge_active)
                tvHeaderBadge.setTextColor(okColor)
            }
        }

        when {
            hasAccess && connected -> {
                tvPermStatus.text = getString(R.string.perm_active)
                tvPermStatus.setTextColor(okColor)
                btnGrantPerm.visibility = View.GONE
                tvPermSettingsStatus.text = getString(R.string.perm_active)
            }
            hasAccess -> {
                tvPermStatus.text = getString(R.string.perm_granted_waiting)
                tvPermStatus.setTextColor(okColor)
                btnGrantPerm.visibility = View.GONE
                tvPermSettingsStatus.text = getString(R.string.perm_granted_waiting)
            }
            else -> {
                tvPermStatus.text = getString(R.string.perm_missing)
                tvPermStatus.setTextColor(warnColor)
                btnGrantPerm.visibility = View.VISIBLE
                tvPermSettingsStatus.text = getString(R.string.perm_missing)
            }
        }

        val importantCount = settings.countAppsByPriority(AppPriority.IMPORTANT)
        val defaultText = if (settings.defaultUnlistedPriority == AppPriority.NORMAL) {
            "Đọc tên app"
        } else {
            "Bỏ qua"
        }
        val delaySec = String.format(Locale.US, "%.1f", settings.delayAfterTingMs / 1000.0)
        val statePrefix = if (settings.masterEnabled) "" else "Đang tạm tắt · "
        tvRuleSummary.text =
            "${statePrefix}Quan trọng: $importantCount app · Mặc định: $defaultText · Trễ: ${delaySec}s"

        val pm = getSystemService(POWER_SERVICE) as PowerManager
        val ignoringBattery = pm.isIgnoringBatteryOptimizations(packageName)
        tvBatteryStatus.text = getString(
            if (ignoringBattery) R.string.battery_exempt else R.string.battery_restricted
        )
    }

    private fun renderRecentLogs() {
        val logs = SpeechLogStore.snapshot()
        recentLogList.removeAllViews()
        if (logs.isEmpty()) {
            tvRecentEmpty.visibility = View.VISIBLE
            return
        }
        tvRecentEmpty.visibility = View.GONE

        val inflater = LayoutInflater.from(this)
        val importantColor = ContextCompat.getColor(this, R.color.accent_important)
        val mutedColor = ContextCompat.getColor(this, R.color.text_muted)

        logs.forEachIndexed { index, entry ->
            val row = inflater.inflate(R.layout.item_log_row, recentLogList, false)
            row.findViewById<TextView>(R.id.tvLogTime).text =
                timeFormat.format(Date(entry.timestampMs))
            row.findViewById<TextView>(R.id.tvLogApp).text = entry.appName
            val tvTag = row.findViewById<TextView>(R.id.tvLogTag)
            tvTag.text = when {
                !entry.spoken -> "Bỏ qua"
                entry.priority == AppPriority.IMPORTANT -> "Quan trọng"
                else -> "Thường"
            }
            tvTag.setTextColor(
                if (entry.spoken && entry.priority == AppPriority.IMPORTANT) importantColor else mutedColor
            )
            row.findViewById<TextView>(R.id.tvLogDetail).text = entry.detail
            row.findViewById<View>(R.id.logDivider).visibility =
                if (index == logs.lastIndex) View.GONE else View.VISIBLE
            row.setOnClickListener { showLogDetailDialog(entry) }
            recentLogList.addView(row)
        }
    }

    private fun showLogDetailDialog(entry: com.thaitrungtin.docthongbao.data.SpeechLogEntry) {
        val msg = buildString {
            append("Ứng dụng: ${entry.appName}")
            if (entry.packageName.isNotEmpty()) append(" (${entry.packageName})")
            append("\n\nCâu đã đọc:\n${entry.detail}")
            if (entry.rawTitle.isNotEmpty()) append("\n\nTiêu đề gốc:\n${entry.rawTitle}")
            if (entry.rawBody.isNotEmpty()) append("\n\nNội dung gốc:\n${entry.rawBody}")
        }
        AlertDialog.Builder(this)
            .setTitle("Chi tiết thông báo")
            .setMessage(msg)
            .setPositiveButton("Đóng", null)
            .show()
    }

    private fun loadInstalledAppsAsync() {
        bgExecutor.execute {
            val pm = packageManager
            val installed = pm.getInstalledApplications(0)
            val packageSet = HashSet<String>(installed.size)
            val list = ArrayList<InstalledAppInfo>(installed.size)

            for (app in installed) {
                if (app.packageName == packageName) continue
                packageSet.add(app.packageName)

                val isSystemFlag = (app.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                val isUpdatedSystem = (app.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
                val hasLauncher = pm.getLaunchIntentForPackage(app.packageName) != null
                // Treat preinstalled user-facing apps with launcher icon (e.g. Messages, Phone, Gmail)
                // as non-hidden unless they have no launcher icon.
                val hiddenSystem = isSystemFlag && !isUpdatedSystem && !hasLauncher

                val label = pm.getApplicationLabel(app)?.toString()?.trim().orEmpty()
                if (label.isEmpty()) continue
                list.add(
                    InstalledAppInfo(
                        packageName = app.packageName,
                        rawName = label,
                        isSystem = hiddenSystem
                    )
                )
            }

            settings.seedDefaultsIfNeeded(packageSet)

            runOnUiThread {
                allInstalledApps = list
                installedAppMap = list.associateBy { it.packageName }
                appsLoaded = true
                updateDefaultRuleToggle()
                refreshNetBlockUi()
                refreshFilteredApps(rebuildFilter = true)
                refreshNetFilteredApps(rebuildFilter = true)
                refreshStatusAndSummary()
            }
        }
    }

    private fun setAppFilter(filter: AppFilter) {
        appFilter = filter
        styleChip(chipAll, filter == AppFilter.ALL)
        styleChip(chipEnabled, filter == AppFilter.ENABLED)
        styleChip(chipBank, filter == AppFilter.BANK)
        styleChip(chipImportant, filter == AppFilter.IMPORTANT)
        styleChip(chipMuted, filter == AppFilter.MUTED)
        refreshFilteredApps()
    }

    private fun setNetAppFilter(filter: NetAppFilter) {
        netAppFilter = filter
        styleChip(chipNetAll, filter == NetAppFilter.ALL)
        styleChip(chipNetPinned, filter == NetAppFilter.PINNED_OR_BLOCKED)
        refreshNetFilteredApps()
    }

    private fun styleChip(view: TextView, active: Boolean) {
        view.setBackgroundResource(if (active) R.drawable.bg_chip_active else R.drawable.bg_chip_normal)
        view.setTextColor(
            ContextCompat.getColor(
                this,
                if (active) R.color.accent_on else R.color.text_secondary
            )
        )
    }

    private fun refreshFilteredApps(rebuildFilter: Boolean = true) {
        if (!appsLoaded) {
            tvAppsState.visibility = View.VISIBLE
            tvAppsState.text = getString(R.string.apps_loading)
            return
        }

        val rows: List<AppRowItem> = if (!rebuildFilter && displayedPackageOrder.isNotEmpty()) {
            displayedPackageOrder.mapNotNull { pkg ->
                installedAppMap[pkg]?.let { buildAppRowItem(it, forNetBlock = false) }
            }
        } else {
            val query = searchQuery.lowercase(Locale.getDefault())
            val rebuilt = allInstalledApps.asSequence()
                .filter { showSystemApps || !it.isSystem }
                .map { buildAppRowItem(it, forNetBlock = false) }
                .filter { row ->
                    when (appFilter) {
                        AppFilter.ALL -> true
                        AppFilter.ENABLED -> row.effectivePriority != AppPriority.MUTED
                        AppFilter.BANK -> row.isBankApp
                        AppFilter.IMPORTANT -> row.effectivePriority == AppPriority.IMPORTANT
                        AppFilter.MUTED -> row.effectivePriority == AppPriority.MUTED
                    }
                }
                .filter { row ->
                    query.isEmpty() ||
                        row.spokenName.lowercase(Locale.getDefault()).contains(query) ||
                        row.rawName.lowercase(Locale.getDefault()).contains(query) ||
                        row.packageName.lowercase(Locale.getDefault()).contains(query)
                }
                .sortedWith(
                    compareBy<AppRowItem> { it.spokenName.lowercase(Locale.getDefault()) }
                        .thenBy { it.packageName }
                )
                .toList()
            displayedPackageOrder = rebuilt.map { it.packageName }
            rebuilt
        }

        appAdapter.submitList(rows)
        if (rows.isEmpty()) {
            tvAppsState.visibility = View.VISIBLE
            tvAppsState.text = getString(R.string.apps_empty)
        } else {
            tvAppsState.visibility = View.GONE
        }
    }

    private fun refreshNetFilteredApps(rebuildFilter: Boolean = true) {
        if (!appsLoaded) {
            tvNetAppsState.visibility = View.VISIBLE
            tvNetAppsState.text = getString(R.string.apps_loading)
            return
        }

        val rows: List<AppRowItem> = if (!rebuildFilter && displayedNetPackageOrder.isNotEmpty()) {
            displayedNetPackageOrder.mapNotNull { pkg ->
                installedAppMap[pkg]?.let { buildAppRowItem(it, forNetBlock = true) }
            }
        } else {
            val query = netSearchQuery.lowercase(Locale.getDefault())
            val rebuilt = allInstalledApps.asSequence()
                .filter { netShowSystemApps || !it.isSystem }
                .filter { !NetBlockPolicy.isProtectedPackage(it.packageName, packageName) }
                .map { buildAppRowItem(it, forNetBlock = true) }
                .filter { row ->
                    when (netAppFilter) {
                        NetAppFilter.ALL -> true
                        NetAppFilter.PINNED_OR_BLOCKED ->
                            NetBlockPolicy.shouldAppearInNetBlockTab(row.isNetBlocked, row.isNetPinned)
                    }
                }
                .filter { row ->
                    query.isEmpty() ||
                        row.spokenName.lowercase(Locale.getDefault()).contains(query) ||
                        row.rawName.lowercase(Locale.getDefault()).contains(query) ||
                        row.packageName.lowercase(Locale.getDefault()).contains(query)
                }
                .sortedWith(
                    compareBy<AppRowItem> { !it.isNetPinned }
                        .thenBy { !it.isNetBlocked }
                        .thenBy { it.spokenName.lowercase(Locale.getDefault()) }
                        .thenBy { it.packageName }
                )
                .toList()
            displayedNetPackageOrder = rebuilt.map { it.packageName }
            rebuilt
        }

        netAppAdapter.submitList(rows)
        if (rows.isEmpty()) {
            tvNetAppsState.visibility = View.VISIBLE
            tvNetAppsState.text = getString(R.string.apps_empty)
        } else {
            tvNetAppsState.visibility = View.GONE
        }
    }

    private fun buildAppRowItem(info: InstalledAppInfo, forNetBlock: Boolean): AppRowItem {
        val explicit = settings.getExplicitPriority(info.packageName)
        val effective = explicit ?: settings.defaultUnlistedPriority
        val alias = settings.getCustomAlias(info.packageName)
        val spoken = NotificationFormatter.resolveSpokenAppName(info.rawName, alias)
        val readOverride = settings.getAppReadModeOverride(info.packageName)
        val condOverrides = settings.getAppConditionOverrides(info.packageName)
        val isBank = BankNotificationParser.isKnownBankPackage(info.packageName)
        val isNetBlocked = settings.isNetBlocked(info.packageName)
        val isNetPinned = settings.isNetPinned(info.packageName)
        val isProtected = NetBlockPolicy.isProtectedPackage(info.packageName, packageName)
        val vpnActive = settings.netBlockEnabled &&
            (AppNetBlockVpnService.isRunning || AppNetBlockVpnService.prepareConsentIntent(this) == null)
        val autoDismissSec = settings.getAppAutoDismissSecondsOverride(info.packageName)
        val autoDismissUnlocked = settings.getAppAutoDismissOnlyUnlockedOverride(info.packageName)
        return AppRowItem(
            packageName = info.packageName,
            rawName = info.rawName,
            spokenName = spoken,
            customAlias = alias,
            effectivePriority = effective,
            readModeOverride = readOverride,
            conditionOverrides = condOverrides,
            isBankApp = isBank,
            bankSectionEnabled = settings.bankSectionEnabled,
            hasExplicitRule = explicit != null,
            isSystem = info.isSystem,
            isNetBlocked = isNetBlocked,
            isNetPinned = isNetPinned,
            isNetBlockProtected = isProtected,
            isNetBlockVpnActive = vpnActive,
            showPinControl = forNetBlock,
            autoDismissOverride = autoDismissSec,
            autoDismissOnlyUnlockedOverride = autoDismissUnlocked
        )
    }

    private fun showCooldownDialog() {
        val values = intArrayOf(0, 5, 8, 15, 30)
        val labels = arrayOf("Tắt", "5 giây", "8 giây", "15 giây", "30 giây")
        val currentIdx = values.indexOf(settings.cooldownSeconds).coerceAtLeast(0)

        AlertDialog.Builder(this)
            .setTitle(getString(R.string.setting_cooldown))
            .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                settings.cooldownSeconds = values[which]
                updateCooldownLabel()
                dialog.dismiss()
            }
            .setNegativeButton("Đóng", null)
            .show()
    }

    private fun showAutoDismissDialog() {
        val values = AutoDismissEvaluator.PRESET_SECONDS
        val labels = values.map { AutoDismissEvaluator.formatSecondsLabel(it) }.toTypedArray()
        val currentIdx = values.indexOf(settings.autoDismissSeconds).coerceAtLeast(0)

        AlertDialog.Builder(this)
            .setTitle(getString(R.string.setting_auto_dismiss))
            .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                settings.autoDismissSeconds = values[which]
                updateAutoDismissUi()
                NotificationReaderService.syncServiceFromUi(this)
                dialog.dismiss()
            }
            .setNegativeButton("Đóng", null)
            .show()
    }

    private fun updateAutoDismissUi() {
        tvAutoDismissValue.text = AutoDismissEvaluator.formatSecondsLabel(settings.autoDismissSeconds)
        val overrideCount = settings.countAppsWithAutoDismissOverride()
        if (overrideCount > 0) {
            tvAutoDismissDesc.visibility = View.VISIBLE
            tvAutoDismissDesc.text = "$overrideCount app chỉnh riêng"
        } else {
            tvAutoDismissDesc.visibility = View.GONE
        }
        if (swAutoDismissOnlyUnlocked.isChecked != settings.autoDismissOnlyUnlocked) {
            swAutoDismissOnlyUnlocked.isChecked = settings.autoDismissOnlyUnlocked
        }
    }

    private fun updateDefaultRuleToggle() {
        val isNormal = settings.defaultUnlistedPriority == AppPriority.NORMAL
        styleToggleOption(optDefaultNormal, isNormal)
        styleToggleOption(optDefaultMuted, !isNormal)
    }

    private fun updateChannelToggle() {
        val isMedia = settings.audioChannelMode == AudioChannelMode.MEDIA
        styleToggleOption(optChannelMedia, isMedia)
        styleToggleOption(optChannelNotif, !isMedia)
    }

    private fun updateGlobalScreenConditionToggle() {
        val cur = settings.screenCondition
        styleToggleOption(optScreenBoth, cur == ScreenCondition.BOTH)
        styleToggleOption(optScreenOff, cur == ScreenCondition.SCREEN_OFF_ONLY)
        styleToggleOption(optScreenOn, cur == ScreenCondition.SCREEN_ON_ONLY)
    }

    private fun styleToggleOption(view: TextView, active: Boolean) {
        if (active) {
            view.setBackgroundResource(R.drawable.bg_segment_active)
            view.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
            view.setTypeface(null, Typeface.BOLD)
        } else {
            view.background = null
            view.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
            view.setTypeface(null, Typeface.NORMAL)
        }
    }

    private fun updateDelayLabel() {
        val sec = settings.delayAfterTingMs / 1000.0
        tvDelayValue.text = String.format(Locale.US, "%.1f giây", sec)
    }

    private fun updateCooldownLabel() {
        val sec = settings.cooldownSeconds
        tvCooldownValue.text = if (sec <= 0) "Tắt" else "$sec giây"
    }

    private fun updateRateLabel() {
        tvRateValue.text = String.format(Locale.US, "%.2fx", settings.speechRate)
    }

    private fun updatePitchLabel() {
        tvPitchValue.text = String.format(Locale.US, "%.2fx", settings.speechPitch)
    }

    private fun updateQuietHoursUi() {
        val enabled = settings.quietHoursEnabled
        quietHoursRangeContainer.visibility = View.VISIBLE
        setSectionInteractive(quietHoursRangeContainer, enabled)
        btnQuietStart.text = "${getString(R.string.quiet_start_label)}: ${formatMinute(settings.quietStartMinute)}"
        btnQuietEnd.text = "${getString(R.string.quiet_end_label)}: ${formatMinute(settings.quietEndMinute)}"
    }

    private fun setSectionInteractive(root: View, enabled: Boolean) {
        root.alpha = if (enabled) 1.0f else 0.38f
        setEnabledTree(root, enabled)
    }

    private fun setEnabledTree(view: View, enabled: Boolean) {
        view.isEnabled = enabled
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                setEnabledTree(view.getChildAt(i), enabled)
            }
        }
    }

    private fun pickQuietTime(isStart: Boolean) {
        val current = if (isStart) settings.quietStartMinute else settings.quietEndMinute
        val hour = current / 60
        val minute = current % 60
        TimePickerDialog(
            this,
            { _, selectedHour, selectedMinute ->
                val total = selectedHour * 60 + selectedMinute
                if (isStart) settings.quietStartMinute = total else settings.quietEndMinute = total
                updateQuietHoursUi()
            },
            hour,
            minute,
            true
        ).show()
    }

    private fun formatMinute(totalMinutes: Int): String {
        val h = (totalMinutes / 60).coerceIn(0, 23)
        val m = (totalMinutes % 60).coerceIn(0, 59)
        return String.format(Locale.US, "%02d:%02d", h, m)
    }

    private fun speakPreview(text: String) {
        speaker.speak(
            text = text,
            options = SpeechOptions(
                rate = settings.speechRate,
                pitch = settings.speechPitch,
                channelMode = settings.audioChannelMode
            ),
            flush = true
        )
    }

    private fun requestAddQuickSettingsTile() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val sbm = getSystemService(StatusBarManager::class.java)
            if (sbm != null) {
                sbm.requestAddTileService(
                    ComponentName(this, QuickToggleTileService::class.java),
                    getString(R.string.tile_voice_label),
                    Icon.createWithResource(this, R.drawable.ic_notif_small),
                    mainExecutor
                ) { resultCode ->
                    val msg = when (resultCode) {
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                            "Đã thêm nút Đọc Thông Báo vào Trung tâm điều khiển"
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                            "Nút Đọc Thông Báo đã có sẵn trong Trung tâm điều khiển"
                        else ->
                            "Bạn có thể kéo Trung tâm điều khiển xuống → bấm 'Sửa' → thêm 'Đọc Thông Báo'"
                    }
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                }
                return
            }
        }
        AlertDialog.Builder(this)
            .setTitle("Thêm vào Trung tâm điều khiển")
            .setMessage("Vuốt thanh Trung tâm điều khiển từ mép trên xuống → bấm nút 'Sửa' ở dưới cùng → tìm và bấm dấu '+' vào ô 'Đọc Thông Báo' để đưa lên bảng nút nhanh.")
            .setPositiveButton("Đã hiểu", null)
            .show()
    }

    private fun requestAddNetBlockQuickTile() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val sbm = getSystemService(StatusBarManager::class.java)
            if (sbm != null) {
                sbm.requestAddTileService(
                    ComponentName(this, NetBlockTileService::class.java),
                    getString(R.string.netblock_tile_label),
                    Icon.createWithResource(this, R.drawable.ic_tile_netblock),
                    mainExecutor
                ) { resultCode ->
                    val msg = when (resultCode) {
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                            "Đã thêm nút 'Chặn mạng' lên Trung tâm điều khiển"
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                            "Nút 'Chặn mạng' đã có sẵn trên Trung tâm điều khiển"
                        else ->
                            "Kéo Trung tâm điều khiển xuống → bấm 'Sửa' → bấm dấu '+' vào ô 'Chặn mạng'"
                    }
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                }
                return
            }
        }
        AlertDialog.Builder(this)
            .setTitle("Thêm nút Chặn mạng lên thanh kéo xuống")
            .setMessage("Vuốt thanh Trung tâm điều khiển từ mép trên xuống → bấm nút 'Sửa' → tìm và bấm dấu '+' vào ô 'Chặn mạng' để bật/tắt nhanh chế độ Ẩn thân chỉ với 1 chạm.")
            .setPositiveButton("Đã hiểu", null)
            .show()
    }

    private fun openNotificationListenerSettings() {
        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        runCatching { startActivity(intent) }
    }

    private fun openTtsSettings() {
        val intent = Intent("com.android.settings.TTS_SETTINGS")
        runCatching { startActivity(intent) }
            .onFailure {
                runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            }
    }

    private fun requestBatteryOptimizationExemption() {
        val intent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:$packageName")
        )
        runCatching { startActivity(intent) }
            .onFailure {
                runCatching {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
            }
    }

    private fun checkForAppUpdate() {
        if (isCheckingUpdate) return
        isCheckingUpdate = true
        tvUpdateStatus.text = "Đang kiểm tra bản mới từ GitHub…"

        updateExecutor.execute {
            val result = AppUpdater.checkForUpdate()
            runOnUiThread {
                isCheckingUpdate = false
                when (result) {
                    is UpdateCheckResult.UpToDate -> {
                        tvUpdateStatus.text = "Đang dùng bản mới nhất (v${result.currentVersion})"
                        Toast.makeText(this, "Bạn đang dùng bản mới nhất v${result.currentVersion}", Toast.LENGTH_SHORT).show()
                    }
                    is UpdateCheckResult.Failed -> {
                        tvUpdateStatus.text = result.message
                        Toast.makeText(this, result.message, Toast.LENGTH_SHORT).show()
                    }
                    is UpdateCheckResult.Available -> {
                        tvUpdateStatus.text = "Có bản mới v${result.info.versionName} · Chạm để cài đặt"
                        showUpdateAvailableDialog(result.info)
                    }
                }
            }
        }
    }

    private fun showUpdateAvailableDialog(info: UpdateInfo) {
        val message = buildString {
            append("Phiên bản hiện tại: v${BuildConfig.VERSION_NAME}\n")
            append("Phiên bản mới: v${info.versionName}\n")
            if (info.notes.isNotEmpty()) {
                append("\nThay đổi:\n${info.notes}\n")
            }
            append("\nCài đè trực tiếp, giữ nguyên mọi cài đặt cũ.")
        }

        AlertDialog.Builder(this)
            .setTitle("Có phiên bản mới v${info.versionName}")
            .setMessage(message)
            .setPositiveButton("Tải & cập nhật") { _, _ ->
                if (!AppUpdater.canInstallApks(this)) {
                    pendingUpdateInfo = info
                    AlertDialog.Builder(this)
                        .setTitle("Cấp quyền cài bản cập nhật")
                        .setMessage("Bật 'Cho phép từ nguồn này' cho Tiện Ích 1 lần để cập nhật trực tiếp trong app.")
                        .setPositiveButton("Mở cài đặt") { _, _ ->
                            AppUpdater.openInstallPermissionSettings(this)
                        }
                        .setNegativeButton("Hủy") { _, _ -> pendingUpdateInfo = null }
                        .show()
                } else {
                    startUpdateDownloadAndInstall(info)
                }
            }
            .setNegativeButton("Để sau", null)
            .show()
    }

    private fun startUpdateDownloadAndInstall(info: UpdateInfo) {
        if (isCheckingUpdate) return
        isCheckingUpdate = true
        tvUpdateStatus.text = "Đang tải v${info.versionName} (0%)…"

        updateExecutor.execute {
            val result = AppUpdater.downloadApk(this, info.apkUrl) { percent ->
                runOnUiThread {
                    tvUpdateStatus.text = "Đang tải v${info.versionName} ($percent%)…"
                }
            }
            runOnUiThread {
                isCheckingUpdate = false
                result.onSuccess { apkFile ->
                    tvUpdateStatus.text = "Đã tải xong v${info.versionName} · Đang mở trình cài đặt"
                    val launched = AppUpdater.launchInstaller(this, apkFile)
                    if (!launched) {
                        Toast.makeText(this, "Không mở được trình cài đặt APK", Toast.LENGTH_SHORT).show()
                    }
                }.onFailure { err ->
                    val msg = err.message ?: "Tải bản cập nhật thất bại"
                    tvUpdateStatus.text = msg
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun simpleSeekListener(onChanged: (Int) -> Unit): SeekBar.OnSeekBarChangeListener {
        return object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) onChanged(progress)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        }
    }

    // =========================================================================
    // Widget Tab
    // =========================================================================

    private fun bindWidgetTab() {
        widgetPreviewInclude = findViewById(R.id.widgetPreviewInclude)
        tvWidgetActiveCount = findViewById(R.id.tvWidgetActiveCount)
        btnPinWidget = findViewById(R.id.btnPinWidget)
        btnRefreshWidget = findViewById(R.id.btnRefreshWidget)
        optWidgetLight = findViewById(R.id.optWidgetLight)
        optWidgetDark = findViewById(R.id.optWidgetDark)
        optWidgetTranslucent = findViewById(R.id.optWidgetTranslucent)
        optWidgetTransparent = findViewById(R.id.optWidgetTransparent)
        optWidgetAuto = findViewById(R.id.optWidgetAuto)
        optWidgetTimeOfDay = findViewById(R.id.optWidgetTimeOfDay)
        optLayoutHybrid = findViewById(R.id.optLayoutHybrid)
        optLayoutRings = findViewById(R.id.optLayoutRings)
        optLayoutBars = findViewById(R.id.optLayoutBars)
        tvWidgetHeadsetStatus = findViewById(R.id.tvWidgetHeadsetStatus)
        tvWidgetMemoryStatus = findViewById(R.id.tvWidgetMemoryStatus)
        tvWidgetWeatherStatus = findViewById(R.id.tvWidgetWeatherStatus)
        tvWidgetLocPerm = findViewById(R.id.tvWidgetLocPerm)
        btnGrantWidgetLoc = findViewById(R.id.btnGrantWidgetLoc)
        tvWidgetBtPerm = findViewById(R.id.tvWidgetBtPerm)
        btnGrantWidgetBt = findViewById(R.id.btnGrantWidgetBt)
        tvWidgetCalPerm = findViewById(R.id.tvWidgetCalPerm)
        btnGrantWidgetCal = findViewById(R.id.btnGrantWidgetCal)

        swLockscreenWidget = findViewById(R.id.swLockscreenWidget)
        swLockscreenDelivery = findViewById(R.id.swLockscreenDelivery)
        tvLockscreenStatus = findViewById(R.id.tvLockscreenStatus)
        btnCalibrateLockscreen = findViewById(R.id.btnCalibrateLockscreen)

        swHyperIslandNative = findViewById(R.id.swHyperIslandNative)
        tvHyperIslandStatus = findViewById(R.id.tvHyperIslandStatus)
        btnOpenHyperIslandSettings = findViewById(R.id.btnOpenHyperIslandSettings)
        btnTestHyperIsland = findViewById(R.id.btnTestHyperIsland)
        btnPreviewFloatingWidget = findViewById(R.id.btnPreviewFloatingWidget)

        swIslandEnabled = findViewById(R.id.swIslandEnabled)
        tvIslandAccPerm = findViewById(R.id.tvIslandAccPerm)
        btnGrantIslandAcc = findViewById(R.id.btnGrantIslandAcc)
        divIslandOverlayPerm = findViewById(R.id.divIslandOverlayPerm)
        rowIslandOverlayPerm = findViewById(R.id.rowIslandOverlayPerm)
        tvIslandOverlayPerm = findViewById(R.id.tvIslandOverlayPerm)
        btnGrantIslandOverlay = findViewById(R.id.btnGrantIslandOverlay)
        islandOptionsContainer = findViewById(R.id.islandOptionsContainer)
        swIslandDelivery = findViewById(R.id.swIslandDelivery)
        swIslandMusic = findViewById(R.id.swIslandMusic)
        swIslandAlwaysIdle = findViewById(R.id.swIslandAlwaysIdle)
        tvIslandMeasureStatus = findViewById(R.id.tvIslandMeasureStatus)
        btnCalibrateIsland = findViewById(R.id.btnCalibrateIsland)
        tvIslandIdleMeasureStatus = findViewById(R.id.tvIslandIdleMeasureStatus)
        btnCalibrateIslandIdle = findViewById(R.id.btnCalibrateIslandIdle)
        btnTestIslandDelivery = findViewById(R.id.btnTestIslandDelivery)

        btnPinWidget.setOnClickListener { requestPinHomeWidget() }
        btnRefreshWidget.setOnClickListener { refreshWidgetWeatherFromUi() }

        optWidgetLight.setOnClickListener { applyWidgetTheme(WidgetThemeStyle.LIGHT) }
        optWidgetDark.setOnClickListener { applyWidgetTheme(WidgetThemeStyle.DARK) }
        optWidgetTranslucent.setOnClickListener { applyWidgetTheme(WidgetThemeStyle.TRANSLUCENT) }
        optWidgetTransparent.setOnClickListener { applyWidgetTheme(WidgetThemeStyle.TRANSPARENT) }
        optWidgetAuto.setOnClickListener { applyWidgetTheme(WidgetThemeStyle.AUTO) }
        optWidgetTimeOfDay.setOnClickListener { applyWidgetTheme(WidgetThemeStyle.TIME_OF_DAY) }

        optLayoutHybrid.setOnClickListener { applyWidgetLayout(WidgetLayoutStyle.HYBRID) }
        optLayoutRings.setOnClickListener { applyWidgetLayout(WidgetLayoutStyle.RINGS) }
        optLayoutBars.setOnClickListener { applyWidgetLayout(WidgetLayoutStyle.BARS) }

        btnGrantWidgetLoc.setOnClickListener {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.ACCESS_FINE_LOCATION
                ),
                REQ_LOC_PERM
            )
        }

        btnGrantWidgetBt.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(
                        Manifest.permission.BLUETOOTH_CONNECT,
                        Manifest.permission.BLUETOOTH_SCAN
                    ),
                    REQ_BT_PERM
                )
            } else {
                refreshWidgetTabUi()
            }
        }

        btnGrantWidgetCal.setOnClickListener {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.READ_CALENDAR),
                REQ_CAL_PERM
            )
        }

        // Lockscreen pass-through Widget + Ride/Delivery bindings
        swLockscreenWidget.isChecked = widgetPrefs.lockscreenWidgetEnabled
        swLockscreenWidget.setOnCheckedChangeListener { _, checked ->
            widgetPrefs.lockscreenWidgetEnabled = checked
            IslandOverlayManager.onSettingsChanged(this)
            refreshWidgetTabUi()
        }

        swLockscreenDelivery.isChecked = widgetPrefs.lockscreenShowDelivery
        swLockscreenDelivery.setOnCheckedChangeListener { _, checked ->
            widgetPrefs.lockscreenShowDelivery = checked
            IslandOverlayManager.onSettingsChanged(this)
            refreshWidgetTabUi()
        }

        btnCalibrateLockscreen.setOnClickListener {
            IslandOverlayManager.startLockscreenCalibrationMode(this) {
                runOnUiThread {
                    if (!isDestroyed) refreshWidgetTabUi()
                }
            }
        }

        // Native Xiaomi HyperIsland bindings (mutually exclusive with Overlay Island)
        swHyperIslandNative.isChecked = widgetPrefs.hyperIslandNativeEnabled
        swHyperIslandNative.setOnCheckedChangeListener { _, checked ->
            if (syncingIslandModeSwitches) return@setOnCheckedChangeListener
            widgetPrefs.hyperIslandNativeEnabled = checked
            if (checked) {
                if (widgetPrefs.islandEnabled) {
                    syncingIslandModeSwitches = true
                    widgetPrefs.islandEnabled = false
                    swIslandEnabled.isChecked = false
                    setSectionInteractive(islandOptionsContainer, false)
                    syncingIslandModeSwitches = false
                    IslandOverlayManager.onSettingsChanged(this)
                }
                HyperIslandBridge.syncNow(this)
            } else {
                HyperIslandBridge.cancel(this)
            }
            refreshWidgetTabUi()
        }

        btnOpenHyperIslandSettings.setOnClickListener {
            Toast.makeText(
                this,
                "Bật quyền thông báo nổi bật / Xiaomi HyperIsland cho Đọc Thông Báo",
                Toast.LENGTH_LONG
            ).show()
            HyperIslandBridge.openHyperIslandSettings(this)
        }

        btnTestHyperIsland.setOnClickListener {
            if (!widgetPrefs.hyperIslandNativeEnabled) {
                swHyperIslandNative.isChecked = true
            }
            HyperIslandBridge.syncNow(this, forceDemoIfIdle = true)
            Toast.makeText(
                this,
                "Đã đẩy thẻ lên Xiaomi HyperIsland gốc (kiểm tra vùng tai thỏ & thanh thông báo)!",
                Toast.LENGTH_LONG
            ).show()
        }

        btnPreviewFloatingWidget.setOnClickListener {
            runCatching {
                startActivity(
                    Intent(this, FloatingWidgetPopupActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                )
            }
        }

        // Dynamic Island bindings (Primary - mutually exclusive with Native HyperIsland)
        swIslandEnabled.isChecked = widgetPrefs.islandEnabled
        setSectionInteractive(islandOptionsContainer, widgetPrefs.islandEnabled)
        swIslandEnabled.setOnCheckedChangeListener { _, checked ->
            if (syncingIslandModeSwitches) return@setOnCheckedChangeListener
            widgetPrefs.islandEnabled = checked
            setSectionInteractive(islandOptionsContainer, checked)
            if (checked && widgetPrefs.hyperIslandNativeEnabled) {
                syncingIslandModeSwitches = true
                widgetPrefs.hyperIslandNativeEnabled = false
                swHyperIslandNative.isChecked = false
                syncingIslandModeSwitches = false
                HyperIslandBridge.cancel(this)
            }
            IslandOverlayManager.onSettingsChanged(this)
        }

        btnGrantIslandAcc.setOnClickListener {
            Toast.makeText(
                this,
                "Chọn 'Ứng dụng đã tải xuống' → bật 'Đọc Thông Báo — Đảo thông minh'",
                Toast.LENGTH_LONG
            ).show()
            runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }

        btnGrantIslandOverlay.setOnClickListener {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            runCatching { startActivity(intent) }
                .onFailure { runCatching { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)) } }
        }

        swIslandDelivery.isChecked = widgetPrefs.islandShowDelivery
        swIslandDelivery.setOnCheckedChangeListener { _, checked ->
            widgetPrefs.islandShowDelivery = checked
            IslandOverlayManager.onSettingsChanged(this)
        }

        swIslandMusic.isChecked = widgetPrefs.islandYieldNativeMusic
        swIslandMusic.setOnCheckedChangeListener { _, checked ->
            widgetPrefs.islandYieldNativeMusic = checked
            IslandOverlayManager.onSettingsChanged(this, revealPillForPreview = !checked)
        }

        swIslandAlwaysIdle.isChecked = widgetPrefs.islandAlwaysShowIdle
        swIslandAlwaysIdle.setOnCheckedChangeListener { _, checked ->
            widgetPrefs.islandAlwaysShowIdle = checked
            IslandOverlayManager.onSettingsChanged(this)
        }

        btnCalibrateIsland.setOnClickListener {
            IslandOverlayManager.startCalibrationMode(this, forMusic = true) {
                runOnUiThread {
                    if (!isDestroyed) refreshWidgetTabUi()
                }
            }
        }

        btnCalibrateIslandIdle.setOnClickListener {
            IslandOverlayManager.startCalibrationMode(this, forMusic = false) {
                runOnUiThread {
                    if (!isDestroyed) refreshWidgetTabUi()
                }
            }
        }

        btnTestIslandDelivery.setOnClickListener {
            if (!IslandOverlayManager.hasAnyOverlayPermission(this)) {
                Toast.makeText(
                    this,
                    "Hãy cấp quyền Trợ năng (hoặc Hiển thị trên app khác) trước để thấy Đảo thông minh",
                    Toast.LENGTH_LONG
                ).show()
                return@setOnClickListener
            }
            if (!widgetPrefs.islandEnabled) {
                swIslandEnabled.isChecked = true
            }
            IslandOverlayManager.expandToDeliveryDemo(this)
            Toast.makeText(
                this,
                "Đã đẩy chuyến Grab mẫu (50N1-817.34 · 4p) lên Đảo & Màn hình khóa — chạm viên thuốc hoặc khóa máy mở sáng để xem!",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun startWidgetTabTicker() {
        uiHandler.removeCallbacks(widgetTabTicker)
        if (isUiResumed && activeTab == Tab.WIDGET) {
            uiHandler.postDelayed(widgetTabTicker, 3_000L)
        }
    }

    private fun stopWidgetTabTicker() {
        uiHandler.removeCallbacks(widgetTabTicker)
    }

    private fun applyWidgetTheme(style: WidgetThemeStyle) {
        widgetPrefs.themeStyle = style
        updateWidgetThemeToggle()
        HomeInfoWidgetProvider.bindViewPreview(this, widgetPreviewInclude)
        HomeInfoWidgetProvider.updateNow(this)
        IslandOverlayManager.refreshContent()
    }

    private fun applyWidgetLayout(style: WidgetLayoutStyle) {
        widgetPrefs.layoutStyle = style
        updateWidgetLayoutToggle()
        HomeInfoWidgetProvider.bindViewPreview(this, widgetPreviewInclude)
        HomeInfoWidgetProvider.updateNow(this)
        IslandOverlayManager.refreshContent()
    }

    private fun updateWidgetThemeToggle() {
        val style = widgetPrefs.themeStyle
        styleToggleOption(optWidgetLight, style == WidgetThemeStyle.LIGHT)
        styleToggleOption(optWidgetDark, style == WidgetThemeStyle.DARK)
        styleToggleOption(optWidgetTranslucent, style == WidgetThemeStyle.TRANSLUCENT)
        styleToggleOption(optWidgetTransparent, style == WidgetThemeStyle.TRANSPARENT)
        styleToggleOption(optWidgetAuto, style == WidgetThemeStyle.AUTO)
        styleToggleOption(optWidgetTimeOfDay, style == WidgetThemeStyle.TIME_OF_DAY)
    }

    private fun updateWidgetLayoutToggle() {
        val style = widgetPrefs.layoutStyle
        styleToggleOption(optLayoutHybrid, style == WidgetLayoutStyle.HYBRID)
        styleToggleOption(optLayoutRings, style == WidgetLayoutStyle.RINGS)
        styleToggleOption(optLayoutBars, style == WidgetLayoutStyle.BARS)
    }

    private fun refreshWidgetTabUi() {
        updateWidgetThemeToggle()
        updateWidgetLayoutToggle()
        HomeInfoWidgetProvider.bindViewPreview(this, widgetPreviewInclude)

        val mgr = AppWidgetManager.getInstance(this)
        val ids = mgr.getAppWidgetIds(ComponentName(this, HomeInfoWidgetProvider::class.java))
        tvWidgetActiveCount.text = if (ids.isEmpty()) {
            "Chưa đặt ra màn hình chính"
        } else {
            "Đang bật (${ids.size} widget)"
        }

        val okColor = ContextCompat.getColor(this, R.color.status_ok)
        val warnColor = ContextCompat.getColor(this, R.color.status_warn)
        val secondaryColor = ContextCompat.getColor(this, R.color.text_secondary)

        val hs = DeviceStatusReader.readHeadsetStatus(this)
        if (hs.connected) {
            tvWidgetHeadsetStatus.text = "${hs.name} · ${hs.formatCompactBattery()}"
            tvWidgetHeadsetStatus.setTextColor(okColor)
        } else {
            tvWidgetHeadsetStatus.text = "Chưa kết nối · Tự hiện tên & pin ngay khi đeo tai nghe"
            tvWidgetHeadsetStatus.setTextColor(secondaryColor)
        }

        val bat = DeviceStatusReader.readPhoneBattery(this)
        val batChargeInfo = if (bat.isCharging && bat.chargingWatts != null) {
            " · Đang sạc ${bat.chargingWatts}W"
        } else if (bat.isCharging) {
            " · Đang sạc"
        } else {
            ""
        }
        val mem = DeviceStatusReader.readSystemMemory(this)
        tvWidgetMemoryStatus.text = String.format(
            Locale.US,
            "Pin %d%% (%.1f°C%s) · RAM %d%% (%s) · Bộ nhớ %d%% (%s)",
            bat.percent,
            bat.tempCelsius,
            batChargeInfo,
            mem.ramPercent,
            mem.formatRamDetail(),
            mem.storagePercent,
            mem.formatStorageDetail()
        )

        val weather = widgetPrefs.loadWeather()
        if (weather != null) {
            val timeStr = timeFormat.format(Date(weather.updatedAtMs))
            val isDay = HomeInfoWidgetProvider.resolveEffectiveIsDay(weather, Calendar.getInstance())
            val desc = WeatherParser.descriptionVi(weather.currentCode, isDay)
            val humPart = if (weather.humidity in 0..100) " · Ẩm ${weather.humidity}%" else ""
            val windDir = WeatherParser.windDirectionVi(weather.windDirectionDeg)
            val windPart = String.format(Locale.US, " · Gió %s %.1f km/h", windDir, weather.windSpeedKmh)
            tvWidgetWeatherStatus.text = "${weather.locationName} · ${weather.currentTemp}° ($desc)$humPart$windPart · ${weather.sourceLabel} ($timeStr)"
        } else {
            tvWidgetWeatherStatus.text = "Chưa có dữ liệu thời tiết · Bấm Làm mới để tải"
        }

        val hasLoc = WeatherClient.hasLocationPermission(this)
        tvWidgetLocPerm.text = if (hasLoc) "Đã cấp quyền (tự định vị Quận/Huyện)" else "Chưa cấp quyền"
        tvWidgetLocPerm.setTextColor(if (hasLoc) okColor else warnColor)
        btnGrantWidgetLoc.visibility = if (hasLoc) View.GONE else View.VISIBLE

        val hasBt = DeviceStatusReader.hasBluetoothPermission(this) &&
            DeviceStatusReader.hasBluetoothScanPermission(this)
        tvWidgetBtPerm.text = if (hasBt) "Đã cấp quyền (tên & pin tai nghe / T-P-Hộp)" else "Chưa cấp đủ quyền"
        tvWidgetBtPerm.setTextColor(if (hasBt) okColor else warnColor)
        btnGrantWidgetBt.visibility = if (hasBt) View.GONE else View.VISIBLE

        val hasCal = DeviceCalendarReader.hasCalendarPermission(this)
        val calHighlight = DeviceCalendarReader.readTodayHighlight(this)
        tvWidgetCalPerm.text = if (hasCal) {
            "Đã cấp quyền · ${calHighlight.header}: ${calHighlight.title}"
        } else {
            "Chưa cấp quyền (đang tự lật Lễ Tết, Mùng 1 & Rằm)"
        }
        tvWidgetCalPerm.setTextColor(if (hasCal) okColor else warnColor)
        btnGrantWidgetCal.visibility = if (hasCal) View.GONE else View.VISIBLE

        // Lockscreen Widget & Delivery summary
        tvLockscreenStatus.text = "Vị trí ${widgetPrefs.lockscreenYPercent}% · Nền kính ${widgetPrefs.lockscreenBgAlpha}% · Xuyên chạm 100%"
        tvLockscreenStatus.setTextColor(if (widgetPrefs.lockscreenWidgetEnabled || widgetPrefs.lockscreenShowDelivery) okColor else secondaryColor)

        // Native Xiaomi HyperIsland status
        val canPromoted = HyperIslandBridge.canPostPromotedNotifications(this)
        val canFocus = HyperIslandBridge.canShowXiaomiFocus(this)
        when {
            canPromoted || canFocus -> {
                tvHyperIslandStatus.text = "Đã cấp quyền · Sẵn sàng chạy trên HyperIsland gốc"
                tvHyperIslandStatus.setTextColor(okColor)
                btnOpenHyperIslandSettings.text = "Cài đặt"
            }
            else -> {
                tvHyperIslandStatus.text = "Mở Cài đặt → Xiaomi HyperIsland để bật Đọc Thông Báo"
                tvHyperIslandStatus.setTextColor(warnColor)
                btnOpenHyperIslandSettings.text = "Mở cài đặt"
            }
        }

        // Dynamic Island live permission state
        val hasAcc = IslandOverlayManager.isAccessibilityConnected()
        val hasOverlay = IslandOverlayManager.canDrawFallbackOverlay(this)
        tvIslandAccPerm.text = if (hasAcc) {
            "Đang hoạt động (ôm khít lỗ camera)"
        } else {
            "Chưa bật (bật để vẽ đè khít lên lỗ camera)"
        }
        tvIslandAccPerm.setTextColor(if (hasAcc) okColor else warnColor)
        btnGrantIslandAcc.visibility = if (hasAcc) View.GONE else View.VISIBLE

        // Only show fallback overlay row when Accessibility isn't enabled yet
        val showFallbackRow = !hasAcc
        divIslandOverlayPerm.visibility = if (showFallbackRow) View.VISIBLE else View.GONE
        rowIslandOverlayPerm.visibility = if (showFallbackRow) View.VISIBLE else View.GONE
        tvIslandOverlayPerm.text = if (hasOverlay) {
            "Đã cấp (đang dùng chế độ dự phòng)"
        } else {
            "Chưa cấp (tùy chọn nếu không bật Trợ năng)"
        }
        tvIslandOverlayPerm.setTextColor(if (hasOverlay) okColor else secondaryColor)
        btnGrantIslandOverlay.visibility = if (hasOverlay) View.GONE else View.VISIBLE

        if (widgetPrefs.islandHasMeasured) {
            tvIslandMeasureStatus.text =
                "Đã đo: ${widgetPrefs.islandMeasuredWDp}×${widgetPrefs.islandMeasuredHDp} dp · Y ${widgetPrefs.islandMeasuredYDp} dp"
            tvIslandMeasureStatus.setTextColor(okColor)
            btnCalibrateIsland.text = "Đo lại"
        } else {
            tvIslandMeasureStatus.text = "Chưa đo · Bật nhạc rồi bấm Đo khi nhạc"
            tvIslandMeasureStatus.setTextColor(secondaryColor)
            btnCalibrateIsland.text = "Đo khi nhạc"
        }

        if (widgetPrefs.islandHasIdleMeasured) {
            tvIslandIdleMeasureStatus.text =
                "Đã chỉnh: ${widgetPrefs.islandIdleWDp}×${widgetPrefs.islandIdleHDp} dp · Y ${widgetPrefs.islandIdleYDp} dp"
            tvIslandIdleMeasureStatus.setTextColor(okColor)
            btnCalibrateIslandIdle.text = "Chỉnh lại"
        } else {
            tvIslandIdleMeasureStatus.text = "Mặc định gọn quanh camera · Chạm để tự chỉnh"
            tvIslandIdleMeasureStatus.setTextColor(secondaryColor)
            btnCalibrateIslandIdle.text = "Chỉnh không nhạc"
        }
    }

    private fun refreshWidgetWeatherFromUi() {
        if (isRefreshingWidget) return
        isRefreshingWidget = true
        btnRefreshWidget.text = "Đang tải…"
        HomeInfoWidgetProvider.refreshWeatherInBackground(this, forceNetwork = true) {
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                isRefreshingWidget = false
                btnRefreshWidget.text = getString(R.string.btn_refresh_widget)
                refreshWidgetTabUi()
                Toast.makeText(this, "Đã làm mới thời tiết & widget", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun requestPinHomeWidget() {
        val mgr = AppWidgetManager.getInstance(this)
        val provider = ComponentName(this, HomeInfoWidgetProvider::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && mgr.isRequestPinAppWidgetSupported) {
            val requested = runCatching {
                mgr.requestPinAppWidget(provider, null, null)
            }.getOrDefault(false)
            if (requested) {
                Toast.makeText(
                    this,
                    "Xác nhận trên cửa sổ bật lên để thêm Widget ra màn hình chính",
                    Toast.LENGTH_LONG
                ).show()
                return
            }
        }
        AlertDialog.Builder(this)
            .setTitle("Thêm Widget ra màn hình chính")
            .setMessage(
                "1. Ra màn hình chính, nhấn giữ vào khoảng trống\n" +
                    "2. Chọn mục Widget (Tiện ích)\n" +
                    "3. Tìm \"Đọc Thông Báo\" và kéo Widget Đồng hồ · Lịch Âm · Pin · Thời tiết ra màn hình."
            )
            .setPositiveButton("Đã hiểu", null)
            .show()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            REQ_LOC_PERM -> {
                val granted = grantResults.any { it == PackageManager.PERMISSION_GRANTED }
                refreshWidgetTabUi()
                if (granted) {
                    refreshWidgetWeatherFromUi()
                } else if (!ActivityCompat.shouldShowRequestPermissionRationale(
                        this,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    )
                ) {
                    showOpenAppPermSettingsDialog(
                        "Quyền Vị trí",
                        "Hãy mở Cài đặt ứng dụng → Quyền → Vị trí → chọn 'Chỉ cho phép khi dùng ứng dụng' hoặc 'Luôn cho phép' để widget tự định vị thời tiết."
                    )
                }
            }
            REQ_BT_PERM -> {
                val granted = grantResults.any { it == PackageManager.PERMISSION_GRANTED }
                refreshWidgetTabUi()
                HomeInfoWidgetProvider.updateNow(this)
                if (granted) {
                    DeviceStatusReader.triggerQuickBleBatteryProbeIfNeeded(this) {
                        runOnUiThread {
                            if (!isDestroyed) refreshWidgetTabUi()
                            HomeInfoWidgetProvider.updateNow(this)
                        }
                    }
                    Toast.makeText(this, "Đã bật hiển thị tên & pin tai nghe Bluetooth", Toast.LENGTH_SHORT).show()
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    !ActivityCompat.shouldShowRequestPermissionRationale(
                        this,
                        Manifest.permission.BLUETOOTH_CONNECT
                    )
                ) {
                    showOpenAppPermSettingsDialog(
                        "Quyền Thiết bị ở gần",
                        "Hãy mở Cài đặt ứng dụng → Quyền → Thiết bị ở gần → Cho phép để widget hiển thị tên và % pin mọi tai nghe Bluetooth."
                    )
                }
            }
            REQ_CAL_PERM -> {
                val granted = grantResults.any { it == PackageManager.PERMISSION_GRANTED }
                refreshWidgetTabUi()
                HomeInfoWidgetProvider.updateNow(this)
                if (granted) {
                    Toast.makeText(this, "Đã bật hiển thị sinh nhật & sự kiện từ Lịch máy", Toast.LENGTH_SHORT).show()
                } else if (!ActivityCompat.shouldShowRequestPermissionRationale(
                        this,
                        Manifest.permission.READ_CALENDAR
                    )
                ) {
                    showOpenAppPermSettingsDialog(
                        "Quyền đọc Lịch",
                        "Hãy mở Cài đặt ứng dụng → Quyền → Lịch → Cho phép để widget tự lật sinh nhật và sự kiện cá nhân trong Lịch máy."
                    )
                }
            }
        }
    }

    private fun showOpenAppPermSettingsDialog(title: String, message: String) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("Mở Cài đặt") { _, _ ->
                runCatching {
                    val i = Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", packageName, null)
                    )
                    startActivity(i)
                }
            }
            .setNegativeButton("Đóng", null)
            .show()
    }

    companion object {
        const val EXTRA_OPEN_TAB = "extra_open_tab"
        private const val REQ_LOC_PERM = 4001
        private const val REQ_BT_PERM = 4002
        private const val REQ_CAL_PERM = 4003
    }
}
