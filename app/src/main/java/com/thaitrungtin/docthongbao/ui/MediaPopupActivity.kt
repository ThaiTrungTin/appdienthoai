package com.thaitrungtin.docthongbao.ui

import android.content.res.ColorStateList
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.thaitrungtin.docthongbao.R
import com.thaitrungtin.docthongbao.core.DeviceStatusReader
import com.thaitrungtin.docthongbao.core.MediaPlaybackSnapshot
import com.thaitrungtin.docthongbao.core.MediaSessionBridge
import com.thaitrungtin.docthongbao.core.MediaTimeFormatter
import com.thaitrungtin.docthongbao.data.WidgetPrefs
import com.thaitrungtin.docthongbao.widget.HomeInfoWidgetProvider
import com.thaitrungtin.docthongbao.widget.WidgetGraphicRenderer
import java.util.Calendar

/**
 * Floating translucent media controller card launched when tapping the Music tile on the widget.
 * Matches the user's selected Widget theme (Light / Dark / Translucent / Auto / Time-of-Day)
 * and provides real-time SeekBar scrubbing, -10s / +10s, Prev / Play-Pause / Next, and Bluetooth output jump.
 */
class MediaPopupActivity : AppCompatActivity() {

    private lateinit var cardView: View
    private lateinit var ivArtwork: ImageView
    private lateinit var tvTitle: TextView
    private lateinit var tvArtist: TextView
    private lateinit var btnOutput: View
    private lateinit var ivOutputIcon: ImageView
    private lateinit var btnPrev: ImageView
    private lateinit var btnRew10: ImageView
    private lateinit var btnPlayPause: ImageView
    private lateinit var btnFwd10: ImageView
    private lateinit var btnNext: ImageView
    private lateinit var tvPos: TextView
    private lateinit var tvDur: TextView
    private lateinit var sbProgress: SeekBar

    private val uiHandler = Handler(Looper.getMainLooper())
    private var isUserDragging = false
    private var lastSnapshot: MediaPlaybackSnapshot? = null
    private var themeIsDark = true

    private val sessionListener: () -> Unit = {
        runOnUiThread { refreshMediaUi() }
    }

    private val progressTicker: Runnable = object : Runnable {
        override fun run() {
            updatePositionOnly()
            uiHandler.postDelayed(this, 500L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_media_popup)

        cardView = findViewById(R.id.mediaPopupCard)
        ivArtwork = findViewById(R.id.ivMediaArtwork)
        tvTitle = findViewById(R.id.tvMediaTitle)
        tvArtist = findViewById(R.id.tvMediaArtist)
        btnOutput = findViewById(R.id.btnMediaOutput)
        ivOutputIcon = findViewById(R.id.ivMediaOutputIcon)
        btnPrev = findViewById(R.id.btnMediaPrev)
        btnRew10 = findViewById(R.id.btnMediaRew10)
        btnPlayPause = findViewById(R.id.btnMediaPlayPause)
        btnFwd10 = findViewById(R.id.btnMediaFwd10)
        btnNext = findViewById(R.id.btnMediaNext)
        tvPos = findViewById(R.id.tvMediaPos)
        tvDur = findViewById(R.id.tvMediaDur)
        sbProgress = findViewById(R.id.sbMediaProgress)

        val scrim = findViewById<View>(R.id.mediaPopupScrim)
        ViewCompat.setOnApplyWindowInsetsListener(scrim) { v, insets ->
            val topInset = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            v.setPadding(0, topInset, 0, 0)
            insets
        }

        scrim.setOnClickListener { finishWithoutAnim() }

        findViewById<View>(R.id.mediaHeaderTap).setOnClickListener {
            MediaSessionBridge.openActivePlayerApp(this)
            finishWithoutAnim()
        }

        btnOutput.setOnClickListener {
            runCatching {
                startActivity(
                    android.content.Intent(this, AudioOutputPopupActivity::class.java)
                        .addFlags(
                            android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                                android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
                        )
                )
            }
            finishWithoutAnim()
        }

        btnPrev.setOnClickListener {
            MediaSessionBridge.skipToPrevious(this)
            scheduleQuickSync()
        }
        btnRew10.setOnClickListener {
            MediaSessionBridge.seekBy(this, -10_000L)
            scheduleQuickSync()
        }
        btnPlayPause.setOnClickListener {
            MediaSessionBridge.togglePlayPause(this)
            scheduleQuickSync()
        }
        btnFwd10.setOnClickListener {
            MediaSessionBridge.seekBy(this, 10_000L)
            scheduleQuickSync()
        }
        btnNext.setOnClickListener {
            MediaSessionBridge.skipToNext(this)
            scheduleQuickSync()
        }

        sbProgress.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val dur = lastSnapshot?.durationMs ?: 0L
                    if (dur > 0L) {
                        val previewPos = (dur * progress) / 1000L
                        tvPos.text = MediaTimeFormatter.formatDuration(previewPos)
                    }
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                isUserDragging = true
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                isUserDragging = false
                val dur = lastSnapshot?.durationMs ?: 0L
                val p = seekBar?.progress ?: 0
                if (dur > 0L) {
                    val targetMs = (dur * p) / 1000L
                    MediaSessionBridge.seekTo(this@MediaPopupActivity, targetMs)
                    scheduleQuickSync()
                }
            }
        })

        applyConfiguredWidgetTheme()
    }

    override fun onResume() {
        super.onResume()
        MediaSessionBridge.startObserving(this)
        MediaSessionBridge.addListener(sessionListener)
        applyConfiguredWidgetTheme()
        refreshMediaUi()
        uiHandler.removeCallbacks(progressTicker)
        uiHandler.postDelayed(progressTicker, 500L)
    }

    override fun onPause() {
        uiHandler.removeCallbacks(progressTicker)
        MediaSessionBridge.removeListener(sessionListener)
        super.onPause()
    }

    private fun applyConfiguredWidgetTheme() {
        val prefs = WidgetPrefs(this)
        val theme = HomeInfoWidgetProvider.resolveTheme(this, prefs.themeStyle, Calendar.getInstance())
        themeIsDark = theme.isDark

        cardView.setBackgroundResource(theme.expandedCardBgRes)
        btnOutput.setBackgroundResource(theme.pillBgRes)

        tvTitle.setTextColor(theme.primaryColor)
        tvArtist.setTextColor(theme.secondaryColor)
        tvPos.setTextColor(theme.secondaryColor)
        tvDur.setTextColor(theme.secondaryColor)

        val hsConnected = DeviceStatusReader.readHeadsetStatus(this).connected
        ivOutputIcon.setImageResource(if (hsConnected) R.drawable.ic_w_headset else R.drawable.ic_w_bt_off)
        ivOutputIcon.setColorFilter(if (hsConnected) theme.primaryColor else theme.secondaryColor)

        btnPrev.setColorFilter(theme.primaryColor)
        btnRew10.setColorFilter(theme.primaryColor)
        btnPlayPause.setColorFilter(theme.primaryColor)
        btnFwd10.setColorFilter(theme.primaryColor)
        btnNext.setColorFilter(theme.primaryColor)

        sbProgress.progressTintList = ColorStateList.valueOf(theme.primaryColor)
        sbProgress.thumbTintList = ColorStateList.valueOf(theme.primaryColor)
        sbProgress.progressBackgroundTintList = ColorStateList.valueOf(theme.trackColor)
    }

    private fun refreshMediaUi() {
        val snap = MediaSessionBridge.readSnapshot(this)
        if (snap == null) {
            HomeInfoWidgetProvider.updateNow(this)
            finishWithoutAnim()
            return
        }
        lastSnapshot = snap

        tvTitle.text = snap.title
        tvArtist.text = snap.artist.ifBlank { "Đang phát trên máy" }
        ivArtwork.setImageBitmap(
            WidgetGraphicRenderer.renderRoundedArtworkBitmap(
                source = snap.artwork,
                sizePx = 150,
                cornerRadiusPx = 28f,
                isDark = themeIsDark
            )
        )
        btnPlayPause.setImageResource(if (snap.isPlaying) R.drawable.ic_media_pause else R.drawable.ic_media_play)
        updatePositionOnly()
        HomeInfoWidgetProvider.updateNow(this)
    }

    private fun updatePositionOnly() {
        val snap = lastSnapshot ?: return
        if (isUserDragging) return
        val dur = snap.durationMs
        val pos = snap.currentPositionMs()
        tvPos.text = MediaTimeFormatter.formatDuration(pos)
        if (dur > 0L) {
            tvDur.text = MediaTimeFormatter.formatDuration(dur)
            sbProgress.isEnabled = true
            sbProgress.progress = ((pos * 1000L) / dur).toInt().coerceIn(0, 1000)
        } else {
            tvDur.text = "--:--"
            sbProgress.isEnabled = false
            sbProgress.progress = 0
        }
    }

    private fun scheduleQuickSync() {
        uiHandler.postDelayed({
            if (!isDestroyed) refreshMediaUi()
        }, 220L)
    }

    @Suppress("DEPRECATION")
    private fun finishWithoutAnim() {
        finish()
        overridePendingTransition(0, 0)
    }
}
