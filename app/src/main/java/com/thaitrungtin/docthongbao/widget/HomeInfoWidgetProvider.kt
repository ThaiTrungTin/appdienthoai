package com.thaitrungtin.docthongbao.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.provider.AlarmClock
import android.view.View
import android.widget.ImageView
import android.widget.RemoteViews
import android.widget.TextClock
import android.widget.TextView
import android.widget.ViewFlipper
import com.thaitrungtin.docthongbao.R
import com.thaitrungtin.docthongbao.core.DeviceStatusReader
import com.thaitrungtin.docthongbao.core.HeadsetStatus
import com.thaitrungtin.docthongbao.core.PhoneBatteryStatus
import com.thaitrungtin.docthongbao.core.SystemMemoryStatus
import com.thaitrungtin.docthongbao.core.TimeOfDaySlot
import com.thaitrungtin.docthongbao.core.VietnameseLunarCalendar
import com.thaitrungtin.docthongbao.core.WeatherClient
import com.thaitrungtin.docthongbao.core.WeatherIconType
import com.thaitrungtin.docthongbao.core.WeatherParser
import com.thaitrungtin.docthongbao.core.WidgetColorPalette
import com.thaitrungtin.docthongbao.data.WeatherSnapshot
import com.thaitrungtin.docthongbao.data.WidgetLayoutStyle
import com.thaitrungtin.docthongbao.data.WidgetPrefs
import com.thaitrungtin.docthongbao.data.WidgetThemeStyle
import com.thaitrungtin.docthongbao.ui.MainActivity
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.Executors

private data class ResolvedWidgetTheme(
    val isDark: Boolean,
    val rootBgRes: Int,
    val pillBgRes: Int,
    val primaryColor: Int,
    val secondaryColor: Int,
    val trackColor: Int
)

class HomeInfoWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        renderAllWidgets(context, appWidgetManager, appWidgetIds)
        refreshWeatherInBackground(context, forceNetwork = false)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val action = intent.action ?: return

        if (action == ACTION_BT_BATTERY_LEVEL_CHANGED) {
            val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
            }
            val level = intent.getIntExtra(EXTRA_BT_BATTERY_LEVEL, -1)
            if (device != null && level in 0..100) {
                WidgetPrefs(context).saveHeadsetBattery(device.address, level)
            }
            updateNow(context)
            return
        }

        when (action) {
            ACTION_REFRESH_WEATHER -> {
                val pending = goAsync()
                bgExecutor.execute {
                    try {
                        WeatherClient.refreshWeatherSync(context)
                        updateNow(context)
                    } finally {
                        pending.finish()
                    }
                }
            }
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                if (!DeviceStatusReader.readHeadsetStatus(context).connected) {
                    WidgetPrefs(context).clearBleDetailedBattery()
                }
                updateNow(context)
            }
            BluetoothDevice.ACTION_ACL_CONNECTED,
            ACTION_BT_METADATA_CHANGED,
            BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED,
            BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED,
            BluetoothAdapter.ACTION_STATE_CHANGED,
            Intent.ACTION_POWER_CONNECTED,
            Intent.ACTION_POWER_DISCONNECTED,
            Intent.ACTION_DATE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_BOOT_COMPLETED -> {
                updateNow(context)
            }
        }
    }

    companion object {
        const val ACTION_REFRESH_WEATHER = "com.thaitrungtin.docthongbao.widget.REFRESH_WEATHER"
        const val ACTION_BT_BATTERY_LEVEL_CHANGED = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
        const val ACTION_BT_METADATA_CHANGED = "android.bluetooth.device.action.METADATA_CHANGED"
        const val EXTRA_BT_BATTERY_LEVEL = "android.bluetooth.device.extra.BATTERY_LEVEL"

        private const val WEATHER_STALE_MS = 15 * 60 * 1000L
        private val bgExecutor = Executors.newSingleThreadExecutor()

        private val KNOWN_CLOCK_PACKAGES = arrayOf(
            "com.android.deskclock",
            "com.miui.clock",
            "com.google.android.deskclock",
            "com.sec.android.app.clockpackage",
            "com.coloros.alarmclock",
            "com.oplus.alarmclock",
            "com.oneplus.deskclock",
            "com.vivo.alarmclock",
            "com.huawei.deskclock"
        )

        private val KNOWN_WEATHER_PACKAGES = arrayOf(
            "com.miui.weather2",
            "com.sec.android.daemonapp",
            "com.coloros.weather2",
            "com.oplus.weather",
            "com.vivo.weather",
            "com.huawei.android.totemweather",
            "com.google.android.apps.weather"
        )

        fun hasActiveWidgets(context: Context): Boolean {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, HomeInfoWidgetProvider::class.java))
            return ids.isNotEmpty()
        }

        fun updateNow(context: Context) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, HomeInfoWidgetProvider::class.java))
            if (ids.isEmpty()) return
            renderAllWidgets(context, mgr, ids)
        }

        fun refreshWeatherInBackground(context: Context, forceNetwork: Boolean, onDone: (() -> Unit)? = null) {
            val appCtx = context.applicationContext
            bgExecutor.execute {
                val prefs = WidgetPrefs(appCtx)
                val cached = prefs.loadWeather()
                val stale = cached == null ||
                    prefs.needsWeatherSchemaUpgrade() ||
                    (System.currentTimeMillis() - cached.updatedAtMs) >= WEATHER_STALE_MS
                if (forceNetwork || stale) {
                    WeatherClient.refreshWeatherSync(appCtx)
                }
                updateNow(appCtx)
                onDone?.invoke()
            }
        }

        fun resolveClockAppIntent(context: Context): Intent {
            val pm = context.packageManager
            for (pkg in KNOWN_CLOCK_PACKAGES) {
                val launch = runCatching { pm.getLaunchIntentForPackage(pkg) }.getOrNull()
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    return launch
                }
            }
            val alarmIntent = Intent(AlarmClock.ACTION_SHOW_ALARMS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val resolvedPkg = runCatching {
                pm.resolveActivity(alarmIntent, 0)?.activityInfo?.packageName
            }.getOrNull()
            if (!resolvedPkg.isNullOrBlank()) {
                val pkgLaunch = runCatching { pm.getLaunchIntentForPackage(resolvedPkg) }.getOrNull()
                if (pkgLaunch != null) {
                    pkgLaunch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    return pkgLaunch
                }
            }
            return alarmIntent
        }

        fun resolveWeatherAppIntent(context: Context): Intent? {
            val pm = context.packageManager
            for (pkg in KNOWN_WEATHER_PACKAGES) {
                val launch = runCatching { pm.getLaunchIntentForPackage(pkg) }.getOrNull()
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    return launch
                }
            }
            return null
        }

        private fun renderAllWidgets(
            context: Context,
            manager: AppWidgetManager,
            widgetIds: IntArray
        ) {
            val views = buildRemoteViews(context)
            for (id in widgetIds) {
                manager.updateAppWidget(id, views)
            }
        }

        private fun resolveTheme(context: Context, style: WidgetThemeStyle, now: Calendar): ResolvedWidgetTheme {
            val sysDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            val (isDark, rootBgRes, pillBgRes) = when (style) {
                WidgetThemeStyle.LIGHT -> Triple(
                    false, R.drawable.bg_widget_light, R.drawable.bg_widget_pill_light
                )
                WidgetThemeStyle.DARK -> Triple(
                    true, R.drawable.bg_widget_dark, R.drawable.bg_widget_pill_dark
                )
                WidgetThemeStyle.TRANSLUCENT -> Triple(
                    false, R.drawable.bg_widget_translucent, R.drawable.bg_widget_pill_tint_light
                )
                WidgetThemeStyle.AUTO -> if (sysDark) {
                    Triple(true, R.drawable.bg_widget_dark, R.drawable.bg_widget_pill_dark)
                } else {
                    Triple(false, R.drawable.bg_widget_light, R.drawable.bg_widget_pill_light)
                }
                WidgetThemeStyle.TIME_OF_DAY -> {
                    when (WidgetColorPalette.timeOfDaySlot(now.get(Calendar.HOUR_OF_DAY))) {
                        TimeOfDaySlot.DAWN -> Triple(
                            false, R.drawable.bg_widget_dawn, R.drawable.bg_widget_pill_tint_light
                        )
                        TimeOfDaySlot.DAY -> Triple(
                            false, R.drawable.bg_widget_day, R.drawable.bg_widget_pill_tint_light
                        )
                        TimeOfDaySlot.DUSK -> Triple(
                            true, R.drawable.bg_widget_dusk, R.drawable.bg_widget_pill_tint_dark
                        )
                        TimeOfDaySlot.NIGHT -> Triple(
                            true, R.drawable.bg_widget_night, R.drawable.bg_widget_pill_tint_dark
                        )
                    }
                }
            }
            val primary = if (isDark) Color.parseColor("#F3F4F6") else Color.parseColor("#111827")
            val secondary = if (isDark) Color.parseColor("#CBD5E1") else Color.parseColor("#4B5563")
            val track = WidgetColorPalette.trackColor(isDark)
            return ResolvedWidgetTheme(isDark, rootBgRes, pillBgRes, primary, secondary, track)
        }

        private fun buildRemoteViews(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_home_info)
            val prefs = WidgetPrefs(context)
            val today = Calendar.getInstance()
            val theme = resolveTheme(context, prefs.themeStyle, today)
            val layoutStyle = prefs.layoutStyle

            views.setInt(R.id.wRoot, "setBackgroundResource", theme.rootBgRes)
            views.setInt(R.id.wCompassPill, "setBackgroundResource", theme.pillBgRes)

            views.setTextColor(R.id.wClockTime, theme.primaryColor)
            views.setTextColor(R.id.wSolarDate, theme.primaryColor)
            views.setTextColor(R.id.wLunarDate, theme.secondaryColor)
            views.setTextColor(R.id.wCurTemp, theme.primaryColor)
            views.setTextColor(R.id.wWeatherDesc, theme.primaryColor)
            views.setTextColor(R.id.wTempMinMax, theme.secondaryColor)
            views.setTextColor(R.id.wHumidity, theme.secondaryColor)
            views.setTextColor(R.id.wLocation, theme.primaryColor)
            views.setTextColor(R.id.wCompassDir, theme.secondaryColor)

            // 1. Today Solar + Lunar Date
            val todayDay = today.get(Calendar.DAY_OF_MONTH)
            val todayMonth = today.get(Calendar.MONTH) + 1
            val todayYear = today.get(Calendar.YEAR)
            val todayLunar = VietnameseLunarCalendar.solarToLunar(todayDay, todayMonth, todayYear)
            views.setTextViewText(
                R.id.wSolarDate,
                String.format(
                    Locale.US,
                    "%s · %02d/%02d",
                    vietnameseFullWeekday(today.get(Calendar.DAY_OF_WEEK)),
                    todayDay,
                    todayMonth
                )
            )
            views.setTextViewText(R.id.wLunarDate, "Âm lịch: ${todayLunar.formatShort()}")

            // 2. Animated Day/Night Weather + Humidity + Wind Compass
            bindWeatherRemoteViews(views, prefs.loadWeather(), today, theme.isDark)

            // 3. Bottom Metrics (render ONLY the active layout style -> minimal memory & instant speed)
            val bat = DeviceStatusReader.readPhoneBattery(context)
            val hs = DeviceStatusReader.readHeadsetStatus(context)
            val mem = DeviceStatusReader.readSystemMemory(context)

            views.setViewVisibility(R.id.wSectionHybrid, if (layoutStyle == WidgetLayoutStyle.HYBRID) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.wSectionRings, if (layoutStyle == WidgetLayoutStyle.RINGS) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.wSectionBars, if (layoutStyle == WidgetLayoutStyle.BARS) View.VISIBLE else View.GONE)

            when (layoutStyle) {
                WidgetLayoutStyle.HYBRID -> bindHybridRemoteViews(views, theme, bat, hs, mem)
                WidgetLayoutStyle.RINGS -> bindRingsRemoteViews(views, theme, bat, hs, mem)
                WidgetLayoutStyle.BARS -> bindBarsRemoteViews(views, theme, bat, hs, mem)
            }

            // 4. Tap actions
            val clockPi = PendingIntent.getActivity(
                context,
                3003,
                resolveClockAppIntent(context),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.wClockArea, clockPi)

            val openWidgetTabIntent = Intent(context, MainActivity::class.java).apply {
                putExtra(MainActivity.EXTRA_OPEN_TAB, "widget")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openPi = PendingIntent.getActivity(
                context,
                3001,
                openWidgetTabIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.wDateArea, openPi)
            views.setOnClickPendingIntent(R.id.wSectionHybrid, openPi)
            views.setOnClickPendingIntent(R.id.wSectionRings, openPi)
            views.setOnClickPendingIntent(R.id.wSectionBars, openPi)

            val refreshIntent = Intent(context, HomeInfoWidgetProvider::class.java).apply {
                action = ACTION_REFRESH_WEATHER
            }
            val refreshPi = PendingIntent.getBroadcast(
                context,
                3002,
                refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.wWeatherArea, refreshPi)

            val weatherAppIntent = resolveWeatherAppIntent(context)
            if (weatherAppIntent != null) {
                val weatherAppPi = PendingIntent.getActivity(
                    context,
                    3004,
                    weatherAppIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.wCompassPill, weatherAppPi)
            } else {
                views.setOnClickPendingIntent(R.id.wCompassPill, refreshPi)
            }

            return views
        }

        private fun bindHybridRemoteViews(
            views: RemoteViews,
            theme: ResolvedWidgetTheme,
            bat: PhoneBatteryStatus,
            hs: HeadsetStatus,
            mem: SystemMemoryStatus
        ) {
            views.setInt(R.id.wHybridLeftCard, "setBackgroundResource", theme.pillBgRes)
            views.setInt(R.id.wHybRamPill, "setBackgroundResource", theme.pillBgRes)
            views.setInt(R.id.wHybStoragePill, "setBackgroundResource", theme.pillBgRes)

            val batColor = WidgetColorPalette.batteryColor(bat.percent, theme.isDark)
            val tempColor = WidgetColorPalette.temperatureColor(bat.tempCelsius, theme.isDark)
            views.setImageViewBitmap(
                R.id.wHybBatRing,
                WidgetGraphicRenderer.renderCircularGaugeBitmap(
                    percent = bat.percent,
                    valueText = "${bat.percent}%",
                    iconType = GaugeIconType.PHONE,
                    accentColor = batColor,
                    trackColor = theme.trackColor,
                    isDark = theme.isDark,
                    isCharging = bat.isCharging
                )
            )
            views.setTextColor(R.id.wHybBatSub, tempColor)
            views.setTextViewText(R.id.wHybBatSub, bat.formatTempOrPowerCompact())

            val hsPct = hs.effectivePercent()
            val hsColor = WidgetColorPalette.headsetColor(hs.connected, hsPct, theme.isDark)
            views.setImageViewBitmap(
                R.id.wHybHsRing,
                WidgetGraphicRenderer.renderCircularGaugeBitmap(
                    percent = if (hs.connected) (hsPct ?: 100) else 0,
                    valueText = if (!hs.connected) "--" else (hsPct?.let { "$it%" } ?: "Bật"),
                    iconType = GaugeIconType.HEADSET,
                    accentColor = hsColor,
                    trackColor = theme.trackColor,
                    isDark = theme.isDark
                )
            )
            views.setTextColor(R.id.wHybHsSub, if (hs.connected) theme.primaryColor else theme.secondaryColor)
            views.setTextViewText(R.id.wHybHsSub, formatHeadsetRingSublabel(hs))

            val ramColor = WidgetColorPalette.ramColor(mem.ramPercent, theme.isDark)
            views.setTextColor(R.id.wHybRamTitle, ramColor)
            views.setTextViewText(R.id.wHybRamTitle, "RAM ${mem.ramPercent}%")
            views.setTextColor(R.id.wHybRamDetail, theme.secondaryColor)
            views.setTextViewText(R.id.wHybRamDetail, mem.formatRamDetail())
            views.setImageViewBitmap(
                R.id.wHybRamBar,
                WidgetGraphicRenderer.renderProgressBarBitmap(mem.ramPercent, ramColor, theme.trackColor)
            )

            val stColor = WidgetColorPalette.storageColor(mem.storagePercent, theme.isDark)
            views.setTextColor(R.id.wHybStorageTitle, stColor)
            views.setTextViewText(R.id.wHybStorageTitle, "Bộ nhớ ${mem.storagePercent}%")
            views.setTextColor(R.id.wHybStorageDetail, theme.secondaryColor)
            views.setTextViewText(R.id.wHybStorageDetail, mem.formatStorageDetail())
            views.setImageViewBitmap(
                R.id.wHybStorageBar,
                WidgetGraphicRenderer.renderProgressBarBitmap(mem.storagePercent, stColor, theme.trackColor)
            )
        }

        private fun bindRingsRemoteViews(
            views: RemoteViews,
            theme: ResolvedWidgetTheme,
            bat: PhoneBatteryStatus,
            hs: HeadsetStatus,
            mem: SystemMemoryStatus
        ) {
            views.setInt(R.id.wSectionRings, "setBackgroundResource", theme.pillBgRes)

            val batColor = WidgetColorPalette.batteryColor(bat.percent, theme.isDark)
            val tempColor = WidgetColorPalette.temperatureColor(bat.tempCelsius, theme.isDark)
            views.setImageViewBitmap(
                R.id.wRingBat,
                WidgetGraphicRenderer.renderCircularGaugeBitmap(
                    percent = bat.percent,
                    valueText = "${bat.percent}%",
                    iconType = GaugeIconType.PHONE,
                    accentColor = batColor,
                    trackColor = theme.trackColor,
                    isDark = theme.isDark,
                    isCharging = bat.isCharging
                )
            )
            views.setTextColor(R.id.wRingBatSub, tempColor)
            views.setTextViewText(R.id.wRingBatSub, bat.formatTempOrPowerCompact())

            val hsPct = hs.effectivePercent()
            val hsColor = WidgetColorPalette.headsetColor(hs.connected, hsPct, theme.isDark)
            views.setImageViewBitmap(
                R.id.wRingHs,
                WidgetGraphicRenderer.renderCircularGaugeBitmap(
                    percent = if (hs.connected) (hsPct ?: 100) else 0,
                    valueText = if (!hs.connected) "--" else (hsPct?.let { "$it%" } ?: "Bật"),
                    iconType = GaugeIconType.HEADSET,
                    accentColor = hsColor,
                    trackColor = theme.trackColor,
                    isDark = theme.isDark
                )
            )
            views.setTextColor(R.id.wRingHsSub, if (hs.connected) theme.primaryColor else theme.secondaryColor)
            views.setTextViewText(R.id.wRingHsSub, formatHeadsetRingSublabel(hs))

            val ramColor = WidgetColorPalette.ramColor(mem.ramPercent, theme.isDark)
            views.setImageViewBitmap(
                R.id.wRingRam,
                WidgetGraphicRenderer.renderCircularGaugeBitmap(
                    percent = mem.ramPercent,
                    valueText = "${mem.ramPercent}%",
                    iconType = GaugeIconType.RAM,
                    accentColor = ramColor,
                    trackColor = theme.trackColor,
                    isDark = theme.isDark
                )
            )
            views.setTextColor(R.id.wRingRamSub, theme.secondaryColor)
            views.setTextViewText(R.id.wRingRamSub, String.format(Locale.US, "%.1f/%.0fG", mem.ramUsedGb, mem.ramTotalGb))

            val stColor = WidgetColorPalette.storageColor(mem.storagePercent, theme.isDark)
            views.setImageViewBitmap(
                R.id.wRingStorage,
                WidgetGraphicRenderer.renderCircularGaugeBitmap(
                    percent = mem.storagePercent,
                    valueText = "${mem.storagePercent}%",
                    iconType = GaugeIconType.STORAGE,
                    accentColor = stColor,
                    trackColor = theme.trackColor,
                    isDark = theme.isDark
                )
            )
            views.setTextColor(R.id.wRingStorageSub, theme.secondaryColor)
            views.setTextViewText(R.id.wRingStorageSub, String.format(Locale.US, "%.0f/%.0fG", mem.storageUsedGb, mem.storageTotalGb))
        }

        private fun bindBarsRemoteViews(
            views: RemoteViews,
            theme: ResolvedWidgetTheme,
            bat: PhoneBatteryStatus,
            hs: HeadsetStatus,
            mem: SystemMemoryStatus
        ) {
            views.setInt(R.id.wBatteryPill, "setBackgroundResource", theme.pillBgRes)
            views.setInt(R.id.wHeadsetPill, "setBackgroundResource", theme.pillBgRes)
            views.setInt(R.id.wRamPill, "setBackgroundResource", theme.pillBgRes)
            views.setInt(R.id.wStoragePill, "setBackgroundResource", theme.pillBgRes)

            val batColor = WidgetColorPalette.batteryColor(bat.percent, theme.isDark)
            val tempColor = WidgetColorPalette.temperatureColor(bat.tempCelsius, theme.isDark)
            views.setInt(R.id.wBatIcon, "setColorFilter", batColor)
            views.setTextColor(R.id.wBatPercent, batColor)
            views.setTextViewText(R.id.wBatPercent, bat.formatPercentWithCharge())
            views.setInt(R.id.wTempIcon, "setColorFilter", tempColor)
            views.setTextColor(R.id.wBatTemp, tempColor)
            views.setTextViewText(R.id.wBatTemp, String.format(Locale.US, "%.1f°C", bat.tempCelsius))
            views.setImageViewBitmap(
                R.id.wBatBar,
                WidgetGraphicRenderer.renderProgressBarBitmap(bat.percent, batColor, theme.trackColor)
            )

            val hsPct = hs.effectivePercent()
            val hsColor = WidgetColorPalette.headsetColor(hs.connected, hsPct, theme.isDark)
            views.setInt(R.id.wHeadsetIcon, "setColorFilter", hsColor)
            if (hs.connected) {
                views.setTextColor(R.id.wHeadsetName, theme.primaryColor)
                views.setTextViewText(R.id.wHeadsetName, hs.name)
                views.setTextColor(R.id.wHeadsetBadge, hsColor)
                views.setTextViewText(R.id.wHeadsetBadge, hs.formatWidgetBadge())
                views.setImageViewBitmap(
                    R.id.wHeadsetBar,
                    WidgetGraphicRenderer.renderProgressBarBitmap(hsPct ?: 100, hsColor, theme.trackColor)
                )
            } else {
                views.setTextColor(R.id.wHeadsetName, theme.secondaryColor)
                views.setTextViewText(R.id.wHeadsetName, "Tai nghe")
                views.setTextColor(R.id.wHeadsetBadge, theme.secondaryColor)
                views.setTextViewText(R.id.wHeadsetBadge, "Chưa KN")
                views.setImageViewBitmap(
                    R.id.wHeadsetBar,
                    WidgetGraphicRenderer.renderProgressBarBitmap(0, hsColor, theme.trackColor)
                )
            }

            val ramColor = WidgetColorPalette.ramColor(mem.ramPercent, theme.isDark)
            views.setTextColor(R.id.wRamTitle, ramColor)
            views.setTextViewText(R.id.wRamTitle, "RAM ${mem.ramPercent}%")
            views.setTextColor(R.id.wRamDetail, theme.secondaryColor)
            views.setTextViewText(R.id.wRamDetail, mem.formatRamDetail())
            views.setImageViewBitmap(
                R.id.wRamBar,
                WidgetGraphicRenderer.renderProgressBarBitmap(mem.ramPercent, ramColor, theme.trackColor)
            )

            val stColor = WidgetColorPalette.storageColor(mem.storagePercent, theme.isDark)
            views.setTextColor(R.id.wStorageTitle, stColor)
            views.setTextViewText(R.id.wStorageTitle, "Bộ nhớ ${mem.storagePercent}%")
            views.setTextColor(R.id.wStorageDetail, theme.secondaryColor)
            views.setTextViewText(R.id.wStorageDetail, mem.formatStorageDetail())
            views.setImageViewBitmap(
                R.id.wStorageBar,
                WidgetGraphicRenderer.renderProgressBarBitmap(mem.storagePercent, stColor, theme.trackColor)
            )
        }

        private fun formatHeadsetRingSublabel(hs: HeadsetStatus): String {
            if (!hs.connected) return "Chưa KN"
            if (hs.hasDetailedBattery()) return hs.formatWidgetBadge()
            return hs.name.ifBlank { "Tai nghe" }
        }

        /**
         * Renders identical live widget visuals onto the in-app preview inside the Widget tab.
         */
        fun bindViewPreview(context: Context, root: View) {
            val prefs = WidgetPrefs(context)
            val today = Calendar.getInstance()
            val theme = resolveTheme(context, prefs.themeStyle, today)
            val layoutStyle = prefs.layoutStyle

            root.findViewById<View>(R.id.wRoot)?.setBackgroundResource(theme.rootBgRes)
            root.findViewById<View>(R.id.wCompassPill)?.setBackgroundResource(theme.pillBgRes)
            root.findViewById<TextClock>(R.id.wClockTime)?.setTextColor(theme.primaryColor)

            val todayDay = today.get(Calendar.DAY_OF_MONTH)
            val todayMonth = today.get(Calendar.MONTH) + 1
            val todayYear = today.get(Calendar.YEAR)
            val todayLunar = VietnameseLunarCalendar.solarToLunar(todayDay, todayMonth, todayYear)

            root.findViewById<TextView>(R.id.wSolarDate)?.apply {
                text = String.format(
                    Locale.US,
                    "%s · %02d/%02d",
                    vietnameseFullWeekday(today.get(Calendar.DAY_OF_WEEK)),
                    todayDay,
                    todayMonth
                )
                setTextColor(theme.primaryColor)
            }
            root.findViewById<TextView>(R.id.wLunarDate)?.apply {
                text = "Âm lịch: ${todayLunar.formatShort()}"
                setTextColor(theme.secondaryColor)
            }

            // Animated Weather + Humidity + Compass
            val weather = prefs.loadWeather()
            val effectiveIsDay = resolveEffectiveIsDay(weather, today)
            val frames = weatherFrameResources(weather?.currentCode ?: 1, effectiveIsDay)
            root.findViewById<ImageView>(R.id.wWeatherFrame0)?.setImageResource(frames[0])
            root.findViewById<ImageView>(R.id.wWeatherFrame1)?.setImageResource(frames[1])
            root.findViewById<ImageView>(R.id.wWeatherFrame2)?.setImageResource(frames[2])
            root.findViewById<ViewFlipper>(R.id.wWeatherFlipper)?.apply {
                if (!isFlipping) startFlipping()
            }

            val tvCurTemp = root.findViewById<TextView>(R.id.wCurTemp)?.apply { setTextColor(theme.primaryColor) }
            val tvDesc = root.findViewById<TextView>(R.id.wWeatherDesc)?.apply { setTextColor(theme.primaryColor) }
            val tvMinMax = root.findViewById<TextView>(R.id.wTempMinMax)?.apply { setTextColor(theme.secondaryColor) }
            val tvHumidity = root.findViewById<TextView>(R.id.wHumidity)?.apply { setTextColor(theme.secondaryColor) }
            val tvLoc = root.findViewById<TextView>(R.id.wLocation)?.apply { setTextColor(theme.primaryColor) }
            val ivCompass = root.findViewById<ImageView>(R.id.wCompassDial)
            val tvCompassDir = root.findViewById<TextView>(R.id.wCompassDir)?.apply { setTextColor(theme.secondaryColor) }

            if (weather == null) {
                tvCurTemp?.text = "--°"
                tvDesc?.text = "Chạm Làm mới"
                tvMinMax?.text = "↓--° ↑--° · "
                tvHumidity?.text = "--%"
                tvLoc?.text = "Chưa có thời tiết"
                ivCompass?.setImageBitmap(WidgetGraphicRenderer.renderWindCompassBitmap(135, 0f, theme.isDark))
                tvCompassDir?.text = "La bàn"
            } else {
                tvCurTemp?.text = "${weather.currentTemp}°"
                tvDesc?.text = WeatherParser.descriptionVi(weather.currentCode, effectiveIsDay)
                tvLoc?.text = weather.locationName
                val d0 = weather.days.firstOrNull()
                tvMinMax?.text = if (d0 != null) "↓${d0.minTemp}° ↑${d0.maxTemp}° · " else ""
                val hum = weather.humidity.takeIf { it in 0..100 } ?: d0?.rainProb
                tvHumidity?.text = if (hum != null) "$hum%" else "--%"
                ivCompass?.setImageBitmap(
                    WidgetGraphicRenderer.renderWindCompassBitmap(
                        weather.windDirectionDeg,
                        weather.windSpeedKmh,
                        theme.isDark
                    )
                )
                tvCompassDir?.text = WeatherParser.windDirectionVi(weather.windDirectionDeg)
            }

            // Bottom Metrics Preview (matches layout style 1:1)
            val bat = DeviceStatusReader.readPhoneBattery(context)
            val hs = DeviceStatusReader.readHeadsetStatus(context)
            val mem = DeviceStatusReader.readSystemMemory(context)

            root.findViewById<View>(R.id.wSectionHybrid)?.visibility =
                if (layoutStyle == WidgetLayoutStyle.HYBRID) View.VISIBLE else View.GONE
            root.findViewById<View>(R.id.wSectionRings)?.visibility =
                if (layoutStyle == WidgetLayoutStyle.RINGS) View.VISIBLE else View.GONE
            root.findViewById<View>(R.id.wSectionBars)?.visibility =
                if (layoutStyle == WidgetLayoutStyle.BARS) View.VISIBLE else View.GONE

            val batColor = WidgetColorPalette.batteryColor(bat.percent, theme.isDark)
            val tempColor = WidgetColorPalette.temperatureColor(bat.tempCelsius, theme.isDark)
            val hsPct = hs.effectivePercent()
            val hsColor = WidgetColorPalette.headsetColor(hs.connected, hsPct, theme.isDark)
            val ramColor = WidgetColorPalette.ramColor(mem.ramPercent, theme.isDark)
            val stColor = WidgetColorPalette.storageColor(mem.storagePercent, theme.isDark)

            when (layoutStyle) {
                WidgetLayoutStyle.HYBRID -> {
                    root.findViewById<View>(R.id.wHybridLeftCard)?.setBackgroundResource(theme.pillBgRes)
                    root.findViewById<View>(R.id.wHybRamPill)?.setBackgroundResource(theme.pillBgRes)
                    root.findViewById<View>(R.id.wHybStoragePill)?.setBackgroundResource(theme.pillBgRes)

                    root.findViewById<ImageView>(R.id.wHybBatRing)?.setImageBitmap(
                        WidgetGraphicRenderer.renderCircularGaugeBitmap(
                            bat.percent, "${bat.percent}%", GaugeIconType.PHONE,
                            batColor, theme.trackColor, theme.isDark, bat.isCharging
                        )
                    )
                    root.findViewById<TextView>(R.id.wHybBatSub)?.apply {
                        text = bat.formatTempOrPowerCompact()
                        setTextColor(tempColor)
                    }
                    root.findViewById<ImageView>(R.id.wHybHsRing)?.setImageBitmap(
                        WidgetGraphicRenderer.renderCircularGaugeBitmap(
                            if (hs.connected) (hsPct ?: 100) else 0,
                            if (!hs.connected) "--" else (hsPct?.let { "$it%" } ?: "Bật"),
                            GaugeIconType.HEADSET, hsColor, theme.trackColor, theme.isDark
                        )
                    )
                    root.findViewById<TextView>(R.id.wHybHsSub)?.apply {
                        text = formatHeadsetRingSublabel(hs)
                        setTextColor(if (hs.connected) theme.primaryColor else theme.secondaryColor)
                    }
                    root.findViewById<TextView>(R.id.wHybRamTitle)?.apply {
                        text = "RAM ${mem.ramPercent}%"
                        setTextColor(ramColor)
                    }
                    root.findViewById<TextView>(R.id.wHybRamDetail)?.apply {
                        text = mem.formatRamDetail()
                        setTextColor(theme.secondaryColor)
                    }
                    root.findViewById<ImageView>(R.id.wHybRamBar)?.setImageBitmap(
                        WidgetGraphicRenderer.renderProgressBarBitmap(mem.ramPercent, ramColor, theme.trackColor)
                    )
                    root.findViewById<TextView>(R.id.wHybStorageTitle)?.apply {
                        text = "Bộ nhớ ${mem.storagePercent}%"
                        setTextColor(stColor)
                    }
                    root.findViewById<TextView>(R.id.wHybStorageDetail)?.apply {
                        text = mem.formatStorageDetail()
                        setTextColor(theme.secondaryColor)
                    }
                    root.findViewById<ImageView>(R.id.wHybStorageBar)?.setImageBitmap(
                        WidgetGraphicRenderer.renderProgressBarBitmap(mem.storagePercent, stColor, theme.trackColor)
                    )
                }
                WidgetLayoutStyle.RINGS -> {
                    root.findViewById<View>(R.id.wSectionRings)?.setBackgroundResource(theme.pillBgRes)
                    root.findViewById<ImageView>(R.id.wRingBat)?.setImageBitmap(
                        WidgetGraphicRenderer.renderCircularGaugeBitmap(
                            bat.percent, "${bat.percent}%", GaugeIconType.PHONE,
                            batColor, theme.trackColor, theme.isDark, bat.isCharging
                        )
                    )
                    root.findViewById<TextView>(R.id.wRingBatSub)?.apply {
                        text = bat.formatTempOrPowerCompact()
                        setTextColor(tempColor)
                    }
                    root.findViewById<ImageView>(R.id.wRingHs)?.setImageBitmap(
                        WidgetGraphicRenderer.renderCircularGaugeBitmap(
                            if (hs.connected) (hsPct ?: 100) else 0,
                            if (!hs.connected) "--" else (hsPct?.let { "$it%" } ?: "Bật"),
                            GaugeIconType.HEADSET, hsColor, theme.trackColor, theme.isDark
                        )
                    )
                    root.findViewById<TextView>(R.id.wRingHsSub)?.apply {
                        text = formatHeadsetRingSublabel(hs)
                        setTextColor(if (hs.connected) theme.primaryColor else theme.secondaryColor)
                    }
                    root.findViewById<ImageView>(R.id.wRingRam)?.setImageBitmap(
                        WidgetGraphicRenderer.renderCircularGaugeBitmap(
                            mem.ramPercent, "${mem.ramPercent}%", GaugeIconType.RAM,
                            ramColor, theme.trackColor, theme.isDark
                        )
                    )
                    root.findViewById<TextView>(R.id.wRingRamSub)?.apply {
                        text = String.format(Locale.US, "%.1f/%.0fG", mem.ramUsedGb, mem.ramTotalGb)
                        setTextColor(theme.secondaryColor)
                    }
                    root.findViewById<ImageView>(R.id.wRingStorage)?.setImageBitmap(
                        WidgetGraphicRenderer.renderCircularGaugeBitmap(
                            mem.storagePercent, "${mem.storagePercent}%", GaugeIconType.STORAGE,
                            stColor, theme.trackColor, theme.isDark
                        )
                    )
                    root.findViewById<TextView>(R.id.wRingStorageSub)?.apply {
                        text = String.format(Locale.US, "%.0f/%.0fG", mem.storageUsedGb, mem.storageTotalGb)
                        setTextColor(theme.secondaryColor)
                    }
                }
                WidgetLayoutStyle.BARS -> {
                    root.findViewById<View>(R.id.wBatteryPill)?.setBackgroundResource(theme.pillBgRes)
                    root.findViewById<View>(R.id.wHeadsetPill)?.setBackgroundResource(theme.pillBgRes)
                    root.findViewById<View>(R.id.wRamPill)?.setBackgroundResource(theme.pillBgRes)
                    root.findViewById<View>(R.id.wStoragePill)?.setBackgroundResource(theme.pillBgRes)

                    root.findViewById<ImageView>(R.id.wBatIcon)?.setColorFilter(batColor)
                    root.findViewById<TextView>(R.id.wBatPercent)?.apply {
                        text = bat.formatPercentWithCharge()
                        setTextColor(batColor)
                    }
                    root.findViewById<ImageView>(R.id.wTempIcon)?.setColorFilter(tempColor)
                    root.findViewById<TextView>(R.id.wBatTemp)?.apply {
                        text = String.format(Locale.US, "%.1f°C", bat.tempCelsius)
                        setTextColor(tempColor)
                    }
                    root.findViewById<ImageView>(R.id.wBatBar)?.setImageBitmap(
                        WidgetGraphicRenderer.renderProgressBarBitmap(bat.percent, batColor, theme.trackColor)
                    )
                    root.findViewById<ImageView>(R.id.wHeadsetIcon)?.setColorFilter(hsColor)
                    if (hs.connected) {
                        root.findViewById<TextView>(R.id.wHeadsetName)?.apply {
                            text = hs.name
                            setTextColor(theme.primaryColor)
                        }
                        root.findViewById<TextView>(R.id.wHeadsetBadge)?.apply {
                            text = hs.formatWidgetBadge()
                            setTextColor(hsColor)
                        }
                        root.findViewById<ImageView>(R.id.wHeadsetBar)?.setImageBitmap(
                            WidgetGraphicRenderer.renderProgressBarBitmap(hsPct ?: 100, hsColor, theme.trackColor)
                        )
                    } else {
                        root.findViewById<TextView>(R.id.wHeadsetName)?.apply {
                            text = "Tai nghe"
                            setTextColor(theme.secondaryColor)
                        }
                        root.findViewById<TextView>(R.id.wHeadsetBadge)?.apply {
                            text = "Chưa KN"
                            setTextColor(theme.secondaryColor)
                        }
                        root.findViewById<ImageView>(R.id.wHeadsetBar)?.setImageBitmap(
                            WidgetGraphicRenderer.renderProgressBarBitmap(0, hsColor, theme.trackColor)
                        )
                    }
                    root.findViewById<TextView>(R.id.wRamTitle)?.apply {
                        text = "RAM ${mem.ramPercent}%"
                        setTextColor(ramColor)
                    }
                    root.findViewById<TextView>(R.id.wRamDetail)?.apply {
                        text = mem.formatRamDetail()
                        setTextColor(theme.secondaryColor)
                    }
                    root.findViewById<ImageView>(R.id.wRamBar)?.setImageBitmap(
                        WidgetGraphicRenderer.renderProgressBarBitmap(mem.ramPercent, ramColor, theme.trackColor)
                    )
                    root.findViewById<TextView>(R.id.wStorageTitle)?.apply {
                        text = "Bộ nhớ ${mem.storagePercent}%"
                        setTextColor(stColor)
                    }
                    root.findViewById<TextView>(R.id.wStorageDetail)?.apply {
                        text = mem.formatStorageDetail()
                        setTextColor(theme.secondaryColor)
                    }
                    root.findViewById<ImageView>(R.id.wStorageBar)?.setImageBitmap(
                        WidgetGraphicRenderer.renderProgressBarBitmap(mem.storagePercent, stColor, theme.trackColor)
                    )
                }
            }
        }

        private fun bindWeatherRemoteViews(
            views: RemoteViews,
            weather: WeatherSnapshot?,
            now: Calendar,
            isDark: Boolean
        ) {
            val effectiveIsDay = resolveEffectiveIsDay(weather, now)
            val frames = weatherFrameResources(weather?.currentCode ?: 1, effectiveIsDay)
            views.setImageViewResource(R.id.wWeatherFrame0, frames[0])
            views.setImageViewResource(R.id.wWeatherFrame1, frames[1])
            views.setImageViewResource(R.id.wWeatherFrame2, frames[2])

            if (weather == null) {
                views.setTextViewText(R.id.wCurTemp, "--°")
                views.setTextViewText(R.id.wWeatherDesc, "Chạm để tải")
                views.setTextViewText(R.id.wTempMinMax, "↓--° ↑--° · ")
                views.setTextViewText(R.id.wHumidity, "--%")
                views.setTextViewText(R.id.wLocation, "Chưa có thời tiết")
                views.setImageViewBitmap(
                    R.id.wCompassDial,
                    WidgetGraphicRenderer.renderWindCompassBitmap(135, 0f, isDark)
                )
                views.setTextViewText(R.id.wCompassDir, "La bàn")
                return
            }

            views.setTextViewText(R.id.wCurTemp, "${weather.currentTemp}°")
            views.setTextViewText(
                R.id.wWeatherDesc,
                WeatherParser.descriptionVi(weather.currentCode, effectiveIsDay)
            )
            views.setTextViewText(R.id.wLocation, weather.locationName)

            val firstDay = weather.days.firstOrNull()
            views.setTextViewText(
                R.id.wTempMinMax,
                if (firstDay != null) "↓${firstDay.minTemp}° ↑${firstDay.maxTemp}° · " else ""
            )
            val hum = weather.humidity.takeIf { it in 0..100 } ?: firstDay?.rainProb
            views.setTextViewText(R.id.wHumidity, if (hum != null) "$hum%" else "--%")

            views.setImageViewBitmap(
                R.id.wCompassDial,
                WidgetGraphicRenderer.renderWindCompassBitmap(
                    weather.windDirectionDeg,
                    weather.windSpeedKmh,
                    isDark
                )
            )
            views.setTextViewText(R.id.wCompassDir, WeatherParser.windDirectionVi(weather.windDirectionDeg))
        }

        fun resolveEffectiveIsDay(weather: WeatherSnapshot?, now: Calendar): Boolean {
            val hour = now.get(Calendar.HOUR_OF_DAY)
            if (hour < 5 || hour >= 19) return false
            if (hour in 7..16) return true
            return weather?.isDay ?: (hour in 6..17)
        }

        fun weatherFrameResources(code: Int, isDay: Boolean): IntArray =
            when (WeatherParser.iconType(code, isDay)) {
                WeatherIconType.CLEAR_DAY -> intArrayOf(
                    R.drawable.ic_wa_sun_0, R.drawable.ic_wa_sun_1, R.drawable.ic_wa_sun_2
                )
                WeatherIconType.CLEAR_NIGHT -> intArrayOf(
                    R.drawable.ic_wa_moon_0, R.drawable.ic_wa_moon_1, R.drawable.ic_wa_moon_2
                )
                WeatherIconType.PARTLY_DAY -> intArrayOf(
                    R.drawable.ic_wa_partly_day_0, R.drawable.ic_wa_partly_day_1, R.drawable.ic_wa_partly_day_2
                )
                WeatherIconType.PARTLY_NIGHT -> intArrayOf(
                    R.drawable.ic_wa_partly_night_0, R.drawable.ic_wa_partly_night_1, R.drawable.ic_wa_partly_night_2
                )
                WeatherIconType.CLOUDY -> intArrayOf(
                    R.drawable.ic_wa_cloudy_0, R.drawable.ic_wa_cloudy_1, R.drawable.ic_wa_cloudy_2
                )
                WeatherIconType.FOG -> intArrayOf(
                    R.drawable.ic_wa_fog_0, R.drawable.ic_wa_fog_1, R.drawable.ic_wa_fog_2
                )
                WeatherIconType.DRIZZLE, WeatherIconType.RAIN -> intArrayOf(
                    R.drawable.ic_wa_rain_0, R.drawable.ic_wa_rain_1, R.drawable.ic_wa_rain_2
                )
                WeatherIconType.STORM -> intArrayOf(
                    R.drawable.ic_wa_storm_0, R.drawable.ic_wa_storm_1, R.drawable.ic_wa_storm_2
                )
            }

        fun vietnameseFullWeekday(calDayOfWeek: Int): String = when (calDayOfWeek) {
            Calendar.MONDAY -> "Thứ hai"
            Calendar.TUESDAY -> "Thứ ba"
            Calendar.WEDNESDAY -> "Thứ tư"
            Calendar.THURSDAY -> "Thứ năm"
            Calendar.FRIDAY -> "Thứ sáu"
            Calendar.SATURDAY -> "Thứ bảy"
            else -> "Chủ nhật"
        }
    }
}
