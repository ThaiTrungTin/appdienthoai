package com.thaitrungtin.docthongbao.ui

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.media.AudioManager
import android.media.MediaRouter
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
import com.thaitrungtin.docthongbao.core.WidgetColorPalette
import com.thaitrungtin.docthongbao.data.WidgetPrefs
import com.thaitrungtin.docthongbao.widget.HomeInfoWidgetProvider
import java.util.Calendar

/**
 * Floating audio output switcher launched when tapping the Headset tile on the Widget
 * or the output badge inside MediaPopupActivity.
 * Allows switching between connected Headset and Phone Speaker (via MediaRouter),
 * adjusting live Media volume, or jumping straight into Bluetooth / System Sound settings.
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
    private lateinit var mediaRouter: MediaRouter
    private val uiHandler = Handler(Looper.getMainLooper())
    private var themeIsDark = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_audio_output_popup)

        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        mediaRouter = getSystemService(Context.MEDIA_ROUTER_SERVICE) as MediaRouter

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
            openSystemVolumeOrSoundPanel()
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
    }

    override fun onResume() {
        super.onResume()
        applyConfiguredTheme()
        refreshOutputState()
    }

    private fun applyConfiguredTheme() {
        val prefs = WidgetPrefs(this)
        val theme = HomeInfoWidgetProvider.resolveTheme(this, prefs.themeStyle, Calendar.getInstance())
        themeIsDark = theme.isDark

        cardView.setBackgroundResource(theme.rootBgRes)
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

        val selectedRoute = runCatching {
            mediaRouter.getSelectedRoute(MediaRouter.ROUTE_TYPE_LIVE_AUDIO)
        }.getOrNull()
        val isBtRouteActive = selectedRoute != null && selectedRoute != mediaRouter.defaultRoute
        val headsetIsActive = hs.connected && (hs.isWired || isBtRouteActive || findBluetoothRoute() == null)

        ivHeadsetIcon.setImageResource(if (hs.connected) R.drawable.ic_w_headset else R.drawable.ic_w_headset_off)
        ivHeadsetIcon.setColorFilter(hsColor)
        ivSpeakerIcon.setColorFilter(speakerColor)

        if (hs.connected) {
            tvHeadsetName.text = hs.name
            tvHeadsetSub.text = hs.formatCompactBattery()
            tvHeadsetState.text = if (headsetIsActive) "Đang phát ✓" else "Chọn"
            tvHeadsetState.setTextColor(if (headsetIsActive) activeColor else hsColor)
        } else {
            tvHeadsetName.text = "Tai nghe Bluetooth / dây"
            tvHeadsetSub.text = "Chưa kết nối · Chạm để mở Bluetooth"
            tvHeadsetState.text = ""
        }

        val speakerIsActive = !headsetIsActive
        tvSpeakerState.text = if (speakerIsActive) "Đang phát ✓" else "Chọn"
        tvSpeakerState.setTextColor(if (speakerIsActive) activeColor else speakerColor)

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
        val btRoute = findBluetoothRoute()
        if (btRoute != null) {
            runCatching { mediaRouter.selectRoute(MediaRouter.ROUTE_TYPE_LIVE_AUDIO, btRoute) }
            Toast.makeText(this, "Đang chuyển âm thanh sang ${hs.name}", Toast.LENGTH_SHORT).show()
            uiHandler.postDelayed({
                if (!isDestroyed) refreshOutputState()
            }, 250L)
        } else {
            Toast.makeText(this, "Đang phát qua ${hs.name}", Toast.LENGTH_SHORT).show()
            refreshOutputState()
        }
    }

    private fun onSelectSpeakerOutput() {
        val hs = DeviceStatusReader.readHeadsetStatus(this)
        if (!hs.connected) {
            Toast.makeText(this, "Đang phát qua loa điện thoại", Toast.LENGTH_SHORT).show()
            return
        }
        val switchedViaRouter = runCatching {
            mediaRouter.selectRoute(MediaRouter.ROUTE_TYPE_LIVE_AUDIO, mediaRouter.defaultRoute)
            true
        }.getOrDefault(false)

        uiHandler.postDelayed({
            if (isDestroyed) return@postDelayed
            val nowSelected = runCatching {
                mediaRouter.getSelectedRoute(MediaRouter.ROUTE_TYPE_LIVE_AUDIO)
            }.getOrNull()
            if (switchedViaRouter && nowSelected == mediaRouter.defaultRoute) {
                Toast.makeText(this, "Đã chuyển sang loa điện thoại", Toast.LENGTH_SHORT).show()
                refreshOutputState()
            } else {
                // HyperOS/Android 14+ restricts third-party A2DP rerouting -> open native System Sound/Output panel
                Toast.makeText(this, "Chọn đầu ra Loa trong bảng hệ thống", Toast.LENGTH_SHORT).show()
                openSystemVolumeOrSoundPanel()
                finishWithoutAnim()
            }
        }, 280L)
    }

    private fun findBluetoothRoute(): MediaRouter.RouteInfo? {
        val count = runCatching { mediaRouter.routeCount }.getOrDefault(0)
        for (i in 0 until count) {
            val route = runCatching { mediaRouter.getRouteAt(i) }.getOrNull() ?: continue
            if (route == mediaRouter.defaultRoute) continue
            if ((route.supportedTypes and MediaRouter.ROUTE_TYPE_LIVE_AUDIO) != 0) {
                return route
            }
        }
        return null
    }

    private fun openSystemVolumeOrSoundPanel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val panel = Intent(Settings.Panel.ACTION_VOLUME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val launched = runCatching {
                startActivity(panel)
                true
            }.getOrDefault(false)
            if (launched) return
        }
        runCatching {
            startActivity(Intent(Settings.ACTION_SOUND_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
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
}
