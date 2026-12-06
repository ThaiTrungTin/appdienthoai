package com.thaitrungtin.docthongbao.ui

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.thaitrungtin.docthongbao.R
import com.thaitrungtin.docthongbao.core.MediaSessionBridge
import com.thaitrungtin.docthongbao.core.RamBoostHelper
import com.thaitrungtin.docthongbao.data.WidgetPrefs
import com.thaitrungtin.docthongbao.widget.HomeInfoWidgetProvider
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Translucent floating Widget popup launched directly from Xiaomi's native HyperIsland card
 * ("Mở Widget" / tap on native island) so the user can view & interact with their full live
 * Home Widget over any app without needing an accessibility overlay!
 */
class FloatingWidgetPopupActivity : AppCompatActivity() {

    private lateinit var cardView: View
    private lateinit var widgetView: View

    private val uiHandler = Handler(Looper.getMainLooper())
    private val bgExecutor = Executors.newSingleThreadExecutor()

    private val liveTicker = object : Runnable {
        override fun run() {
            if (isDestroyed || isFinishing) return
            renderWidget()
            uiHandler.postDelayed(this, 2_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_floating_widget_popup)

        val scrim = findViewById<View>(R.id.floatingWidgetScrim)
        cardView = findViewById(R.id.floatingWidgetCard)
        widgetView = findViewById(R.id.floatingWidgetInclude)

        ViewCompat.setOnApplyWindowInsetsListener(scrim) { v, insets ->
            val topInset = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            v.setPadding(0, topInset, 0, 0)
            insets
        }
        scrim.setOnClickListener { finishWithoutAnim() }

        wireWidgetClicks()
        renderWidget()
    }

    override fun onResume() {
        super.onResume()
        renderWidget()
        uiHandler.removeCallbacks(liveTicker)
        uiHandler.postDelayed(liveTicker, 2_000L)
    }

    override fun onPause() {
        uiHandler.removeCallbacks(liveTicker)
        super.onPause()
    }

    override fun onDestroy() {
        uiHandler.removeCallbacks(liveTicker)
        bgExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun renderWidget() {
        val prefs = WidgetPrefs(this)
        val theme = HomeInfoWidgetProvider.resolveTheme(this, prefs.themeStyle, Calendar.getInstance())
        cardView.setBackgroundResource(theme.expandedCardBgRes)
        HomeInfoWidgetProvider.bindViewPreview(this, widgetView)
        widgetView.background = null
        widgetView.setPadding(0, 0, 0, 0)
    }

    private fun wireWidgetClicks() {
        widgetView.findViewById<View>(R.id.wClockArea)?.setOnClickListener {
            runCatching { startActivity(HomeInfoWidgetProvider.resolveClockAppIntent(this)) }
            finishWithoutAnim()
        }
        widgetView.findViewById<View>(R.id.wDateArea)?.setOnClickListener {
            runCatching { startActivity(HomeInfoWidgetProvider.resolveCalendarAppIntent(this)) }
            finishWithoutAnim()
        }
        widgetView.findViewById<View>(R.id.wWeatherArea)?.setOnClickListener {
            Toast.makeText(this, "Đang làm mới thời tiết…", Toast.LENGTH_SHORT).show()
            HomeInfoWidgetProvider.refreshWeatherInBackground(this, forceNetwork = true) {
                runOnUiThread { if (!isDestroyed) renderWidget() }
            }
        }
        widgetView.findViewById<View>(R.id.wCompassPill)?.setOnClickListener {
            val intent = HomeInfoWidgetProvider.resolveWeatherAppIntent(this)
            if (intent != null) {
                runCatching { startActivity(intent) }
                finishWithoutAnim()
            } else {
                HomeInfoWidgetProvider.refreshWeatherInBackground(this, forceNetwork = true) {
                    runOnUiThread { if (!isDestroyed) renderWidget() }
                }
            }
        }
        widgetView.findViewById<View>(R.id.wMusicPill)?.setOnClickListener {
            runCatching {
                startActivity(
                    Intent(this, MediaPopupActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                )
            }
            finishWithoutAnim()
        }

        val openBat = View.OnClickListener {
            runCatching { startActivity(HomeInfoWidgetProvider.resolveBatterySettingsIntent(this)) }
            finishWithoutAnim()
        }
        val openAudio = View.OnClickListener {
            runCatching {
                startActivity(
                    Intent(this, AudioOutputPopupActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                )
            }
            finishWithoutAnim()
        }
        val openStorage = View.OnClickListener {
            runCatching { startActivity(HomeInfoWidgetProvider.resolveStorageCleanIntent(this)) }
            finishWithoutAnim()
        }
        val boostRam = View.OnClickListener {
            bgExecutor.execute {
                val activeMusic = MediaSessionBridge.activeMediaPackage(this)
                val res = RamBoostHelper.boostNow(this, protectedPackages = setOfNotNull(activeMusic))
                val freed = RamBoostHelper.formatFreedMemory(res.freedBytes)
                val msg = if (freed.isNotEmpty()) {
                    "Đã tăng tốc · Giải phóng $freed RAM"
                } else {
                    String.format(Locale.US, "RAM đã tối ưu · Còn trống %.1f GB", res.availAfterGb)
                }
                runOnUiThread {
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                    HomeInfoWidgetProvider.updateNow(this)
                    if (!isDestroyed) renderWidget()
                }
            }
        }

        listOf(R.id.wHybBatArea, R.id.wRingBatArea, R.id.wBatteryPill).forEach {
            widgetView.findViewById<View>(it)?.setOnClickListener(openBat)
        }
        listOf(R.id.wHybHsArea, R.id.wRingHsArea, R.id.wHeadsetPill).forEach {
            widgetView.findViewById<View>(it)?.setOnClickListener(openAudio)
        }
        listOf(R.id.wHybStoragePill, R.id.wRingStorageArea, R.id.wStoragePill).forEach {
            widgetView.findViewById<View>(it)?.setOnClickListener(openStorage)
        }
        listOf(R.id.wHybRamPill, R.id.wRingRamArea, R.id.wRamPill).forEach {
            widgetView.findViewById<View>(it)?.setOnClickListener(boostRam)
        }
    }

    @Suppress("DEPRECATION")
    private fun finishWithoutAnim() {
        finish()
        overridePendingTransition(0, 0)
    }
}
