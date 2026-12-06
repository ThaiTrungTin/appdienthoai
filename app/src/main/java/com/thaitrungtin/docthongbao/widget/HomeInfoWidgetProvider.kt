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
import android.widget.ProgressBar
import android.widget.RemoteViews
import android.widget.TextClock
import android.widget.TextView
import android.widget.ViewFlipper
import com.thaitrungtin.docthongbao.R
import com.thaitrungtin.docthongbao.core.DeviceStatusReader
import com.thaitrungtin.docthongbao.core.VietnameseLunarCalendar
import com.thaitrungtin.docthongbao.core.WeatherClient
import com.thaitrungtin.docthongbao.core.WeatherIconType
import com.thaitrungtin.docthongbao.core.WeatherParser
import com.thaitrungtin.docthongbao.data.WeatherSnapshot
import com.thaitrungtin.docthongbao.data.WidgetPrefs
import com.thaitrungtin.docthongbao.data.WidgetThemeStyle
import com.thaitrungtin.docthongbao.ui.MainActivity
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.Executors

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
            "com.android.deskclock",          // Xiaomi / Poco HyperOS & MIUI, AOSP
            "com.miui.clock",                 // Legacy MIUI
            "com.google.android.deskclock",   // Google Clock / Pixel
            "com.sec.android.app.clockpackage", // Samsung One UI
            "com.coloros.alarmclock",         // Oppo / Realme
            "com.oplus.alarmclock",           // ColorOS / OxygenOS 13+
            "com.oneplus.deskclock",          // OnePlus
            "com.vivo.alarmclock",            // Vivo / iQOO
            "com.huawei.deskclock"            // Huawei / Honor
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
                val stale = cached == null || (System.currentTimeMillis() - cached.updatedAtMs) >= WEATHER_STALE_MS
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

        private fun buildRemoteViews(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_home_info)
            val prefs = WidgetPrefs(context)

            val isDark = resolveIsDark(context, prefs.themeStyle)
            val rootBgRes = resolveRootBgRes(prefs.themeStyle, isDark)
            val primaryColor = if (isDark) Color.parseColor("#F3F4F6") else Color.parseColor("#111827")
            val secondaryColor = if (isDark) Color.parseColor("#9CA3AF") else Color.parseColor("#6B7280")
            val pillBgRes = if (isDark) R.drawable.bg_widget_pill_dark else R.drawable.bg_widget_pill_light

            views.setInt(R.id.wRoot, "setBackgroundResource", rootBgRes)
            views.setInt(R.id.wBatteryPill, "setBackgroundResource", pillBgRes)
            views.setInt(R.id.wHeadsetPill, "setBackgroundResource", pillBgRes)
            views.setInt(R.id.wRamPill, "setBackgroundResource", pillBgRes)
            views.setInt(R.id.wStoragePill, "setBackgroundResource", pillBgRes)

            views.setTextColor(R.id.wClockTime, primaryColor)
            views.setTextColor(R.id.wSolarDate, primaryColor)
            views.setTextColor(R.id.wLunarDate, secondaryColor)
            views.setTextColor(R.id.wCurTemp, primaryColor)
            views.setTextColor(R.id.wWeatherDesc, primaryColor)
            views.setTextColor(R.id.wTempMinMax, secondaryColor)
            views.setTextColor(R.id.wRainProb, secondaryColor)
            views.setTextColor(R.id.wLocation, primaryColor)
            views.setTextColor(R.id.wBatPercent, primaryColor)
            views.setTextColor(R.id.wBatTemp, secondaryColor)
            views.setTextColor(R.id.wHeadsetName, primaryColor)
            views.setTextColor(R.id.wHeadsetBatteryDetail, secondaryColor)
            views.setTextColor(R.id.wRamTitle, primaryColor)
            views.setTextColor(R.id.wRamDetail, secondaryColor)
            views.setTextColor(R.id.wStorageTitle, primaryColor)
            views.setTextColor(R.id.wStorageDetail, secondaryColor)

            // 1. Today Solar + Vietnamese Lunar Date (today only)
            val today = Calendar.getInstance()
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

            // 2. Today Animated Day/Night Weather + District/Province
            bindWeatherRemoteViews(views, prefs.loadWeather(), today)

            // 3. Phone Battery & Temp
            val bat = DeviceStatusReader.readPhoneBattery(context)
            val chargeSuffix = if (bat.isCharging) " ⚡" else ""
            views.setTextViewText(R.id.wBatPercent, "${bat.percent}%$chargeSuffix")
            views.setTextViewText(R.id.wBatTemp, String.format(Locale.US, "%.1f°C", bat.tempCelsius))
            views.setProgressBar(R.id.wBatProgress, 100, bat.percent, false)

            // 4. Universal Connected Bluetooth / Wired Headset (with L / R / Case % when available)
            val hs = DeviceStatusReader.readHeadsetStatus(context)
            if (hs.connected) {
                views.setViewVisibility(R.id.wHeadsetSpacer, View.VISIBLE)
                views.setViewVisibility(R.id.wHeadsetPill, View.VISIBLE)
                views.setTextViewText(R.id.wHeadsetName, hs.name)
                views.setTextViewText(R.id.wHeadsetBatteryDetail, hs.formatCompactBattery())
            } else {
                views.setViewVisibility(R.id.wHeadsetSpacer, View.GONE)
                views.setViewVisibility(R.id.wHeadsetPill, View.GONE)
            }

            // 5. Real-time RAM & Internal Storage
            val mem = DeviceStatusReader.readSystemMemory(context)
            views.setTextViewText(R.id.wRamTitle, "RAM ${mem.ramPercent}%")
            views.setTextViewText(R.id.wRamDetail, mem.formatRamDetail())
            views.setProgressBar(R.id.wRamProgress, 100, mem.ramPercent, false)

            views.setTextViewText(R.id.wStorageTitle, "Bộ nhớ ${mem.storagePercent}%")
            views.setTextViewText(R.id.wStorageDetail, mem.formatStorageDetail())
            views.setProgressBar(R.id.wStorageProgress, 100, mem.storagePercent, false)

            // 6. Tap actions
            // Tap Clock -> System Clock App
            val clockPi = PendingIntent.getActivity(
                context,
                3003,
                resolveClockAppIntent(context),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.wClockArea, clockPi)

            // Tap Date / Battery / Headset / Memory -> Widget tab in Đọc Thông Báo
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
            views.setOnClickPendingIntent(R.id.wDeviceRow, openPi)
            views.setOnClickPendingIntent(R.id.wMemoryRow, openPi)

            // Tap Weather -> Refresh weather & district immediately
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

            return views
        }

        /**
         * Renders identical live widget data onto the in-app preview inside the Widget tab.
         */
        fun bindViewPreview(context: Context, root: View) {
            val prefs = WidgetPrefs(context)
            val isDark = resolveIsDark(context, prefs.themeStyle)
            val rootBgRes = resolveRootBgRes(prefs.themeStyle, isDark)
            val primaryColor = if (isDark) Color.parseColor("#F3F4F6") else Color.parseColor("#111827")
            val secondaryColor = if (isDark) Color.parseColor("#9CA3AF") else Color.parseColor("#6B7280")
            val pillBgRes = if (isDark) R.drawable.bg_widget_pill_dark else R.drawable.bg_widget_pill_light

            root.findViewById<View>(R.id.wRoot)?.setBackgroundResource(rootBgRes)
            root.findViewById<View>(R.id.wBatteryPill)?.setBackgroundResource(pillBgRes)
            root.findViewById<View>(R.id.wHeadsetPill)?.setBackgroundResource(pillBgRes)
            root.findViewById<View>(R.id.wRamPill)?.setBackgroundResource(pillBgRes)
            root.findViewById<View>(R.id.wStoragePill)?.setBackgroundResource(pillBgRes)

            root.findViewById<TextClock>(R.id.wClockTime)?.setTextColor(primaryColor)

            val today = Calendar.getInstance()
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
                setTextColor(primaryColor)
            }
            root.findViewById<TextView>(R.id.wLunarDate)?.apply {
                text = "Âm lịch: ${todayLunar.formatShort()}"
                setTextColor(secondaryColor)
            }

            // Animated day/night weather
            val weather = prefs.loadWeather()
            val effectiveIsDay = resolveEffectiveIsDay(weather, today)
            val frames = weatherFrameResources(weather?.currentCode ?: 1, effectiveIsDay)
            root.findViewById<ImageView>(R.id.wWeatherFrame0)?.setImageResource(frames[0])
            root.findViewById<ImageView>(R.id.wWeatherFrame1)?.setImageResource(frames[1])
            root.findViewById<ImageView>(R.id.wWeatherFrame2)?.setImageResource(frames[2])
            root.findViewById<ViewFlipper>(R.id.wWeatherFlipper)?.apply {
                if (!isFlipping) startFlipping()
            }

            val tvCurTemp = root.findViewById<TextView>(R.id.wCurTemp)?.apply { setTextColor(primaryColor) }
            val tvDesc = root.findViewById<TextView>(R.id.wWeatherDesc)?.apply { setTextColor(primaryColor) }
            val tvMinMax = root.findViewById<TextView>(R.id.wTempMinMax)?.apply { setTextColor(secondaryColor) }
            val tvRain = root.findViewById<TextView>(R.id.wRainProb)?.apply { setTextColor(secondaryColor) }
            val tvLoc = root.findViewById<TextView>(R.id.wLocation)?.apply { setTextColor(primaryColor) }

            if (weather == null) {
                tvCurTemp?.text = "--°"
                tvDesc?.text = "Chạm Làm mới"
                tvMinMax?.text = "↓--° ↑--° · "
                tvRain?.text = "--%"
                tvLoc?.text = "Chưa có thời tiết"
            } else {
                tvCurTemp?.text = "${weather.currentTemp}°"
                tvDesc?.text = WeatherParser.descriptionVi(weather.currentCode, effectiveIsDay)
                tvLoc?.text = weather.locationName
                val d0 = weather.days.firstOrNull()
                if (d0 != null) {
                    tvMinMax?.text = "↓${d0.minTemp}° ↑${d0.maxTemp}° · "
                    tvRain?.text = "${d0.rainProb}%"
                } else {
                    tvMinMax?.text = ""
                    tvRain?.text = ""
                }
            }

            // Phone Battery
            val bat = DeviceStatusReader.readPhoneBattery(context)
            val chargeSuffix = if (bat.isCharging) " ⚡" else ""
            root.findViewById<TextView>(R.id.wBatPercent)?.apply {
                text = "${bat.percent}%$chargeSuffix"
                setTextColor(primaryColor)
            }
            root.findViewById<TextView>(R.id.wBatTemp)?.apply {
                text = String.format(Locale.US, "%.1f°C", bat.tempCelsius)
                setTextColor(secondaryColor)
            }
            root.findViewById<ProgressBar>(R.id.wBatProgress)?.progress = bat.percent

            // Headset
            val hs = DeviceStatusReader.readHeadsetStatus(context)
            val hsSpacer = root.findViewById<View>(R.id.wHeadsetSpacer)
            val hsPill = root.findViewById<View>(R.id.wHeadsetPill)
            if (hs.connected) {
                hsSpacer?.visibility = View.VISIBLE
                hsPill?.visibility = View.VISIBLE
                root.findViewById<TextView>(R.id.wHeadsetName)?.apply {
                    text = hs.name
                    setTextColor(primaryColor)
                }
                root.findViewById<TextView>(R.id.wHeadsetBatteryDetail)?.apply {
                    text = hs.formatCompactBattery()
                    setTextColor(secondaryColor)
                }
            } else {
                hsSpacer?.visibility = View.GONE
                hsPill?.visibility = View.GONE
            }

            // RAM & Storage
            val mem = DeviceStatusReader.readSystemMemory(context)
            root.findViewById<TextView>(R.id.wRamTitle)?.apply {
                text = "RAM ${mem.ramPercent}%"
                setTextColor(primaryColor)
            }
            root.findViewById<TextView>(R.id.wRamDetail)?.apply {
                text = mem.formatRamDetail()
                setTextColor(secondaryColor)
            }
            root.findViewById<ProgressBar>(R.id.wRamProgress)?.progress = mem.ramPercent

            root.findViewById<TextView>(R.id.wStorageTitle)?.apply {
                text = "Bộ nhớ ${mem.storagePercent}%"
                setTextColor(primaryColor)
            }
            root.findViewById<TextView>(R.id.wStorageDetail)?.apply {
                text = mem.formatStorageDetail()
                setTextColor(secondaryColor)
            }
            root.findViewById<ProgressBar>(R.id.wStorageProgress)?.progress = mem.storagePercent
        }

        private fun bindWeatherRemoteViews(
            views: RemoteViews,
            weather: WeatherSnapshot?,
            now: Calendar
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
                views.setTextViewText(R.id.wRainProb, "--%")
                views.setTextViewText(R.id.wLocation, "Chưa có thời tiết")
                return
            }

            views.setTextViewText(R.id.wCurTemp, "${weather.currentTemp}°")
            views.setTextViewText(
                R.id.wWeatherDesc,
                WeatherParser.descriptionVi(weather.currentCode, effectiveIsDay)
            )
            views.setTextViewText(R.id.wLocation, weather.locationName)

            val firstDay = weather.days.firstOrNull()
            if (firstDay != null) {
                views.setTextViewText(R.id.wTempMinMax, "↓${firstDay.minTemp}° ↑${firstDay.maxTemp}° · ")
                views.setTextViewText(R.id.wRainProb, "${firstDay.rainProb}%")
            } else {
                views.setTextViewText(R.id.wTempMinMax, "")
                views.setTextViewText(R.id.wRainProb, "")
            }
        }

        /**
         * Ensures the widget NEVER displays a daytime sun late at night even if weather cache
         * was fetched earlier in the afternoon before sunset.
         */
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

        private fun resolveRootBgRes(style: WidgetThemeStyle, isDark: Boolean): Int = when (style) {
            WidgetThemeStyle.DARK -> R.drawable.bg_widget_dark
            WidgetThemeStyle.TRANSLUCENT -> R.drawable.bg_widget_translucent
            WidgetThemeStyle.AUTO -> if (isDark) R.drawable.bg_widget_dark else R.drawable.bg_widget_light
            WidgetThemeStyle.LIGHT -> R.drawable.bg_widget_light
        }

        private fun resolveIsDark(context: Context, style: WidgetThemeStyle): Boolean {
            return when (style) {
                WidgetThemeStyle.DARK -> true
                WidgetThemeStyle.LIGHT, WidgetThemeStyle.TRANSLUCENT -> false
                WidgetThemeStyle.AUTO -> {
                    val mode = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
                    mode == Configuration.UI_MODE_NIGHT_YES
                }
            }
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
