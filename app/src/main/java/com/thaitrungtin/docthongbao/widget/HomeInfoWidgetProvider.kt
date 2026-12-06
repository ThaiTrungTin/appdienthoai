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
import android.view.View
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.RemoteViews
import android.widget.TextClock
import android.widget.TextView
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

        // Cache Bluetooth battery level broadcasts (Android system action)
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
            BluetoothDevice.ACTION_ACL_CONNECTED,
            BluetoothDevice.ACTION_ACL_DISCONNECTED,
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
        const val EXTRA_BT_BATTERY_LEVEL = "android.bluetooth.device.extra.BATTERY_LEVEL"

        private const val WEATHER_STALE_MS = 30 * 60 * 1000L
        private val bgExecutor = Executors.newSingleThreadExecutor()

        private val DAY_COL_IDS = intArrayOf(
            R.id.wDayCol0, R.id.wDayCol1, R.id.wDayCol2, R.id.wDayCol3,
            R.id.wDayCol4, R.id.wDayCol5, R.id.wDayCol6
        )
        private val DAY_NAME_IDS = intArrayOf(
            R.id.wDayName0, R.id.wDayName1, R.id.wDayName2, R.id.wDayName3,
            R.id.wDayName4, R.id.wDayName5, R.id.wDayName6
        )
        private val DAY_SOL_IDS = intArrayOf(
            R.id.wDaySol0, R.id.wDaySol1, R.id.wDaySol2, R.id.wDaySol3,
            R.id.wDaySol4, R.id.wDaySol5, R.id.wDaySol6
        )
        private val DAY_LUN_IDS = intArrayOf(
            R.id.wDayLun0, R.id.wDayLun1, R.id.wDayLun2, R.id.wDayLun3,
            R.id.wDayLun4, R.id.wDayLun5, R.id.wDayLun6
        )
        private val FC_DAY_IDS = intArrayOf(R.id.wFcDay0, R.id.wFcDay1, R.id.wFcDay2, R.id.wFcDay3)
        private val FC_ICON_IDS = intArrayOf(R.id.wFcIcon0, R.id.wFcIcon1, R.id.wFcIcon2, R.id.wFcIcon3)
        private val FC_RAIN_IDS = intArrayOf(R.id.wFcRain0, R.id.wFcRain1, R.id.wFcRain2, R.id.wFcRain3)
        private val FC_TEMP_IDS = intArrayOf(R.id.wFcTemp0, R.id.wFcTemp1, R.id.wFcTemp2, R.id.wFcTemp3)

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

        /**
         * Renders the exact same live widget data directly onto an in-app preview view
         * inside the dedicated Widget tab so the user sees live changes immediately.
         */
        fun bindViewPreview(context: Context, root: View) {
            val prefs = WidgetPrefs(context)
            val isDark = resolveIsDark(context, prefs.themeStyle)
            val rootBgRes = when (prefs.themeStyle) {
                WidgetThemeStyle.DARK -> R.drawable.bg_widget_dark
                WidgetThemeStyle.TRANSLUCENT -> R.drawable.bg_widget_translucent
                WidgetThemeStyle.AUTO -> if (isDark) R.drawable.bg_widget_dark else R.drawable.bg_widget_light
                WidgetThemeStyle.LIGHT -> R.drawable.bg_widget_light
            }
            val primaryColor = if (isDark) Color.parseColor("#F3F4F6") else Color.parseColor("#111827")
            val secondaryColor = if (isDark) Color.parseColor("#9CA3AF") else Color.parseColor("#6B7280")
            val pillBgRes = if (isDark) R.drawable.bg_widget_pill_dark else R.drawable.bg_widget_pill_light
            val footerBgRes = if (isDark) R.drawable.bg_widget_footer_dark else R.drawable.bg_widget_footer_light
            val todayBgRes = if (isDark) R.drawable.bg_widget_today_dark else R.drawable.bg_widget_today_light

            root.findViewById<View>(R.id.wRoot)?.setBackgroundResource(rootBgRes)
            root.findViewById<View>(R.id.wBatteryPill)?.setBackgroundResource(pillBgRes)
            root.findViewById<View>(R.id.wHeadsetPill)?.setBackgroundResource(pillBgRes)
            root.findViewById<View>(R.id.wForecastFooter)?.setBackgroundResource(footerBgRes)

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

            val hs = DeviceStatusReader.readHeadsetStatus(context)
            val hsPill = root.findViewById<View>(R.id.wHeadsetPill)
            if (hs.connected) {
                hsPill?.visibility = View.VISIBLE
                root.findViewById<TextView>(R.id.wHeadsetText)?.apply {
                    text = if (hs.batteryPercent != null) "${hs.name} · ${hs.batteryPercent}%" else hs.name
                    setTextColor(primaryColor)
                }
            } else {
                hsPill?.visibility = View.GONE
            }

            root.findViewById<TextClock>(R.id.wClockHour)?.setTextColor(primaryColor)
            root.findViewById<TextClock>(R.id.wClockMin)?.setTextColor(primaryColor)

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

            val monday = (today.clone() as Calendar).apply {
                val dow = get(Calendar.DAY_OF_WEEK)
                val daysFromMonday = if (dow == Calendar.SUNDAY) 6 else (dow - Calendar.MONDAY)
                add(Calendar.DAY_OF_MONTH, -daysFromMonday)
            }
            val weekLabels = arrayOf("T2", "T3", "T4", "T5", "T6", "T7", "CN")
            for (i in 0 until 7) {
                val cellCal = (monday.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, i) }
                val d = cellCal.get(Calendar.DAY_OF_MONTH)
                val m = cellCal.get(Calendar.MONTH) + 1
                val y = cellCal.get(Calendar.YEAR)
                val lun = VietnameseLunarCalendar.solarToLunar(d, m, y)
                val isToday = (d == todayDay && m == todayMonth && y == todayYear)

                root.findViewById<View>(DAY_COL_IDS[i])?.setBackgroundResource(
                    if (isToday) todayBgRes else android.R.color.transparent
                )
                root.findViewById<TextView>(DAY_NAME_IDS[i])?.apply {
                    text = weekLabels[i]
                    setTextColor(if (isToday) primaryColor else secondaryColor)
                }
                root.findViewById<TextView>(DAY_SOL_IDS[i])?.apply {
                    text = d.toString()
                    setTextColor(primaryColor)
                }
                root.findViewById<TextView>(DAY_LUN_IDS[i])?.apply {
                    text = lun.formatGridCell()
                    setTextColor(secondaryColor)
                }
            }

            val weather = prefs.loadWeather()
            val tvCurTemp = root.findViewById<TextView>(R.id.wCurTemp)?.apply { setTextColor(primaryColor) }
            val tvDesc = root.findViewById<TextView>(R.id.wWeatherDesc)?.apply { setTextColor(primaryColor) }
            val tvMinMax = root.findViewById<TextView>(R.id.wTempMinMax)?.apply { setTextColor(secondaryColor) }
            val tvRain = root.findViewById<TextView>(R.id.wRainProb)?.apply { setTextColor(secondaryColor) }
            val tvLoc = root.findViewById<TextView>(R.id.wLocation)?.apply { setTextColor(primaryColor) }
            val ivIcon = root.findViewById<ImageView>(R.id.wWeatherIcon)

            if (weather == null) {
                tvCurTemp?.text = "--°"
                tvDesc?.text = "Chạm Làm mới"
                tvMinMax?.text = "↓ --°  ↑ --°"
                tvRain?.text = "--%"
                tvLoc?.text = "Chưa có thời tiết"
                for (i in 0 until 4) {
                    val cal = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, i) }
                    root.findViewById<TextView>(FC_DAY_IDS[i])?.apply {
                        text = forecastDayTitle(i, cal.get(Calendar.DAY_OF_WEEK))
                        setTextColor(secondaryColor)
                    }
                    root.findViewById<TextView>(FC_RAIN_IDS[i])?.apply {
                        text = "--%"
                        setTextColor(secondaryColor)
                    }
                    root.findViewById<TextView>(FC_TEMP_IDS[i])?.apply {
                        text = "--°/--°"
                        setTextColor(primaryColor)
                    }
                }
            } else {
                ivIcon?.setImageResource(weatherDrawableRes(weather.currentCode))
                tvCurTemp?.text = "${weather.currentTemp}°"
                tvDesc?.text = WeatherParser.descriptionVi(weather.currentCode)
                tvLoc?.text = weather.locationName
                weather.days.firstOrNull()?.let { d0 ->
                    tvMinMax?.text = "↓ ${d0.minTemp}°  ↑ ${d0.maxTemp}°"
                    tvRain?.text = "${d0.rainProb}%"
                }
                for (i in 0 until 4) {
                    val cal = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, i) }
                    root.findViewById<TextView>(FC_DAY_IDS[i])?.apply {
                        text = forecastDayTitle(i, cal.get(Calendar.DAY_OF_WEEK))
                        setTextColor(secondaryColor)
                    }
                    val d = weather.days.getOrNull(i)
                    if (d != null) {
                        root.findViewById<ImageView>(FC_ICON_IDS[i])?.setImageResource(weatherDrawableRes(d.weatherCode))
                        root.findViewById<TextView>(FC_RAIN_IDS[i])?.apply {
                            text = "${d.rainProb}%"
                            setTextColor(secondaryColor)
                        }
                        root.findViewById<TextView>(FC_TEMP_IDS[i])?.apply {
                            text = "${d.minTemp}°/${d.maxTemp}°"
                            setTextColor(primaryColor)
                        }
                    }
                }
            }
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
            val rootBgRes = when (prefs.themeStyle) {
                WidgetThemeStyle.DARK -> R.drawable.bg_widget_dark
                WidgetThemeStyle.TRANSLUCENT -> R.drawable.bg_widget_translucent
                WidgetThemeStyle.AUTO -> if (isDark) R.drawable.bg_widget_dark else R.drawable.bg_widget_light
                WidgetThemeStyle.LIGHT -> R.drawable.bg_widget_light
            }
            val primaryColor = if (isDark) Color.parseColor("#F3F4F6") else Color.parseColor("#111827")
            val secondaryColor = if (isDark) Color.parseColor("#9CA3AF") else Color.parseColor("#6B7280")
            val pillBgRes = if (isDark) R.drawable.bg_widget_pill_dark else R.drawable.bg_widget_pill_light
            val footerBgRes = if (isDark) R.drawable.bg_widget_footer_dark else R.drawable.bg_widget_footer_light
            val todayBgRes = if (isDark) R.drawable.bg_widget_today_dark else R.drawable.bg_widget_today_light

            views.setInt(R.id.wRoot, "setBackgroundResource", rootBgRes)
            views.setInt(R.id.wBatteryPill, "setBackgroundResource", pillBgRes)
            views.setInt(R.id.wHeadsetPill, "setBackgroundResource", pillBgRes)
            views.setInt(R.id.wForecastFooter, "setBackgroundResource", footerBgRes)

            views.setTextColor(R.id.wBatPercent, primaryColor)
            views.setTextColor(R.id.wBatTemp, secondaryColor)
            views.setTextColor(R.id.wHeadsetText, primaryColor)
            views.setTextColor(R.id.wSolarDate, primaryColor)
            views.setTextColor(R.id.wLunarDate, secondaryColor)
            views.setTextColor(R.id.wClockHour, primaryColor)
            views.setTextColor(R.id.wClockMin, primaryColor)
            views.setTextColor(R.id.wCurTemp, primaryColor)
            views.setTextColor(R.id.wWeatherDesc, primaryColor)
            views.setTextColor(R.id.wTempMinMax, secondaryColor)
            views.setTextColor(R.id.wRainProb, secondaryColor)
            views.setTextColor(R.id.wLocation, primaryColor)

            // 1. Phone battery & temperature
            val bat = DeviceStatusReader.readPhoneBattery(context)
            val chargeSuffix = if (bat.isCharging) " ⚡" else ""
            views.setTextViewText(R.id.wBatPercent, "${bat.percent}%$chargeSuffix")
            views.setTextViewText(R.id.wBatTemp, String.format(Locale.US, "%.1f°C", bat.tempCelsius))
            views.setProgressBar(R.id.wBatProgress, 100, bat.percent, false)

            // 2. Universal connected Bluetooth / wired headset pill
            val hs = DeviceStatusReader.readHeadsetStatus(context)
            if (hs.connected) {
                views.setViewVisibility(R.id.wHeadsetPill, View.VISIBLE)
                val label = when {
                    hs.batteryPercent != null -> "${hs.name} · ${hs.batteryPercent}%"
                    else -> hs.name
                }
                views.setTextViewText(R.id.wHeadsetText, label)
            } else {
                views.setViewVisibility(R.id.wHeadsetPill, View.GONE)
            }

            // 3. Solar + Vietnamese Lunar Date & 7-Day Week Strip (T2 -> CN)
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

            // Find Monday of current week
            val monday = (today.clone() as Calendar).apply {
                val dow = get(Calendar.DAY_OF_WEEK)
                val daysFromMonday = if (dow == Calendar.SUNDAY) 6 else (dow - Calendar.MONDAY)
                add(Calendar.DAY_OF_MONTH, -daysFromMonday)
            }
            val weekLabels = arrayOf("T2", "T3", "T4", "T5", "T6", "T7", "CN")
            for (i in 0 until 7) {
                val cellCal = (monday.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, i) }
                val d = cellCal.get(Calendar.DAY_OF_MONTH)
                val m = cellCal.get(Calendar.MONTH) + 1
                val y = cellCal.get(Calendar.YEAR)
                val lun = VietnameseLunarCalendar.solarToLunar(d, m, y)
                val isToday = (d == todayDay && m == todayMonth && y == todayYear)

                views.setTextViewText(DAY_NAME_IDS[i], weekLabels[i])
                views.setTextViewText(DAY_SOL_IDS[i], d.toString())
                views.setTextViewText(DAY_LUN_IDS[i], lun.formatGridCell())
                views.setTextColor(DAY_NAME_IDS[i], if (isToday) primaryColor else secondaryColor)
                views.setTextColor(DAY_SOL_IDS[i], primaryColor)
                views.setTextColor(DAY_LUN_IDS[i], secondaryColor)
                views.setInt(
                    DAY_COL_IDS[i],
                    "setBackgroundResource",
                    if (isToday) todayBgRes else android.R.color.transparent
                )
            }

            // 4. Weather + 4-Day Forecast
            bindWeather(views, prefs.loadWeather(), today, primaryColor, secondaryColor)

            // 5. Tap actions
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
            views.setOnClickPendingIntent(R.id.wLeftArea, openPi)
            views.setOnClickPendingIntent(R.id.wClockArea, openPi)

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
            views.setOnClickPendingIntent(R.id.wForecastFooter, refreshPi)

            return views
        }

        private fun bindWeather(
            views: RemoteViews,
            weather: WeatherSnapshot?,
            today: Calendar,
            primaryColor: Int,
            secondaryColor: Int
        ) {
            if (weather == null) {
                views.setTextViewText(R.id.wCurTemp, "--°")
                views.setTextViewText(R.id.wWeatherDesc, "Chạm để tải")
                views.setTextViewText(R.id.wTempMinMax, "↓ --°  ↑ --°")
                views.setTextViewText(R.id.wRainProb, "--%")
                views.setTextViewText(R.id.wLocation, "Chưa có thời tiết")
                for (i in 0 until 4) {
                    val cal = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, i) }
                    views.setTextViewText(FC_DAY_IDS[i], forecastDayTitle(i, cal.get(Calendar.DAY_OF_WEEK)))
                    views.setTextColor(FC_DAY_IDS[i], secondaryColor)
                    views.setTextColor(FC_RAIN_IDS[i], secondaryColor)
                    views.setTextColor(FC_TEMP_IDS[i], primaryColor)
                }
                return
            }

            views.setImageViewResource(R.id.wWeatherIcon, weatherDrawableRes(weather.currentCode))
            views.setTextViewText(R.id.wCurTemp, "${weather.currentTemp}°")
            views.setTextViewText(R.id.wWeatherDesc, WeatherParser.descriptionVi(weather.currentCode))
            views.setTextViewText(R.id.wLocation, weather.locationName)

            val firstDay = weather.days.firstOrNull()
            if (firstDay != null) {
                views.setTextViewText(R.id.wTempMinMax, "↓ ${firstDay.minTemp}°  ↑ ${firstDay.maxTemp}°")
                views.setTextViewText(R.id.wRainProb, "${firstDay.rainProb}%")
            }

            for (i in 0 until 4) {
                val cal = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, i) }
                views.setTextViewText(FC_DAY_IDS[i], forecastDayTitle(i, cal.get(Calendar.DAY_OF_WEEK)))
                views.setTextColor(FC_DAY_IDS[i], secondaryColor)
                views.setTextColor(FC_RAIN_IDS[i], secondaryColor)
                views.setTextColor(FC_TEMP_IDS[i], primaryColor)

                val day = weather.days.getOrNull(i)
                if (day != null) {
                    views.setImageViewResource(FC_ICON_IDS[i], weatherDrawableRes(day.weatherCode))
                    views.setTextViewText(FC_RAIN_IDS[i], "${day.rainProb}%")
                    views.setTextViewText(FC_TEMP_IDS[i], "${day.minTemp}°/${day.maxTemp}°")
                }
            }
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

        fun weatherDrawableRes(code: Int): Int = when (WeatherParser.iconType(code)) {
            WeatherIconType.CLEAR -> R.drawable.ic_weather_clear
            WeatherIconType.PARTLY_CLOUDY -> R.drawable.ic_weather_partly
            WeatherIconType.CLOUDY -> R.drawable.ic_weather_cloudy
            WeatherIconType.FOG -> R.drawable.ic_weather_fog
            WeatherIconType.DRIZZLE -> R.drawable.ic_weather_drizzle
            WeatherIconType.RAIN -> R.drawable.ic_weather_rain
            WeatherIconType.STORM -> R.drawable.ic_weather_storm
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

        private fun forecastDayTitle(offset: Int, calDayOfWeek: Int): String {
            if (offset == 0) return "HÔM NAY"
            return when (calDayOfWeek) {
                Calendar.MONDAY -> "THỨ 2"
                Calendar.TUESDAY -> "THỨ 3"
                Calendar.WEDNESDAY -> "THỨ 4"
                Calendar.THURSDAY -> "THỨ 5"
                Calendar.FRIDAY -> "THỨ 6"
                Calendar.SATURDAY -> "THỨ 7"
                else -> "CN"
            }
        }
    }
}
