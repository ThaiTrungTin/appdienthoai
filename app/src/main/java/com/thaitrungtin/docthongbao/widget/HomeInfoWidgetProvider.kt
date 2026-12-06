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
import com.thaitrungtin.docthongbao.core.VietnameseLunarCalendar
import com.thaitrungtin.docthongbao.core.WeatherClient
import com.thaitrungtin.docthongbao.core.WeatherIconType
import com.thaitrungtin.docthongbao.core.WeatherParser
import com.thaitrungtin.docthongbao.core.WidgetColorPalette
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
            "com.miui.weather2",              // Xiaomi / Poco HyperOS & MIUI Weather
            "com.sec.android.daemonapp",      // Samsung Weather
            "com.coloros.weather2",           // Oppo / Realme
            "com.oplus.weather",              // ColorOS / OxygenOS
            "com.vivo.weather",               // Vivo
            "com.huawei.android.totemweather", // Huawei
            "com.google.android.apps.weather" // Pixel Weather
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

        private fun buildRemoteViews(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_home_info)
            val prefs = WidgetPrefs(context)

            val isDark = resolveIsDark(context, prefs.themeStyle)
            val rootBgRes = resolveRootBgRes(prefs.themeStyle, isDark)
            val primaryColor = if (isDark) Color.parseColor("#F3F4F6") else Color.parseColor("#111827")
            val secondaryColor = if (isDark) Color.parseColor("#9CA3AF") else Color.parseColor("#6B7280")
            val pillBgRes = if (isDark) R.drawable.bg_widget_pill_dark else R.drawable.bg_widget_pill_light
            val trackColor = WidgetColorPalette.trackColor(isDark)

            views.setInt(R.id.wRoot, "setBackgroundResource", rootBgRes)
            views.setInt(R.id.wCompassPill, "setBackgroundResource", pillBgRes)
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
            views.setTextColor(R.id.wHumidity, secondaryColor)
            views.setTextColor(R.id.wLocation, primaryColor)
            views.setTextColor(R.id.wCompassDir, secondaryColor)
            views.setTextColor(R.id.wRamDetail, secondaryColor)
            views.setTextColor(R.id.wStorageDetail, secondaryColor)

            // 1. Today Solar + Vietnamese Lunar Date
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

            // 2. Animated Day/Night Weather + Humidity + Wind Compass
            val weather = prefs.loadWeather()
            bindWeatherRemoteViews(views, weather, today, isDark)

            // 3. Phone Battery & Temperature (semantic dynamic alert colors + Canvas rounded bar)
            val bat = DeviceStatusReader.readPhoneBattery(context)
            val batColor = WidgetColorPalette.batteryColor(bat.percent, isDark)
            val tempColor = WidgetColorPalette.temperatureColor(bat.tempCelsius, isDark)
            val chargeSuffix = if (bat.isCharging) " ⚡" else ""

            views.setInt(R.id.wBatIcon, "setColorFilter", batColor)
            views.setTextColor(R.id.wBatPercent, batColor)
            views.setTextViewText(R.id.wBatPercent, "${bat.percent}%$chargeSuffix")

            views.setInt(R.id.wTempIcon, "setColorFilter", tempColor)
            views.setTextColor(R.id.wBatTemp, tempColor)
            views.setTextViewText(R.id.wBatTemp, String.format(Locale.US, "%.1f°C", bat.tempCelsius))

            views.setImageViewBitmap(
                R.id.wBatBar,
                WidgetGraphicRenderer.renderProgressBarBitmap(bat.percent, batColor, trackColor)
            )

            // 4. Dedicated Always-Visible Headset Slot (dynamic color + bar)
            val hs = DeviceStatusReader.readHeadsetStatus(context)
            val hsPct = hs.effectivePercent()
            val hsColor = WidgetColorPalette.headsetColor(hs.connected, hsPct, isDark)

            views.setInt(R.id.wHeadsetIcon, "setColorFilter", hsColor)
            if (hs.connected) {
                views.setTextColor(R.id.wHeadsetName, primaryColor)
                views.setTextViewText(R.id.wHeadsetName, hs.name)
                views.setTextColor(R.id.wHeadsetBadge, hsColor)
                views.setTextViewText(R.id.wHeadsetBadge, hs.formatWidgetBadge())
                val barFill = hsPct ?: 100
                views.setImageViewBitmap(
                    R.id.wHeadsetBar,
                    WidgetGraphicRenderer.renderProgressBarBitmap(barFill, hsColor, trackColor)
                )
            } else {
                views.setTextColor(R.id.wHeadsetName, secondaryColor)
                views.setTextViewText(R.id.wHeadsetName, "Tai nghe")
                views.setTextColor(R.id.wHeadsetBadge, secondaryColor)
                views.setTextViewText(R.id.wHeadsetBadge, "Chưa KN")
                views.setImageViewBitmap(
                    R.id.wHeadsetBar,
                    WidgetGraphicRenderer.renderProgressBarBitmap(0, hsColor, trackColor)
                )
            }

            // 5. Real-time RAM & Internal Storage (dynamic load colors + rounded bars)
            val mem = DeviceStatusReader.readSystemMemory(context)
            val ramColor = WidgetColorPalette.ramColor(mem.ramPercent, isDark)
            val storageColor = WidgetColorPalette.storageColor(mem.storagePercent, isDark)

            views.setTextColor(R.id.wRamTitle, ramColor)
            views.setTextViewText(R.id.wRamTitle, "RAM ${mem.ramPercent}%")
            views.setTextViewText(R.id.wRamDetail, mem.formatRamDetail())
            views.setImageViewBitmap(
                R.id.wRamBar,
                WidgetGraphicRenderer.renderProgressBarBitmap(mem.ramPercent, ramColor, trackColor)
            )

            views.setTextColor(R.id.wStorageTitle, storageColor)
            views.setTextViewText(R.id.wStorageTitle, "Bộ nhớ ${mem.storagePercent}%")
            views.setTextViewText(R.id.wStorageDetail, mem.formatStorageDetail())
            views.setImageViewBitmap(
                R.id.wStorageBar,
                WidgetGraphicRenderer.renderProgressBarBitmap(mem.storagePercent, storageColor, trackColor)
            )

            // 6. Tap actions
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
            views.setOnClickPendingIntent(R.id.wDeviceRow, openPi)
            views.setOnClickPendingIntent(R.id.wMemoryRow, openPi)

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

            // Tap Compass -> Open device's built-in Weather app (fallback: refresh weather)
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

        /**
         * Renders identical live widget visuals onto the in-app preview inside the Widget tab.
         */
        fun bindViewPreview(context: Context, root: View) {
            val prefs = WidgetPrefs(context)
            val isDark = resolveIsDark(context, prefs.themeStyle)
            val rootBgRes = resolveRootBgRes(prefs.themeStyle, isDark)
            val primaryColor = if (isDark) Color.parseColor("#F3F4F6") else Color.parseColor("#111827")
            val secondaryColor = if (isDark) Color.parseColor("#9CA3AF") else Color.parseColor("#6B7280")
            val pillBgRes = if (isDark) R.drawable.bg_widget_pill_dark else R.drawable.bg_widget_pill_light
            val trackColor = WidgetColorPalette.trackColor(isDark)

            root.findViewById<View>(R.id.wRoot)?.setBackgroundResource(rootBgRes)
            root.findViewById<View>(R.id.wCompassPill)?.setBackgroundResource(pillBgRes)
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

            // Animated Day/Night Weather + Humidity + Wind Compass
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
            val tvHumidity = root.findViewById<TextView>(R.id.wHumidity)?.apply { setTextColor(secondaryColor) }
            val tvLoc = root.findViewById<TextView>(R.id.wLocation)?.apply { setTextColor(primaryColor) }
            val ivCompass = root.findViewById<ImageView>(R.id.wCompassDial)
            val tvCompassDir = root.findViewById<TextView>(R.id.wCompassDir)?.apply { setTextColor(secondaryColor) }

            if (weather == null) {
                tvCurTemp?.text = "--°"
                tvDesc?.text = "Chạm Làm mới"
                tvMinMax?.text = "↓--° ↑--° · "
                tvHumidity?.text = "--%"
                tvLoc?.text = "Chưa có thời tiết"
                ivCompass?.setImageBitmap(WidgetGraphicRenderer.renderWindCompassBitmap(135, 0f, isDark))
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
                        isDark
                    )
                )
                tvCompassDir?.text = WeatherParser.windDirectionVi(weather.windDirectionDeg)
            }

            // Phone Battery + Dynamic Colors
            val bat = DeviceStatusReader.readPhoneBattery(context)
            val batColor = WidgetColorPalette.batteryColor(bat.percent, isDark)
            val tempColor = WidgetColorPalette.temperatureColor(bat.tempCelsius, isDark)
            val chargeSuffix = if (bat.isCharging) " ⚡" else ""

            root.findViewById<ImageView>(R.id.wBatIcon)?.setColorFilter(batColor)
            root.findViewById<TextView>(R.id.wBatPercent)?.apply {
                text = "${bat.percent}%$chargeSuffix"
                setTextColor(batColor)
            }
            root.findViewById<ImageView>(R.id.wTempIcon)?.setColorFilter(tempColor)
            root.findViewById<TextView>(R.id.wBatTemp)?.apply {
                text = String.format(Locale.US, "%.1f°C", bat.tempCelsius)
                setTextColor(tempColor)
            }
            root.findViewById<ImageView>(R.id.wBatBar)?.setImageBitmap(
                WidgetGraphicRenderer.renderProgressBarBitmap(bat.percent, batColor, trackColor)
            )

            // Dedicated Always-Visible Headset Slot
            val hs = DeviceStatusReader.readHeadsetStatus(context)
            val hsPct = hs.effectivePercent()
            val hsColor = WidgetColorPalette.headsetColor(hs.connected, hsPct, isDark)

            root.findViewById<ImageView>(R.id.wHeadsetIcon)?.setColorFilter(hsColor)
            if (hs.connected) {
                root.findViewById<TextView>(R.id.wHeadsetName)?.apply {
                    text = hs.name
                    setTextColor(primaryColor)
                }
                root.findViewById<TextView>(R.id.wHeadsetBadge)?.apply {
                    text = hs.formatWidgetBadge()
                    setTextColor(hsColor)
                }
                root.findViewById<ImageView>(R.id.wHeadsetBar)?.setImageBitmap(
                    WidgetGraphicRenderer.renderProgressBarBitmap(hsPct ?: 100, hsColor, trackColor)
                )
            } else {
                root.findViewById<TextView>(R.id.wHeadsetName)?.apply {
                    text = "Tai nghe"
                    setTextColor(secondaryColor)
                }
                root.findViewById<TextView>(R.id.wHeadsetBadge)?.apply {
                    text = "Chưa KN"
                    setTextColor(secondaryColor)
                }
                root.findViewById<ImageView>(R.id.wHeadsetBar)?.setImageBitmap(
                    WidgetGraphicRenderer.renderProgressBarBitmap(0, hsColor, trackColor)
                )
            }

            // RAM & Storage + Dynamic Load Colors
            val mem = DeviceStatusReader.readSystemMemory(context)
            val ramColor = WidgetColorPalette.ramColor(mem.ramPercent, isDark)
            val storageColor = WidgetColorPalette.storageColor(mem.storagePercent, isDark)

            root.findViewById<TextView>(R.id.wRamTitle)?.apply {
                text = "RAM ${mem.ramPercent}%"
                setTextColor(ramColor)
            }
            root.findViewById<TextView>(R.id.wRamDetail)?.apply {
                text = mem.formatRamDetail()
                setTextColor(secondaryColor)
            }
            root.findViewById<ImageView>(R.id.wRamBar)?.setImageBitmap(
                WidgetGraphicRenderer.renderProgressBarBitmap(mem.ramPercent, ramColor, trackColor)
            )

            root.findViewById<TextView>(R.id.wStorageTitle)?.apply {
                text = "Bộ nhớ ${mem.storagePercent}%"
                setTextColor(storageColor)
            }
            root.findViewById<TextView>(R.id.wStorageDetail)?.apply {
                text = mem.formatStorageDetail()
                setTextColor(secondaryColor)
            }
            root.findViewById<ImageView>(R.id.wStorageBar)?.setImageBitmap(
                WidgetGraphicRenderer.renderProgressBarBitmap(mem.storagePercent, storageColor, trackColor)
            )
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
