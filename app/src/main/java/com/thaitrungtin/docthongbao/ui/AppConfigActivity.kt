package com.thaitrungtin.docthongbao.ui

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.thaitrungtin.docthongbao.R
import com.thaitrungtin.docthongbao.core.AutoDismissEvaluator
import com.thaitrungtin.docthongbao.core.BankNotificationParser
import com.thaitrungtin.docthongbao.core.BankSpeechConfig
import com.thaitrungtin.docthongbao.core.NotificationFormatter
import com.thaitrungtin.docthongbao.core.NotificationPayload
import com.thaitrungtin.docthongbao.core.SpeechOptions
import com.thaitrungtin.docthongbao.core.VoiceSpeaker
import com.thaitrungtin.docthongbao.data.AppConditionOverrides
import com.thaitrungtin.docthongbao.data.AppPriority
import com.thaitrungtin.docthongbao.data.AppSettings
import com.thaitrungtin.docthongbao.data.BankReadStyle
import com.thaitrungtin.docthongbao.data.ImportantReadMode
import com.thaitrungtin.docthongbao.data.ScreenCondition
import com.thaitrungtin.docthongbao.data.TriStateOverride
import com.thaitrungtin.docthongbao.service.NotificationReaderService
import java.util.Locale

class AppConfigActivity : AppCompatActivity() {

    private lateinit var settings: AppSettings
    private lateinit var speaker: VoiceSpeaker

    private var targetPackage: String = ""
    private var rawAppName: String = ""
    private var isBankApp: Boolean = false

    // Working editable state
    private var priorityChanged = false
    private var currentPriority = AppPriority.MUTED

    private var readModeOverridden = false
    private var displayedReadMode: ImportantReadMode = ImportantReadMode.SENDER_MESSAGE

    private var screenOverride: ScreenCondition? = null
    private var silentOverride: TriStateOverride = TriStateOverride.INHERIT
    private var dndOverride: TriStateOverride = TriStateOverride.INHERIT
    private var hpOverride: TriStateOverride = TriStateOverride.INHERIT
    private var quietOverride: TriStateOverride = TriStateOverride.INHERIT
    private var delayOverride: Long? = null

    private var autoDismissSecOverride: Int? = null
    private var autoDismissOnlyUnlockedOverride: TriStateOverride = TriStateOverride.INHERIT

    // Views
    private lateinit var aliasSectionContainer: View
    private lateinit var etAlias: EditText
    private lateinit var tvNormalPreview: TextView
    private lateinit var tagPrioritySource: TextView
    private lateinit var cfgPrioMuted: TextView
    private lateinit var cfgPrioNormal: TextView
    private lateinit var cfgPrioImportant: TextView

    private lateinit var rowCfgAutoDismiss: View
    private lateinit var tagAutoDismissSource: TextView
    private lateinit var tvCfgAutoDismissValue: TextView
    private lateinit var cfgAutoDismissScreenRow: View
    private lateinit var tagAutoDismissScreenSource: TextView
    private lateinit var cfgAutoDismissUnlockedOnly: TextView
    private lateinit var cfgAutoDismissAlways: TextView

    private lateinit var readModeHeaderRow: View
    private lateinit var tvSectionReadMode: TextView
    private lateinit var tagReadModeSource: TextView
    private lateinit var readModeContainer: LinearLayout

    private lateinit var tvSectionConditions: View
    private lateinit var conditionsCardContainer: View

    private lateinit var tagScreenSource: TextView
    private lateinit var cfgScrBoth: TextView
    private lateinit var cfgScrOff: TextView
    private lateinit var cfgScrOn: TextView

    private lateinit var tagSilentSource: TextView
    private lateinit var cfgSilentRespect: TextView
    private lateinit var cfgSilentAlways: TextView

    private lateinit var tagDndSource: TextView
    private lateinit var cfgDndRespect: TextView
    private lateinit var cfgDndAlways: TextView

    private lateinit var tagHpSource: TextView
    private lateinit var cfgHpAny: TextView
    private lateinit var cfgHpOnly: TextView

    private lateinit var tagQuietSource: TextView
    private lateinit var cfgQuietRespect: TextView
    private lateinit var cfgQuietAlways: TextView

    private lateinit var tvCfgDelayValue: TextView
    private lateinit var sbCfgDelay: SeekBar

    private data class ModeOptionSpec(
        val mode: ImportantReadMode,
        val title: String,
        val previewBuilder: (String) -> String
    )

    private var modeSpecs: List<ModeOptionSpec> = emptyList()
    private val modeRadioButtons = mutableListOf<RadioButton>()
    private val modePreviewViews = mutableListOf<TextView>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_app_config)

        targetPackage = intent.getStringExtra(EXTRA_PACKAGE).orEmpty()
        rawAppName = intent.getStringExtra(EXTRA_RAW_NAME).orEmpty()
        if (targetPackage.isEmpty()) {
            finish()
            return
        }

        settings = AppSettings(this)
        speaker = VoiceSpeaker.getInstance(this)
        isBankApp = BankNotificationParser.isKnownBankPackage(targetPackage)

        applyEdgeToEdge()
        loadInitialState()
        bindHeader()
        bindBasicSection()
        bindAutoDismissSection()
        bindReadModesSection()
        bindConditionsSection()
        bindBottomBar()
        renderAll()
    }

    private fun applyEdgeToEdge() {
        val root = findViewById<View>(R.id.configRoot)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    private fun loadInitialState() {
        val explicitPrio = settings.getExplicitPriority(targetPackage)
        priorityChanged = explicitPrio != null
        currentPriority = explicitPrio ?: settings.defaultUnlistedPriority

        val savedModeOverride = settings.getAppReadModeOverride(targetPackage)
        readModeOverridden = savedModeOverride != null
        displayedReadMode = savedModeOverride ?: resolveGlobalDefaultReadMode()

        val cond = settings.getAppConditionOverrides(targetPackage)
        screenOverride = cond.screenCondition
        silentOverride = cond.respectSilent
        dndOverride = cond.respectDnd
        hpOverride = cond.onlyHeadphones
        quietOverride = cond.respectQuietHours
        delayOverride = cond.delayMsOverride

        autoDismissSecOverride = settings.getAppAutoDismissSecondsOverride(targetPackage)
        autoDismissOnlyUnlockedOverride = settings.getAppAutoDismissOnlyUnlockedOverride(targetPackage)
    }

    private fun resolveGlobalDefaultReadMode(): ImportantReadMode {
        return if (isBankApp) {
            when (settings.bankReadStyle) {
                BankReadStyle.AMOUNT_ONLY -> ImportantReadMode.BANK_AMOUNT_ONLY
                BankReadStyle.AMOUNT_WITH_APP -> ImportantReadMode.BANK_AMOUNT_WITH_APP
                BankReadStyle.AMOUNT_AND_NOTE -> ImportantReadMode.BANK_SMART
                BankReadStyle.FULL_BODY -> ImportantReadMode.TITLE_AND_BODY
            }
        } else {
            when (settings.importantReadMode) {
                ImportantReadMode.TITLE_ONLY -> ImportantReadMode.TITLE_ONLY
                ImportantReadMode.TITLE_AND_BODY -> ImportantReadMode.TITLE_AND_BODY
                else -> ImportantReadMode.SENDER_MESSAGE
            }
        }
    }

    private fun bindHeader() {
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<TextView>(R.id.tvConfigTitle).text = rawAppName.ifEmpty { targetPackage }

        val ivIcon = findViewById<ImageView>(R.id.ivConfigIcon)
        runCatching { packageManager.getApplicationIcon(targetPackage) }
            .onSuccess { ivIcon.setImageDrawable(it) }

        findViewById<View>(R.id.btnConfigReset).setOnClickListener {
            etAlias.setText("")
            readModeOverridden = false
            displayedReadMode = resolveGlobalDefaultReadMode()
            screenOverride = null
            silentOverride = TriStateOverride.INHERIT
            dndOverride = TriStateOverride.INHERIT
            hpOverride = TriStateOverride.INHERIT
            quietOverride = TriStateOverride.INHERIT
            delayOverride = null
            autoDismissSecOverride = null
            autoDismissOnlyUnlockedOverride = TriStateOverride.INHERIT
            renderAll()
        }
    }

    private fun bindBasicSection() {
        aliasSectionContainer = findViewById(R.id.aliasSectionContainer)
        tagPrioritySource = findViewById(R.id.tagPrioritySource)
        cfgPrioMuted = findViewById(R.id.cfgPrioMuted)
        cfgPrioNormal = findViewById(R.id.cfgPrioNormal)
        cfgPrioImportant = findViewById(R.id.cfgPrioImportant)
        etAlias = findViewById(R.id.etConfigAlias)
        tvNormalPreview = findViewById(R.id.tvNormalPreview)

        cfgPrioMuted.setOnClickListener {
            priorityChanged = true
            currentPriority = AppPriority.MUTED
            renderAll()
        }
        cfgPrioNormal.setOnClickListener {
            priorityChanged = true
            currentPriority = AppPriority.NORMAL
            renderAll()
        }
        cfgPrioImportant.setOnClickListener {
            priorityChanged = true
            currentPriority = AppPriority.IMPORTANT
            renderAll()
        }

        etAlias.hint = NotificationFormatter.cleanAppName(rawAppName)
        etAlias.setText(settings.getCustomAlias(targetPackage).orEmpty())
        etAlias.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                renderPreviews()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        findViewById<View>(R.id.btnTestNormalMode).setOnClickListener {
            if (!isAliasSectionEnabled()) return@setOnClickListener
            speakSample("Thông báo từ ${currentSpokenName()}")
        }
    }

    private fun bindAutoDismissSection() {
        rowCfgAutoDismiss = findViewById(R.id.rowCfgAutoDismiss)
        tagAutoDismissSource = findViewById(R.id.tagAutoDismissSource)
        tvCfgAutoDismissValue = findViewById(R.id.tvCfgAutoDismissValue)
        cfgAutoDismissScreenRow = findViewById(R.id.cfgAutoDismissScreenRow)
        tagAutoDismissScreenSource = findViewById(R.id.tagAutoDismissScreenSource)
        cfgAutoDismissUnlockedOnly = findViewById(R.id.cfgAutoDismissUnlockedOnly)
        cfgAutoDismissAlways = findViewById(R.id.cfgAutoDismissAlways)

        rowCfgAutoDismiss.setOnClickListener { showAppAutoDismissDialog() }

        cfgAutoDismissUnlockedOnly.setOnClickListener {
            val effSec = AutoDismissEvaluator.resolveEffectiveSeconds(settings.autoDismissSeconds, autoDismissSecOverride)
            if (effSec <= 0) return@setOnClickListener
            autoDismissOnlyUnlockedOverride = if (settings.autoDismissOnlyUnlocked) {
                TriStateOverride.INHERIT
            } else {
                TriStateOverride.FORCE_ON
            }
            renderAutoDismiss()
        }

        cfgAutoDismissAlways.setOnClickListener {
            val effSec = AutoDismissEvaluator.resolveEffectiveSeconds(settings.autoDismissSeconds, autoDismissSecOverride)
            if (effSec <= 0) return@setOnClickListener
            autoDismissOnlyUnlockedOverride = if (!settings.autoDismissOnlyUnlocked) {
                TriStateOverride.INHERIT
            } else {
                TriStateOverride.FORCE_OFF
            }
            renderAutoDismiss()
        }
    }

    private fun showAppAutoDismissDialog() {
        val globalLabel = AutoDismissEvaluator.formatSecondsLabel(settings.autoDismissSeconds)
        val presetsPositive = AutoDismissEvaluator.PRESET_SECONDS.filter { it > 0 }
        val values: List<Int?> = buildList {
            add(null)
            add(0)
            addAll(presetsPositive)
        }
        val labels: Array<String> = values.map { sec ->
            when {
                sec == null -> "Theo cài đặt chung ($globalLabel)"
                sec <= 0 -> "Không gạt (luôn giữ thông báo)"
                else -> "$sec giây"
            }
        }.toTypedArray()

        val currentIdx = values.indexOf(autoDismissSecOverride).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.cfg_auto_dismiss_label))
            .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                autoDismissSecOverride = values[which]
                renderAutoDismiss()
                dialog.dismiss()
            }
            .setNegativeButton("Đóng", null)
            .show()
    }

    private fun bindReadModesSection() {
        readModeHeaderRow = findViewById(R.id.readModeHeaderRow)
        tvSectionReadMode = findViewById(R.id.tvSectionReadMode)
        tagReadModeSource = findViewById(R.id.tagReadModeSource)
        readModeContainer = findViewById(R.id.readModeContainer)

        tvSectionReadMode.text = if (isBankApp) {
            getString(R.string.cfg_section_read_mode_bank)
        } else {
            getString(R.string.cfg_section_read_mode)
        }

        modeSpecs = if (isBankApp) {
            listOf(
                ModeOptionSpec(
                    mode = ImportantReadMode.BANK_AMOUNT_ONLY,
                    title = "Siêu gọn (chỉ đọc số tiền)",
                    previewBuilder = { sampleBankSpeech(it, BankReadStyle.AMOUNT_ONLY) }
                ),
                ModeOptionSpec(
                    mode = ImportantReadMode.BANK_AMOUNT_WITH_APP,
                    title = "Tên ngân hàng + số tiền",
                    previewBuilder = { sampleBankSpeech(it, BankReadStyle.AMOUNT_WITH_APP) }
                ),
                ModeOptionSpec(
                    mode = ImportantReadMode.BANK_SMART,
                    title = "Số tiền + nội dung chuyển khoản (ẩn số dư)",
                    previewBuilder = { sampleBankSpeech(it, BankReadStyle.AMOUNT_AND_NOTE) }
                ),
                ModeOptionSpec(
                    mode = ImportantReadMode.TITLE_AND_BODY,
                    title = "Đọc đầy đủ toàn bộ thông báo",
                    previewBuilder = { sampleBankSpeech(it, BankReadStyle.FULL_BODY) }
                )
            )
        } else {
            listOf(
                ModeOptionSpec(
                    mode = ImportantReadMode.SENDER_MESSAGE,
                    title = "Người gửi / tiêu đề",
                    previewBuilder = { sampleGeneralSpeech(it, ImportantReadMode.SENDER_MESSAGE) }
                ),
                ModeOptionSpec(
                    mode = ImportantReadMode.TITLE_ONLY,
                    title = "Tiêu đề ngắn",
                    previewBuilder = { sampleGeneralSpeech(it, ImportantReadMode.TITLE_ONLY) }
                ),
                ModeOptionSpec(
                    mode = ImportantReadMode.TITLE_AND_BODY,
                    title = "Đọc đầy đủ nội dung (tối đa 450 ký tự)",
                    previewBuilder = { sampleGeneralSpeech(it, ImportantReadMode.TITLE_AND_BODY) }
                ),
                ModeOptionSpec(
                    mode = ImportantReadMode.BANK_AMOUNT_ONLY,
                    title = "Chỉ đọc số tiền (nếu là ví / ngân hàng chưa có trong danh sách)",
                    previewBuilder = { sampleBankSpeech(it, BankReadStyle.AMOUNT_ONLY) }
                )
            )
        }

        readModeContainer.removeAllViews()
        modeRadioButtons.clear()
        modePreviewViews.clear()
        val inflater = LayoutInflater.from(this)

        modeSpecs.forEachIndexed { idx, spec ->
            val row = inflater.inflate(R.layout.item_read_mode_option, readModeContainer, false)
            val rb = row.findViewById<RadioButton>(R.id.rbOption)
            val tvTitle = row.findViewById<TextView>(R.id.tvOptionTitle)
            val tvPreview = row.findViewById<TextView>(R.id.tvOptionPreview)
            val btnTry = row.findViewById<TextView>(R.id.btnOptionTry)
            val divider = row.findViewById<View>(R.id.modeRowDivider)

            tvTitle.text = spec.title
            divider.visibility = if (idx == modeSpecs.lastIndex) View.GONE else View.VISIBLE

            row.findViewById<View>(R.id.modeRowRoot).setOnClickListener {
                if (!isReadModeSectionEnabled()) return@setOnClickListener
                displayedReadMode = spec.mode
                readModeOverridden = spec.mode != resolveGlobalDefaultReadMode()
                renderReadModes()
            }

            btnTry.setOnClickListener {
                if (!isReadModeSectionEnabled()) return@setOnClickListener
                val phrase = spec.previewBuilder(currentSpokenName())
                speakSample(phrase)
            }

            modeRadioButtons.add(rb)
            modePreviewViews.add(tvPreview)
            readModeContainer.addView(row)
        }
    }

    private fun bindConditionsSection() {
        tvSectionConditions = findViewById(R.id.tvSectionConditions)
        conditionsCardContainer = findViewById(R.id.conditionsCardContainer)
        tagScreenSource = findViewById(R.id.tagScreenSource)
        cfgScrBoth = findViewById(R.id.cfgScrBoth)
        cfgScrOff = findViewById(R.id.cfgScrOff)
        cfgScrOn = findViewById(R.id.cfgScrOn)

        tagSilentSource = findViewById(R.id.tagSilentSource)
        cfgSilentRespect = findViewById(R.id.cfgSilentRespect)
        cfgSilentAlways = findViewById(R.id.cfgSilentAlways)

        tagDndSource = findViewById(R.id.tagDndSource)
        cfgDndRespect = findViewById(R.id.cfgDndRespect)
        cfgDndAlways = findViewById(R.id.cfgDndAlways)

        tagHpSource = findViewById(R.id.tagHpSource)
        cfgHpAny = findViewById(R.id.cfgHpAny)
        cfgHpOnly = findViewById(R.id.cfgHpOnly)

        tagQuietSource = findViewById(R.id.tagQuietSource)
        cfgQuietRespect = findViewById(R.id.cfgQuietRespect)
        cfgQuietAlways = findViewById(R.id.cfgQuietAlways)

        tvCfgDelayValue = findViewById(R.id.tvCfgDelayValue)
        sbCfgDelay = findViewById(R.id.sbCfgDelay)

        // Screen 3-way: directly select the actual value; if it matches global, cleanly inherit
        cfgScrBoth.setOnClickListener { setScreenChoice(ScreenCondition.BOTH) }
        cfgScrOff.setOnClickListener { setScreenChoice(ScreenCondition.SCREEN_OFF_ONLY) }
        cfgScrOn.setOnClickListener { setScreenChoice(ScreenCondition.SCREEN_ON_ONLY) }

        // Silent 2-way
        cfgSilentRespect.setOnClickListener {
            silentOverride = if (settings.respectSilentVibrate) TriStateOverride.INHERIT else TriStateOverride.FORCE_ON
            renderConditions()
        }
        cfgSilentAlways.setOnClickListener {
            silentOverride = if (!settings.respectSilentVibrate) TriStateOverride.INHERIT else TriStateOverride.FORCE_OFF
            renderConditions()
        }

        // DND 2-way
        cfgDndRespect.setOnClickListener {
            dndOverride = if (settings.respectDnd) TriStateOverride.INHERIT else TriStateOverride.FORCE_ON
            renderConditions()
        }
        cfgDndAlways.setOnClickListener {
            dndOverride = if (!settings.respectDnd) TriStateOverride.INHERIT else TriStateOverride.FORCE_OFF
            renderConditions()
        }

        // Headphones 2-way
        cfgHpAny.setOnClickListener {
            hpOverride = if (!settings.onlyWhenHeadphonesConnected) TriStateOverride.INHERIT else TriStateOverride.FORCE_OFF
            renderConditions()
        }
        cfgHpOnly.setOnClickListener {
            hpOverride = if (settings.onlyWhenHeadphonesConnected) TriStateOverride.INHERIT else TriStateOverride.FORCE_ON
            renderConditions()
        }

        // Quiet hours 2-way
        cfgQuietRespect.setOnClickListener {
            quietOverride = if (settings.quietHoursEnabled) TriStateOverride.INHERIT else TriStateOverride.FORCE_ON
            renderConditions()
        }
        cfgQuietAlways.setOnClickListener {
            quietOverride = if (!settings.quietHoursEnabled) TriStateOverride.INHERIT else TriStateOverride.FORCE_OFF
            renderConditions()
        }

        // Delay seekbar
        sbCfgDelay.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val ms = progress * 200L
                delayOverride = if (ms == settings.delayAfterTingMs) null else ms
                renderDelay()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
    }

    private fun setScreenChoice(choice: ScreenCondition) {
        screenOverride = if (choice == settings.screenCondition) null else choice
        renderConditions()
    }

    private fun bindBottomBar() {
        findViewById<View>(R.id.btnConfigStopVoice).setOnClickListener {
            speaker.stop()
        }
        findViewById<View>(R.id.btnConfigSave).setOnClickListener {
            saveAndClose()
        }
    }

    private fun saveAndClose() {
        if (priorityChanged) {
            settings.setAppPriority(targetPackage, currentPriority)
        }
        settings.setCustomAlias(targetPackage, etAlias.text.toString())
        settings.setAppReadModeOverride(
            targetPackage,
            if (readModeOverridden) displayedReadMode else null
        )
        settings.setAppConditionOverrides(
            targetPackage,
            AppConditionOverrides(
                screenCondition = screenOverride,
                respectSilent = silentOverride,
                respectDnd = dndOverride,
                onlyHeadphones = hpOverride,
                respectQuietHours = quietOverride,
                delayMsOverride = delayOverride
            )
        )
        settings.setAppAutoDismissSecondsOverride(targetPackage, autoDismissSecOverride)
        settings.setAppAutoDismissOnlyUnlockedOverride(targetPackage, autoDismissOnlyUnlockedOverride)
        NotificationReaderService.syncServiceFromUi(this)
        setResult(RESULT_OK)
        finish()
    }

    private fun renderAll() {
        renderPriority()
        renderAutoDismiss()
        renderPreviews()
        renderReadModes()
        renderConditions()
        renderDelay()
        applySectionEnabledStates()
    }

    private fun renderAutoDismiss() {
        tvCfgAutoDismissValue.text = AutoDismissEvaluator.formatPerAppLabel(
            autoDismissSecOverride,
            settings.autoDismissSeconds
        )
        styleSourceTag(tagAutoDismissSource, overridden = autoDismissSecOverride != null)

        val effSeconds = AutoDismissEvaluator.resolveEffectiveSeconds(
            settings.autoDismissSeconds,
            autoDismissSecOverride
        )
        val screenActive = effSeconds > 0
        setSectionInteractive(cfgAutoDismissScreenRow, screenActive)

        val textPrimary = ContextCompat.getColor(this, R.color.text_primary)
        val textSecondary = ContextCompat.getColor(this, R.color.text_secondary)
        val effOnlyUnlocked = AutoDismissEvaluator.resolveEffectiveOnlyUnlocked(
            settings.autoDismissOnlyUnlocked,
            autoDismissOnlyUnlockedOverride
        )
        styleSeg(cfgAutoDismissUnlockedOnly, effOnlyUnlocked, R.drawable.bg_segment_active, textPrimary, textSecondary)
        styleSeg(cfgAutoDismissAlways, !effOnlyUnlocked, R.drawable.bg_segment_active, textPrimary, textSecondary)

        if (!screenActive) {
            tagAutoDismissScreenSource.text = "Đang tắt"
            tagAutoDismissScreenSource.setTextColor(ContextCompat.getColor(this, R.color.text_muted))
            tagAutoDismissScreenSource.setTypeface(null, Typeface.NORMAL)
        } else {
            styleSourceTag(
                tagAutoDismissScreenSource,
                overridden = autoDismissOnlyUnlockedOverride != TriStateOverride.INHERIT
            )
        }
    }

    private fun isAliasSectionEnabled(): Boolean = currentPriority != AppPriority.MUTED

    private fun isReadModeSectionEnabled(): Boolean = currentPriority == AppPriority.IMPORTANT

    private fun isConditionsSectionEnabled(): Boolean = currentPriority != AppPriority.MUTED

    private fun applySectionEnabledStates() {
        val aliasEnabled = isAliasSectionEnabled()
        val readModeEnabled = isReadModeSectionEnabled()
        val conditionsEnabled = isConditionsSectionEnabled()

        if (!aliasEnabled) {
            etAlias.clearFocus()
            speaker.stop()
        }

        setSectionInteractive(aliasSectionContainer, aliasEnabled)
        readModeHeaderRow.alpha = if (readModeEnabled) 1.0f else 0.42f
        setSectionInteractive(readModeContainer, readModeEnabled)
        tvSectionConditions.alpha = if (conditionsEnabled) 1.0f else 0.42f
        setSectionInteractive(conditionsCardContainer, conditionsEnabled)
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

    private fun renderPriority() {
        val textPrimary = ContextCompat.getColor(this, R.color.text_primary)
        val textSecondary = ContextCompat.getColor(this, R.color.text_secondary)
        val importantOn = ContextCompat.getColor(this, R.color.accent_important_on)

        styleSeg(cfgPrioMuted, currentPriority == AppPriority.MUTED, R.drawable.bg_segment_active, textPrimary, textSecondary)
        styleSeg(cfgPrioNormal, currentPriority == AppPriority.NORMAL, R.drawable.bg_segment_active, textPrimary, textSecondary)
        styleSeg(cfgPrioImportant, currentPriority == AppPriority.IMPORTANT, R.drawable.bg_segment_important, importantOn, textSecondary)

        styleSourceTag(tagPrioritySource, overridden = priorityChanged, inheritLabel = "Theo mặc định")
    }

    private fun renderPreviews() {
        val name = currentSpokenName()
        tvNormalPreview.text = "Mức Thường đọc: \"Thông báo từ $name\""
        modeSpecs.forEachIndexed { idx, spec ->
            modePreviewViews[idx].text = "\"${spec.previewBuilder(name)}\""
        }
    }

    private fun renderReadModes() {
        modeSpecs.forEachIndexed { idx, spec ->
            modeRadioButtons[idx].isChecked = (spec.mode == displayedReadMode)
        }
        when {
            currentPriority == AppPriority.MUTED -> {
                tagReadModeSource.text = "Đang tắt"
                tagReadModeSource.setTextColor(ContextCompat.getColor(this, R.color.text_muted))
                tagReadModeSource.setTypeface(null, Typeface.NORMAL)
            }
            !isReadModeSectionEnabled() -> {
                tagReadModeSource.text = "Chỉ dùng ở Q.Trọng"
                tagReadModeSource.setTextColor(ContextCompat.getColor(this, R.color.text_muted))
                tagReadModeSource.setTypeface(null, Typeface.NORMAL)
            }
            else -> {
                val inheritLabel = if (isBankApp) "Theo mục Ngân hàng" else "Theo cài đặt chung"
                styleSourceTag(tagReadModeSource, overridden = readModeOverridden, inheritLabel = inheritLabel)
            }
        }
    }

    private fun renderConditions() {
        val textPrimary = ContextCompat.getColor(this, R.color.text_primary)
        val textSecondary = ContextCompat.getColor(this, R.color.text_secondary)

        val effScreen = screenOverride ?: settings.screenCondition
        styleSeg(cfgScrBoth, effScreen == ScreenCondition.BOTH, R.drawable.bg_segment_active, textPrimary, textSecondary)
        styleSeg(cfgScrOff, effScreen == ScreenCondition.SCREEN_OFF_ONLY, R.drawable.bg_segment_active, textPrimary, textSecondary)
        styleSeg(cfgScrOn, effScreen == ScreenCondition.SCREEN_ON_ONLY, R.drawable.bg_segment_active, textPrimary, textSecondary)
        styleSourceTag(tagScreenSource, overridden = screenOverride != null)

        val effSilent = silentOverride.resolve(settings.respectSilentVibrate)
        styleSeg(cfgSilentRespect, effSilent, R.drawable.bg_segment_active, textPrimary, textSecondary)
        styleSeg(cfgSilentAlways, !effSilent, R.drawable.bg_segment_active, textPrimary, textSecondary)
        styleSourceTag(tagSilentSource, overridden = silentOverride != TriStateOverride.INHERIT)

        val effDnd = dndOverride.resolve(settings.respectDnd)
        styleSeg(cfgDndRespect, effDnd, R.drawable.bg_segment_active, textPrimary, textSecondary)
        styleSeg(cfgDndAlways, !effDnd, R.drawable.bg_segment_active, textPrimary, textSecondary)
        styleSourceTag(tagDndSource, overridden = dndOverride != TriStateOverride.INHERIT)

        val effHp = hpOverride.resolve(settings.onlyWhenHeadphonesConnected)
        styleSeg(cfgHpAny, !effHp, R.drawable.bg_segment_active, textPrimary, textSecondary)
        styleSeg(cfgHpOnly, effHp, R.drawable.bg_segment_active, textPrimary, textSecondary)
        styleSourceTag(tagHpSource, overridden = hpOverride != TriStateOverride.INHERIT)

        val effQuiet = quietOverride.resolve(settings.quietHoursEnabled)
        styleSeg(cfgQuietRespect, effQuiet, R.drawable.bg_segment_active, textPrimary, textSecondary)
        styleSeg(cfgQuietAlways, !effQuiet, R.drawable.bg_segment_active, textPrimary, textSecondary)
        styleSourceTag(tagQuietSource, overridden = quietOverride != TriStateOverride.INHERIT)
    }

    private fun renderDelay() {
        val effDelay = delayOverride ?: settings.delayAfterTingMs
        sbCfgDelay.progress = (effDelay / 200L).toInt().coerceIn(0, 15)
        val sec = String.format(Locale.US, "%.1f giây", effDelay / 1000.0)
        val tag = if (delayOverride != null) "Riêng" else "Theo chung"
        tvCfgDelayValue.text = "$sec · $tag"
    }

    private fun styleSourceTag(view: TextView, overridden: Boolean, inheritLabel: String = "Theo chung") {
        if (overridden) {
            view.text = "Riêng"
            view.setTextColor(ContextCompat.getColor(this, R.color.accent_important))
            view.setTypeface(null, Typeface.BOLD)
        } else {
            view.text = inheritLabel
            view.setTextColor(ContextCompat.getColor(this, R.color.text_muted))
            view.setTypeface(null, Typeface.NORMAL)
        }
    }

    private fun styleSeg(
        view: TextView,
        active: Boolean,
        bgRes: Int,
        activeColor: Int,
        inactiveColor: Int
    ) {
        if (active) {
            view.setBackgroundResource(bgRes)
            view.setTextColor(activeColor)
            view.setTypeface(null, Typeface.BOLD)
        } else {
            view.background = null
            view.setTextColor(inactiveColor)
            view.setTypeface(null, Typeface.NORMAL)
        }
    }

    private fun currentSpokenName(): String {
        val typed = etAlias.text?.toString()?.trim().orEmpty()
        return NotificationFormatter.resolveSpokenAppName(rawAppName, typed.ifEmpty { null })
    }

    private fun sampleBankSpeech(appName: String, style: BankReadStyle): String {
        return NotificationFormatter.formatSpeech(
            payload = NotificationPayload(
                packageName = targetPackage,
                rawAppName = appName,
                customAlias = appName,
                title = "Biến động số dư",
                text = "TK 007100123456 +10,000 VND lúc 20:30. SD: 15,000,000 VND. ND: Nguyễn Văn A chuyển khoản",
                category = null
            ),
            priority = AppPriority.IMPORTANT,
            importantReadMode = ImportantReadMode.SENDER_MESSAGE,
            bankConfig = BankSpeechConfig(enabled = true, style = style)
        ) ?: "Bạn đã nhận 10.000 đồng"
    }

    private fun sampleGeneralSpeech(appName: String, mode: ImportantReadMode): String {
        val isChat = targetPackage in NotificationFormatter.MESSAGING_PACKAGES
        val sampleTitle = if (isChat) "Nguyễn Văn A" else "Thông báo mới"
        val sampleText = if (isChat) "Chiều nay anh rảnh không?" else "Đơn hàng của bạn đang được giao đến"
        return NotificationFormatter.formatSpeech(
            payload = NotificationPayload(
                packageName = targetPackage,
                rawAppName = appName,
                customAlias = appName,
                title = sampleTitle,
                text = sampleText,
                category = if (isChat) "msg" else null,
                hasMessagingStyle = isChat
            ),
            priority = AppPriority.IMPORTANT,
            importantReadMode = mode,
            perAppReadOverride = mode,
            bankConfig = BankSpeechConfig(enabled = false)
        ) ?: "Thông báo từ $appName"
    }

    private fun speakSample(text: String) {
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

    companion object {
        private const val EXTRA_PACKAGE = "extra_package"
        private const val EXTRA_RAW_NAME = "extra_raw_name"

        fun createIntent(context: Context, packageName: String, rawAppName: String): Intent {
            return Intent(context, AppConfigActivity::class.java).apply {
                putExtra(EXTRA_PACKAGE, packageName)
                putExtra(EXTRA_RAW_NAME, rawAppName)
            }
        }
    }
}
