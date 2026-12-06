package com.thaitrungtin.docthongbao.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.media.AudioManager
import android.media.MediaRouter2
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.thaitrungtin.docthongbao.R
import com.thaitrungtin.docthongbao.core.DeviceStatusReader
import com.thaitrungtin.docthongbao.core.MediaSessionBridge
import com.thaitrungtin.docthongbao.core.WidgetColorPalette
import com.thaitrungtin.docthongbao.data.WidgetPrefs
import com.thaitrungtin.docthongbao.widget.HomeInfoWidgetProvider
import java.util.Calendar

/**
 * Unified Audio Output Switcher launched identically from BOTH:
 *  - The outer Widget Headset tile (Hybrid / 4-Rings / Bars)
 *  - The Headset button inside the Floating Media Player popup
 *
 * On Android 14+ (API 34+), invokes the official public MediaRouter2.showSystemOutputSwitcher()
 * once this foreground Activity gains window focus — opening the real SystemUI / HyperOS output
 * switcher that switches media routing between Bluetooth headset and Phone Speaker directly!
 *
 * If the ROM suppresses the native switcher or on Android < 14, cleanly fades in our themed
 * fallback Audio Output card with Headset/Speaker status, live Volume SeekBar, System Sound
 * Panel trigger, and 1-tap Bluetooth settings.
 */
class AudioOutputPopupActivity : AppCompatActivity() {

    private lateinit var cardView: View
    private lateinit var tvTitle: TextView
    private lateinit var rowHeadset: View
    private lateinit var ivHeadsetIcon: ImageView
    private lateinit var tvHeadsetName: TextView
    private lateinit var tvHeadsetSub: TextView
    private lateinit var tvHeadsetState: TextView

    private lateinit var rowSpeaker: View
    private lateinit var ivSpeakerIcon: ImageView
    private lateinit var tvSpeakerName: TextView
    private lateinit var tvSpeakerSub: TextView
    private lateinit var tvSpeakerState: TextView

    private lateinit var tvVolLabel: TextView
    private lateinit var sbVolume: SeekBar
    private lateinit var tvVolPct: TextView
    private lateinit var btnSystemSound: TextView
    private lateinit var btnBluetooth: TextView

    private lateinit var audioManager: AudioManager
    private val uiHandler = Handler(Looper.getMainLooper())

    private var themeIsDark = true
    private var attemptedNativeSwitcher = false
    private var nativeDialogObserved = false
    private var fallbackRevealed = false

    private val revealFallbackRunnable = Runnable {
        if (!isDestroyed && !isFinishing && !nativeDialogObserved) {
            revealFallbackCard()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // On Android < 14, check if ROM exports a native output dialog activity first.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            tryLaunchNativeSystemMediaOutput(this)
        ) {
            finishWithoutAnim()
            return
        }

        setContentView(R.layout.activity_audio_output_popup)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        cardView = findViewById(R.id.audioPopupCard)
        tvTitle = findViewById(R.id.tvAudioPopupTitle)
        rowHeadset = findViewById(R.id.rowOutputHeadset)
        ivHeadsetIcon = findViewById(R.id.ivRowHeadsetIcon)
        tvHeadsetName = findViewById(R.id.tvRowHeadsetName)
        tvHeadsetSub = findViewById(R.id.tvRowHeadsetSub)
        tvHeadsetState = findViewById(R.id.tvRowHeadsetState)

        rowSpeaker = findViewById(R.id.rowOutputSpeaker)
        ivSpeakerIcon = findViewById(R.id.ivRowSpeakerIcon)
        tvSpeakerName = findViewById(R.id.tvRowSpeakerName)
        tvSpeakerSub = findViewById(R.id.tvRowSpeakerSub)
        tvSpeakerState = findViewById(R.id.tvRowSpeakerState)

        tvVolLabel = findViewById(R.id.tvAudioVolLabel)
        sbVolume = findViewById(R.id.sbAudioVolume)
        tvVolPct = findViewById(R.id.tvAudioVolPct)
        btnSystemSound = findViewById(R.id.btnSystemSoundPanel)
        btnBluetooth = findViewById(R.id.btnOpenBluetooth)

        val scrim = findViewById<View>(R.id.audioPopupScrim)
        ViewCompat.setOnApplyWindowInsetsListener(scrim) { v, insets ->
            val topInset = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            v.setPadding(0, topInset, 0, 0)
            insets
        }
        scrim.setOnClickListener { finishWithoutAnim() }

        rowHeadset.setOnClickListener { onSelectHeadsetOutput() }
        rowSpeaker.setOnClickListener { onSelectSpeakerOutput() }

        btnSystemSound.setOnClickListener {
            openSystemVolumeHudOrPanel()
            finishWithoutAnim()
        }

        btnBluetooth.setOnClickListener {
            runCatching { startActivity(HomeInfoWidgetProvider.resolveBluetoothSettingsIntent()) }
            finishWithoutAnim()
        }

        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        sbVolume.max = maxVol
        sbVolume.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, progress, 0)
                    updateVolumeLabel(progress, maxVol)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        applyConfiguredTheme()
        refreshOutputState()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // Keep transparent while probing official Android 14+ System Output Switcher so there is zero flicker.
            window.setDimAmount(0f)
            cardView.visibility = View.INVISIBLE
            cardView.alpha = 0f
        } else {
            fallbackRevealed = true
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        if (!::audioManager.isInitialized) return

        if (hasFocus && !attemptedNativeSwitcher) {
            attemptedNativeSwitcher = true
            val shown = tryShowOfficialOutputSwitcher()
            if (shown) {
                // Wait briefly for SystemUI Output Switcher dialog to take window focus;
                // if OEM silently ignores the request, reveal our fallback card seamlessly.
                uiHandler.postDelayed(revealFallbackRunnable, 420L)
            } else if (tryLaunchNativeSystemMediaOutput(this)) {
                finishWithoutAnim()
            } else {
                revealFallbackCard()
            }
        } else if (!hasFocus && attemptedNativeSwitcher && !fallbackRevealed) {
            // System Output Switcher took window focus! Cancel fallback reveal.
            nativeDialogObserved = true
            uiHandler.removeCallbacks(revealFallbackRunnable)
        } else if (hasFocus && nativeDialogObserved) {
            // User finished using the native System Output Switcher and dismissed it.
            HomeInfoWidgetProvider.updateNow(this)
            finishWithoutAnim()
        }
    }

    override fun onResume() {
        super.onResume()
        if (!::audioManager.isInitialized) return
        applyConfiguredTheme()
        refreshOutputState()
    }

    override fun onStop() {
        uiHandler.removeCallbacks(revealFallbackRunnable)
        if (nativeDialogObserved && !isFinishing) {
            finishWithoutAnim()
        }
        super.onStop()
    }

    override fun onDestroy() {
        uiHandler.removeCallbacks(revealFallbackRunnable)
        super.onDestroy()
    }

    private fun tryShowOfficialOutputSwitcher(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return false
        return runCatching {
            MediaRouter2.getInstance(this).showSystemOutputSwitcher()
        }.getOrDefault(false)
    }

    private fun revealFallbackCard() {
        if (fallbackRevealed) return
        fallbackRevealed = true
        window.setDimAmount(0.28f)
        cardView.visibility = View.VISIBLE
        cardView.alpha = 0f
        cardView.animate().alpha(1f).setDuration(140L).start()
    }

    private fun applyConfiguredTheme() {
        val prefs = WidgetPrefs(this)
        val theme = HomeInfoWidgetProvider.resolveTheme(this, prefs.themeStyle, Calendar.getInstance())
        themeIsDark = theme.isDark

        cardView.setBackgroundResource(theme.expandedCardBgRes)
        rowHeadset.setBackgroundResource(theme.pillBgRes)
        rowSpeaker.setBackgroundResource(theme.pillBgRes)
        btnSystemSound.setBackgroundResource(theme.pillBgRes)
        btnBluetooth.setBackgroundResource(theme.pillBgRes)

        tvTitle.setTextColor(theme.primaryColor)
        tvHeadsetName.setTextColor(theme.primaryColor)
        tvHeadsetSub.setTextColor(theme.secondaryColor)
        tvSpeakerName.setTextColor(theme.primaryColor)
        tvSpeakerSub.setTextColor(theme.secondaryColor)
        tvVolLabel.setTextColor(theme.secondaryColor)
        tvVolPct.setTextColor(theme.secondaryColor)
        btnSystemSound.setTextColor(theme.primaryColor)
        btnBluetooth.setTextColor(theme.primaryColor)

        sbVolume.progressTintList = ColorStateList.valueOf(theme.primaryColor)
        sbVolume.thumbTintList = ColorStateList.valueOf(theme.primaryColor)
        sbVolume.progressBackgroundTintList = ColorStateList.valueOf(theme.trackColor)
    }

    private fun refreshOutputState() {
        val hs = DeviceStatusReader.readHeadsetStatus(this)
        val hsColor = WidgetColorPalette.headsetColor(hs.connected, hs.effectivePercent(), themeIsDark)
        val activeColor = if (themeIsDark) WidgetColorPalette.GREEN_DARK else WidgetColorPalette.GREEN_LIGHT
        val speakerColor = if (themeIsDark) WidgetColorPalette.SKY_DARK else WidgetColorPalette.SKY_LIGHT

        ivHeadsetIcon.setImageResource(if (hs.connected) R.drawable.ic_w_headset else R.drawable.ic_w_headset_off)
        ivHeadsetIcon.setColorFilter(hsColor)
        ivSpeakerIcon.setColorFilter(speakerColor)

        if (hs.connected) {
            tvHeadsetName.text = hs.name
            tvHeadsetSub.text = hs.formatCompactBattery()
            tvHeadsetState.text = "Đang kết nối"
            tvHeadsetState.setTextColor(activeColor)
            tvSpeakerSub.text = "Chạm để chuyển đầu ra sang loa ngoài"
            tvSpeakerState.text = "Chuyển"
            tvSpeakerState.setTextColor(speakerColor)
        } else {
            tvHeadsetName.text = "Tai nghe Bluetooth / dây"
            tvHeadsetSub.text = "Chưa kết nối · Chạm để mở Bluetooth"
            tvHeadsetState.text = "Mở"
            tvHeadsetState.setTextColor(hsColor)
            tvSpeakerSub.text = "Âm thanh đang phát qua loa ngoài thiết bị"
            tvSpeakerState.text = "Đang phát ✓"
            tvSpeakerState.setTextColor(activeColor)
        }

        val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        sbVolume.max = maxVol
        sbVolume.progress = curVol
        updateVolumeLabel(curVol, maxVol)
    }

    private fun onSelectHeadsetOutput() {
        val hs = DeviceStatusReader.readHeadsetStatus(this)
        if (!hs.connected) {
            runCatching { startActivity(HomeInfoWidgetProvider.resolveBluetoothSettingsIntent()) }
            finishWithoutAnim()
            return
        }
        if (tryShowOfficialOutputSwitcher()) return
        Toast.makeText(this, "Đang kết nối ${hs.name}", Toast.LENGTH_SHORT).show()
        finishWithoutAnim()
    }

    private fun onSelectSpeakerOutput() {
        val hs = DeviceStatusReader.readHeadsetStatus(this)
        if (!hs.connected) {
            Toast.makeText(this, "Âm thanh đã đang phát qua loa điện thoại", Toast.LENGTH_SHORT).show()
            finishWithoutAnim()
            return
        }
        // Retry native Android 14+ output switcher first; if OEM blocks it, jump straight to Bluetooth settings.
        sendSystemMediaOutputBroadcast(this)
        Toast.makeText(
            this,
            "Chọn thiết bị Bluetooth → tắt Âm thanh phương tiện để phát ra Loa ngoài",
            Toast.LENGTH_LONG
        ).show()
        runCatching { startActivity(HomeInfoWidgetProvider.resolveBluetoothSettingsIntent()) }
        finishWithoutAnim()
    }

    private fun openSystemVolumeHudOrPanel() {
        if (tryShowOfficialOutputSwitcher()) return
        sendSystemMediaOutputBroadcast(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val panel = Intent(Settings.Panel.ACTION_VOLUME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val launched = runCatching {
                startActivity(panel)
                true
            }.getOrDefault(false)
            if (launched) return
        }
        runCatching {
            audioManager.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                AudioManager.ADJUST_SAME,
                AudioManager.FLAG_SHOW_UI
            )
        }
    }

    private fun updateVolumeLabel(cur: Int, max: Int) {
        val pct = ((cur * 100) / max.coerceAtLeast(1)).coerceIn(0, 100)
        tvVolPct.text = "$pct%"
    }

    @Suppress("DEPRECATION")
    private fun finishWithoutAnim() {
        finish()
        overridePendingTransition(0, 0)
    }

    companion object {
        private fun isExportedNoPerm(pm: PackageManager, intent: Intent): Boolean {
            val info = runCatching { pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY) }
                .getOrNull()?.activityInfo ?: return false
            return info.exported && info.permission == null
        }

        fun sendSystemMediaOutputBroadcast(context: Context) {
            val activePkg = MediaSessionBridge.activeMediaPackage(context)
            val b = Intent("com.android.systemui.action.LAUNCH_MEDIA_OUTPUT_DIALOG").apply {
                setPackage("com.android.systemui")
                if (!activePkg.isNullOrBlank()) putExtra("package_name", activePkg)
            }
            runCatching { context.sendBroadcast(b) }
        }

        fun tryLaunchNativeSystemMediaOutput(context: Context): Boolean {
            val pm = context.packageManager
            val activePkg = MediaSessionBridge.activeMediaPackage(context)
            val candidates = listOf(
                Intent("com.android.systemui.action.LAUNCH_MEDIA_OUTPUT_DIALOG").apply {
                    if (!activePkg.isNullOrBlank()) putExtra("package_name", activePkg)
                },
                Intent("miui.intent.action.MEDIA_OUTPUT"),
                Intent("com.xiaomi.miplay.action.SHOW_MEDIA_OUTPUT")
            )
            for (c in candidates) {
                c.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (isExportedNoPerm(pm, c)) {
                    val ok = runCatching {
                        context.startActivity(c)
                        true
                    }.getOrDefault(false)
                    if (ok) return true
                }
            }
            return false
        }
    }
}
