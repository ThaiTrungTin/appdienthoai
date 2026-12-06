package com.thaitrungtin.docthongbao.ui

import android.app.TimePickerDialog
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.thaitrungtin.docthongbao.BuildConfig
import com.thaitrungtin.docthongbao.R
import com.thaitrungtin.docthongbao.core.AppUpdater
import com.thaitrungtin.docthongbao.core.BankNotificationParser
import com.thaitrungtin.docthongbao.core.BankSpeechConfig
import com.thaitrungtin.docthongbao.core.NotificationFormatter
import com.thaitrungtin.docthongbao.core.NotificationPayload
import com.thaitrungtin.docthongbao.core.OemSettingsHelper
import com.thaitrungtin.docthongbao.core.SpeechOptions
import com.thaitrungtin.docthongbao.core.TtsVoiceState
import com.thaitrungtin.docthongbao.core.UpdateCheckResult
import com.thaitrungtin.docthongbao.core.UpdateInfo
import com.thaitrungtin.docthongbao.core.VoiceSpeaker
import com.thaitrungtin.docthongbao.data.AppConditionOverrides
import com.thaitrungtin.docthongbao.data.AppPriority
import com.thaitrungtin.docthongbao.data.AppSettings
import com.thaitrungtin.docthongbao.data.AudioChannelMode
import com.thaitrungtin.docthongbao.data.BankReadStyle
import com.thaitrungtin.docthongbao.data.ImportantReadMode
import com.thaitrungtin.docthongbao.data.ScreenCondition
import com.thaitrungtin.docthongbao.data.SpeechLogStore
import com.thaitrungtin.docthongbao.data.TriStateOverride
import com.thaitrungtin.docthongbao.service.NotificationReaderService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private enum class Tab { HOME, APPS, SETTINGS }
    private enum class AppFilter { ALL, BANK, IMPORTANT, MUTED }

    private lateinit var settings: AppSettings
    private lateinit var speaker: VoiceSpeaker

    private val bgExecutor = Executors.newSingleThreadExecutor()
    private val updateExecutor = Executors.newSingleThreadExecutor()
    private val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())

    private var isCheckingUpdate = false
    private var pendingUpdateInfo: UpdateInfo? = null

    private var activeTab = Tab.HOME
    private var appFilter = AppFilter.ALL
    private var searchQuery = ""
    private var showSystemApps = false
    private var allInstalledApps: List<InstalledAppInfo> = emptyList()
    private var appsLoaded = false

    private lateinit var appAdapter: AppListAdapter

    // Tabs & Header
    private lateinit var tvHeaderBadge: TextView
    private lateinit var tvTabHome: TextView
    private lateinit var tvTabApps: TextView
    private lateinit var tvTabSettings: TextView
    private lateinit var indTabHome: View
    private lateinit var indTabApps: View
    private lateinit var indTabSettings: View
    private lateinit var panelHome: View
    private lateinit var panelApps: View
    private lateinit var panelSettings: View

    // Home views
    private lateinit var swMaster: SwitchCompat
    private lateinit var tvPermStatus: TextView
    private lateinit var btnGrantPerm: TextView
    private lateinit var tvTtsStatus: TextView
    private lateinit var btnOpenTtsHome: TextView
    private lateinit var tvRuleSummary: TextView
    private lateinit var tvRecentEmpty: TextView
    private lateinit var recentLogList: LinearLayout

    // Apps views
    private lateinit var chipAll: TextView
    private lateinit var chipBank: TextView
    private lateinit var chipImportant: TextView
    private lateinit var chipMuted: TextView
    private lateinit var tvAppsState: TextView
    private lateinit var rvApps: RecyclerView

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

    private data class InstalledAppInfo(
        val packageName: String,
        val rawName: String,
        val isSystem: Boolean
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        settings = AppSettings(this)
        speaker = VoiceSpeaker.getInstance(this)

        applyEdgeToEdgeInsets()
        bindTabs()
        bindHomeTab()
        bindAppsTab()
        bindSettingsTab()

        SpeechLogStore.addListener(logListener)
        NotificationReaderService.addConnectionListener(connectionListener)

        switchTab(Tab.HOME)
        probeTtsStatus()
        loadInstalledAppsAsync()
    }

    override fun onResume() {
        super.onResume()
        NotificationReaderService.syncServiceFromUi(this)
        refreshStatusAndSummary()
        renderRecentLogs()

        // If the user just returned from granting "Install unknown apps", continue downloading/installing.
        val pending = pendingUpdateInfo
        if (pending != null && AppUpdater.canInstallApks(this)) {
            pendingUpdateInfo = null
            startUpdateDownloadAndInstall(pending)
        }
    }

    override fun onDestroy() {
        SpeechLogStore.removeListener(logListener)
        NotificationReaderService.removeConnectionListener(connectionListener)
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
        tvTabHome = findViewById(R.id.tvTabHome)
        tvTabApps = findViewById(R.id.tvTabApps)
        tvTabSettings = findViewById(R.id.tvTabSettings)
        indTabHome = findViewById(R.id.indTabHome)
        indTabApps = findViewById(R.id.indTabApps)
        indTabSettings = findViewById(R.id.indTabSettings)
        panelHome = findViewById(R.id.panelHome)
        panelApps = findViewById(R.id.panelApps)
        panelSettings = findViewById(R.id.panelSettings)

        findViewById<View>(R.id.tabHome).setOnClickListener { switchTab(Tab.HOME) }
        findViewById<View>(R.id.tabApps).setOnClickListener { switchTab(Tab.APPS) }
        findViewById<View>(R.id.tabSettings).setOnClickListener { switchTab(Tab.SETTINGS) }
    }

    private fun switchTab(tab: Tab) {
        activeTab = tab
        panelHome.visibility = if (tab == Tab.HOME) View.VISIBLE else View.GONE
        panelApps.visibility = if (tab == Tab.APPS) View.VISIBLE else View.GONE
        panelSettings.visibility = if (tab == Tab.SETTINGS) View.VISIBLE else View.GONE

        styleTab(tvTabHome, indTabHome, tab == Tab.HOME)
        styleTab(tvTabApps, indTabApps, tab == Tab.APPS)
        styleTab(tvTabSettings, indTabSettings, tab == Tab.SETTINGS)

        if (tab == Tab.HOME) {
            refreshStatusAndSummary()
            renderRecentLogs()
        } else if (tab == Tab.APPS) {
            refreshFilteredApps()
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
                speaker.stop()
            }
            NotificationReaderService.syncServiceFromUi(this)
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
                refreshFilteredApps()
                refreshStatusAndSummary()
            },
            onAliasClicked = { item ->
                showAliasDialog(item)
            }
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
        chipBank.setOnClickListener { setAppFilter(AppFilter.BANK) }
        chipImportant.setOnClickListener { setAppFilter(AppFilter.IMPORTANT) }
        chipMuted.setOnClickListener { setAppFilter(AppFilter.MUTED) }

        cbSystem.setOnCheckedChangeListener { _, isChecked ->
            showSystemApps = isChecked
            refreshFilteredApps()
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
        bankOptionsContainer.visibility = if (settings.bankSectionEnabled) View.VISIBLE else View.GONE
        swBankEnabled.setOnCheckedChangeListener { _, checked ->
            settings.bankSectionEnabled = checked
            bankOptionsContainer.visibility = if (checked) View.VISIBLE else View.GONE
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
                appsLoaded = true
                updateDefaultRuleToggle()
                refreshFilteredApps()
                refreshStatusAndSummary()
            }
        }
    }

    private fun setAppFilter(filter: AppFilter) {
        appFilter = filter
        styleChip(chipAll, filter == AppFilter.ALL)
        styleChip(chipBank, filter == AppFilter.BANK)
        styleChip(chipImportant, filter == AppFilter.IMPORTANT)
        styleChip(chipMuted, filter == AppFilter.MUTED)
        refreshFilteredApps()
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

    private fun refreshFilteredApps() {
        if (!appsLoaded) {
            tvAppsState.visibility = View.VISIBLE
            tvAppsState.text = getString(R.string.apps_loading)
            return
        }

        val query = searchQuery.lowercase(Locale.getDefault())
        val rows = allInstalledApps.asSequence()
            .filter { showSystemApps || !it.isSystem }
            .map { info ->
                val explicit = settings.getExplicitPriority(info.packageName)
                val effective = explicit ?: settings.defaultUnlistedPriority
                val alias = settings.getCustomAlias(info.packageName)
                val spoken = NotificationFormatter.resolveSpokenAppName(info.rawName, alias)
                val readOverride = settings.getAppReadModeOverride(info.packageName)
                val condOverrides = settings.getAppConditionOverrides(info.packageName)
                val isBank = BankNotificationParser.isKnownBankPackage(info.packageName)
                AppRowItem(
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
                    isSystem = info.isSystem
                )
            }
            .filter { row ->
                when (appFilter) {
                    AppFilter.ALL -> true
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
                compareByDescending<AppRowItem> { it.effectivePriority == AppPriority.IMPORTANT }
                    .thenByDescending { it.hasExplicitRule && it.effectivePriority == AppPriority.MUTED }
                    .thenBy { it.spokenName.lowercase(Locale.getDefault()) }
            )
            .toList()

        appAdapter.submitList(rows)
        if (rows.isEmpty()) {
            tvAppsState.visibility = View.VISIBLE
            tvAppsState.text = getString(R.string.apps_empty)
        } else {
            tvAppsState.visibility = View.GONE
        }
    }

    private fun showAliasDialog(item: AppRowItem) {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_app_config, null)
        val dp = resources.displayMetrics.density

        val input = view.findViewById<EditText>(R.id.etDialogAlias).apply {
            hint = NotificationFormatter.cleanAppName(item.rawName)
            setText(item.customAlias ?: "")
        }

        val tvModeLabel = view.findViewById<TextView>(R.id.tvDialogModeLabel)
        tvModeLabel.text = if (item.isBankApp) {
            "Kiểu đọc riêng cho ngân hàng / ví này"
        } else {
            "Kiểu đọc riêng khi đặt mức Q.Trọng"
        }

        val modeOptions: List<Pair<ImportantReadMode?, String>> = if (item.isBankApp) {
            listOf(
                null to "Theo cài đặt mục Ngân hàng & Ví",
                ImportantReadMode.BANK_AMOUNT_ONLY to "Siêu gọn (\"Bạn đã nhận 10.000 đồng\")",
                ImportantReadMode.BANK_AMOUNT_WITH_APP to "Có tên ngân hàng (\"VCB: Bạn đã nhận 10.000 đồng\")",
                ImportantReadMode.BANK_SMART to "Số tiền + nội dung chuyển khoản (ẩn số dư)",
                ImportantReadMode.TITLE_AND_BODY to "Đọc đầy đủ toàn bộ thông báo"
            )
        } else {
            listOf(
                null to "Theo cài đặt chung",
                ImportantReadMode.SENDER_MESSAGE to "Chỉ đọc người gửi (Zalo, Messenger)",
                ImportantReadMode.TITLE_ONLY to "Chỉ đọc tiêu đề ngắn",
                ImportantReadMode.TITLE_AND_BODY to "Đọc đầy đủ nội dung (tối đa 450 ký tự)",
                ImportantReadMode.BANK_AMOUNT_ONLY to "Chỉ đọc số tiền (nếu là ngân hàng / ví chưa nhận diện)"
            )
        }

        val radioGroup = view.findViewById<RadioGroup>(R.id.rgDialogReadMode)
        val rbIds = IntArray(modeOptions.size)
        modeOptions.forEachIndexed { idx, (mode, label) ->
            val rb = RadioButton(this).apply {
                id = View.generateViewId()
                text = label
                textSize = 13f
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
                setPadding((4 * dp).toInt(), (5 * dp).toInt(), 0, (5 * dp).toInt())
            }
            rbIds[idx] = rb.id
            radioGroup.addView(rb)
            if (mode == item.readModeOverride) {
                radioGroup.check(rb.id)
            }
        }

        // Per-app condition overrides state
        var selScreen: ScreenCondition? = item.conditionOverrides.screenCondition
        var selSilent: TriStateOverride = item.conditionOverrides.respectSilent
        var selDnd: TriStateOverride = item.conditionOverrides.respectDnd
        var selHp: TriStateOverride = item.conditionOverrides.onlyHeadphones
        var selQuiet: TriStateOverride = item.conditionOverrides.respectQuietHours
        var selDelay: Long? = item.conditionOverrides.delayMsOverride

        // 1. Screen condition 4-way
        val scrViews = listOf(
            view.findViewById<TextView>(R.id.dlgScrInherit) to null,
            view.findViewById<TextView>(R.id.dlgScrBoth) to ScreenCondition.BOTH,
            view.findViewById<TextView>(R.id.dlgScrOff) to ScreenCondition.SCREEN_OFF_ONLY,
            view.findViewById<TextView>(R.id.dlgScrOn) to ScreenCondition.SCREEN_ON_ONLY
        )
        fun renderScreen() {
            scrViews.forEach { (tv, value) -> styleToggleOption(tv, selScreen == value) }
        }
        scrViews.forEach { (tv, value) ->
            tv.setOnClickListener { selScreen = value; renderScreen() }
        }
        renderScreen()

        // 2. Silent/Vibrate 3-way (INHERIT / FORCE_ON = Respect / FORCE_OFF = Always speak)
        val silentViews = listOf(
            view.findViewById<TextView>(R.id.dlgSilentInherit) to TriStateOverride.INHERIT,
            view.findViewById<TextView>(R.id.dlgSilentRespect) to TriStateOverride.FORCE_ON,
            view.findViewById<TextView>(R.id.dlgSilentAlways) to TriStateOverride.FORCE_OFF
        )
        fun renderSilent() {
            silentViews.forEach { (tv, value) -> styleToggleOption(tv, selSilent == value) }
        }
        silentViews.forEach { (tv, value) ->
            tv.setOnClickListener { selSilent = value; renderSilent() }
        }
        renderSilent()

        // 3. DND 3-way
        val dndViews = listOf(
            view.findViewById<TextView>(R.id.dlgDndInherit) to TriStateOverride.INHERIT,
            view.findViewById<TextView>(R.id.dlgDndRespect) to TriStateOverride.FORCE_ON,
            view.findViewById<TextView>(R.id.dlgDndAlways) to TriStateOverride.FORCE_OFF
        )
        fun renderDnd() {
            dndViews.forEach { (tv, value) -> styleToggleOption(tv, selDnd == value) }
        }
        dndViews.forEach { (tv, value) ->
            tv.setOnClickListener { selDnd = value; renderDnd() }
        }
        renderDnd()

        // 4. Headphones 3-way (INHERIT / FORCE_OFF = Any speaker / FORCE_ON = Headphones only)
        val hpViews = listOf(
            view.findViewById<TextView>(R.id.dlgHpInherit) to TriStateOverride.INHERIT,
            view.findViewById<TextView>(R.id.dlgHpAnySpeaker) to TriStateOverride.FORCE_OFF,
            view.findViewById<TextView>(R.id.dlgHpOnly) to TriStateOverride.FORCE_ON
        )
        fun renderHp() {
            hpViews.forEach { (tv, value) -> styleToggleOption(tv, selHp == value) }
        }
        hpViews.forEach { (tv, value) ->
            tv.setOnClickListener { selHp = value; renderHp() }
        }
        renderHp()

        // 5. Quiet hours 3-way
        val quietViews = listOf(
            view.findViewById<TextView>(R.id.dlgQuietInherit) to TriStateOverride.INHERIT,
            view.findViewById<TextView>(R.id.dlgQuietRespect) to TriStateOverride.FORCE_ON,
            view.findViewById<TextView>(R.id.dlgQuietAlways) to TriStateOverride.FORCE_OFF
        )
        fun renderQuiet() {
            quietViews.forEach { (tv, value) -> styleToggleOption(tv, selQuiet == value) }
        }
        quietViews.forEach { (tv, value) ->
            tv.setOnClickListener { selQuiet = value; renderQuiet() }
        }
        renderQuiet()

        // 6. Delay 5-way
        val delayViews = listOf(
            view.findViewById<TextView>(R.id.dlgDelayInherit) to null,
            view.findViewById<TextView>(R.id.dlgDelay0) to 0L,
            view.findViewById<TextView>(R.id.dlgDelay06) to 600L,
            view.findViewById<TextView>(R.id.dlgDelay12) to 1200L,
            view.findViewById<TextView>(R.id.dlgDelay20) to 2000L
        )
        fun renderDelay() {
            delayViews.forEach { (tv, value) -> styleToggleOption(tv, selDelay == value) }
        }
        delayViews.forEach { (tv, value) ->
            tv.setOnClickListener { selDelay = value; renderDelay() }
        }
        renderDelay()

        AlertDialog.Builder(this)
            .setTitle(item.rawName)
            .setView(view)
            .setPositiveButton("Lưu") { _, _ ->
                settings.setCustomAlias(item.packageName, input.text.toString())
                val checkedIdx = rbIds.indexOf(radioGroup.checkedRadioButtonId)
                val selectedMode = if (checkedIdx >= 0) modeOptions[checkedIdx].first else null
                settings.setAppReadModeOverride(item.packageName, selectedMode)
                val newOverrides = AppConditionOverrides(
                    screenCondition = selScreen,
                    respectSilent = selSilent,
                    respectDnd = selDnd,
                    onlyHeadphones = selHp,
                    respectQuietHours = selQuiet,
                    delayMsOverride = selDelay
                )
                settings.setAppConditionOverrides(item.packageName, newOverrides)
                // If user picked a specialized read mode on a muted/normal app, promote it to Important.
                if (selectedMode != null && item.effectivePriority != AppPriority.IMPORTANT) {
                    settings.setAppPriority(item.packageName, AppPriority.IMPORTANT)
                }
                refreshFilteredApps()
                refreshStatusAndSummary()
            }
            .setNeutralButton("Mặc định") { _, _ ->
                settings.setCustomAlias(item.packageName, null)
                settings.setAppReadModeOverride(item.packageName, null)
                settings.clearAppConditionOverrides(item.packageName)
                refreshFilteredApps()
                refreshStatusAndSummary()
            }
            .setNegativeButton("Hủy", null)
            .show()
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
        quietHoursRangeContainer.visibility = if (enabled) View.VISIBLE else View.GONE
        btnQuietStart.text = "${getString(R.string.quiet_start_label)}: ${formatMinute(settings.quietStartMinute)}"
        btnQuietEnd.text = "${getString(R.string.quiet_end_label)}: ${formatMinute(settings.quietEndMinute)}"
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
                        .setMessage("Bật 'Cho phép từ nguồn này' cho Đọc Thông Báo 1 lần để cập nhật trực tiếp trong app.")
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
}
