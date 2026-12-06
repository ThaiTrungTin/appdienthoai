package com.thaitrungtin.docthongbao.widget

import android.app.PendingIntent
import android.app.WallpaperColors
import android.app.WallpaperManager
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.storage.StorageManager
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.Settings
import android.view.View
import android.widget.ImageView
import android.widget.RemoteViews
import android.widget.TextClock
import android.widget.TextView
import android.widget.Toast
import android.widget.ViewFlipper
import com.thaitrungtin.docthongbao.R
import com.thaitrungtin.docthongbao.core.DeviceCalendarReader
import com.thaitrungtin.docthongbao.core.DeviceStatusReader
import com.thaitrungtin.docthongbao.core.HeadsetStatus
import com.thaitrungtin.docthongbao.core.HyperIslandBridge
import com.thaitrungtin.docthongbao.core.MediaPlaybackSnapshot
import com.thaitrungtin.docthongbao.core.MediaSessionBridge
import com.thaitrungtin.docthongbao.core.PhoneBatteryStatus
import com.thaitrungtin.docthongbao.core.RamBoostHelper
import com.thaitrungtin.docthongbao.core.SystemMemoryStatus
import com.thaitrungtin.docthongbao.core.TimeOfDaySlot
import com.thaitrungtin.docthongbao.core.UnreadNotifStore
import com.thaitrungtin.docthongbao.core.VietnameseLunarCalendar
import com.thaitrungtin.docthongbao.core.WeatherClient
import com.thaitrungtin.docthongbao.core.WeatherIconType
import com.thaitrungtin.docthongbao.core.WeatherParser
import com.thaitrungtin.docthongbao.core.WidgetColorPalette
import com.thaitrungtin.docthongbao.data.WeatherSnapshot
import com.thaitrungtin.docthongbao.data.WidgetLayoutStyle
import com.thaitrungtin.docthongbao.data.WidgetPrefs
import com.thaitrungtin.docthongbao.data.WidgetThemeStyle
import com.thaitrungtin.docthongbao.service.NotificationReaderService
import com.thaitrungtin.docthongbao.ui.AudioOutputPopupActivity
import com.thaitrungtin.docthongbao.ui.MediaPopupActivity
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.Executors

data class ResolvedWidgetTheme(
    val isDark: Boolean,
    val rootBgRes: Int,
    val pillBgRes: Int,
    val primaryColor: Int,
    val secondaryColor: Int,
    val trackColor: Int,
    val expandedCardBgRes: Int = rootBgRes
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
            HyperIslandBridge.ACTION_DISMISS_UNREAD -> {
                val pkg = intent.getStringExtra(HyperIslandBridge.EXTRA_DISMISS_PKG)
                if (!pkg.isNullOrBlank()) {
                    val keys = UnreadNotifStore.dismissApp(pkg)
                    NotificationReaderService.cancelNotificationsByKeys(keys)
                    HyperIslandBridge.syncNow(context.applicationContext)
                }
            }
            ACTION_BOOST_RAM -> {
                val appCtx = context.applicationContext
                val pending = goAsync()
                bgExecutor.execute {
                    try {
                        val activeMusicPkg = MediaSessionBridge.activeMediaPackage(appCtx)
                        val result = RamBoostHelper.boostNow(
                            appCtx,
                            protectedPackages = setOfNotNull(activeMusicPkg)
                        )
                        val freedLabel = RamBoostHelper.formatFreedMemory(result.freedBytes)
                        ramBoostBadgeText = if (freedLabel.isNotEmpty()) "+$freedLabel" else "Đã tối ưu"
                        ramBoostUntilElapsedMs = SystemClock.elapsedRealtime() + 2_600L
                        updateNow(appCtx)

                        val toastMsg = if (freedLabel.isNotEmpty()) {
                            "Đã tăng tốc · Giải phóng $freedLabel RAM"
                        } else {
                            String.format(Locale.US, "RAM đã tối ưu · Còn trống %.1f GB", result.availAfterGb)
                        }
                        mainHandler.post {
                            Toast.makeText(appCtx, toastMsg, Toast.LENGTH_SHORT).show()
                        }
                        mainHandler.postDelayed({
                            updateNow(appCtx)
                        }, 2_700L)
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
        const val ACTION_BOOST_RAM = "com.thaitrungtin.docthongbao.widget.BOOST_RAM"
        const val ACTION_BT_BATTERY_LEVEL_CHANGED = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
        const val ACTION_BT_METADATA_CHANGED = "android.bluetooth.device.action.METADATA_CHANGED"
        const val EXTRA_BT_BATTERY_LEVEL = "android.bluetooth.device.extra.BATTERY_LEVEL"

        private const val WEATHER_STALE_MS = 15 * 60 * 1000L
        private val bgExecutor = Executors.newSingleThreadExecutor()
        private val mainHandler = Handler(Looper.getMainLooper())

        @Volatile
        private var ramBoostUntilElapsedMs = 0L

        @Volatile
        private var ramBoostBadgeText: String? = null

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

        private val KNOWN_CALENDAR_PACKAGES = arrayOf(
            "com.android.calendar",
            "com.xiaomi.calendar",
            "com.google.android.calendar",
            "com.samsung.android.calendar",
            "com.coloros.calendar",
            "com.oplus.calendar",
            "com.bbk.calendar",
            "com.huawei.calendar"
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

        private fun isIntentLaunchable(pm: PackageManager, intent: Intent): Boolean {
            val info = runCatching { pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY) }
                .getOrNull()?.activityInfo ?: return false
            return info.exported && info.permission == null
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

        fun resolveCalendarAppIntent(context: Context): Intent {
            val pm = context.packageManager
            for (pkg in KNOWN_CALENDAR_PACKAGES) {
                val launch = runCatching { pm.getLaunchIntentForPackage(pkg) }.getOrNull()
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    return launch
                }
            }
            val uri = CalendarContract.CONTENT_URI.buildUpon()
                .appendPath("time")
                .appendPath(System.currentTimeMillis().toString())
                .build()
            return Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        fun resolveBatterySettingsIntent(context: Context): Intent {
            val pm = context.packageManager
            val candidates = listOf(
                Intent(Intent.ACTION_POWER_USAGE_SUMMARY),
                Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS),
                Intent(Settings.ACTION_SETTINGS)
            )
            for (c in candidates) {
                c.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (isIntentLaunchable(pm, c)) return c
            }
            return Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        fun resolveBluetoothSettingsIntent(): Intent =
            Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        fun resolveStorageCleanIntent(context: Context): Intent {
            val pm = context.packageManager
            val directCandidates = listOf(
                Intent("miui.intent.action.GARBAGE_CLEANUP"),
                Intent("com.miui.cleanmaster.action.CLEAN"),
                Intent("miui.intent.action.GARBAGE_DEEPCLEAN")
            )
            for (c in directCandidates) {
                c.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (isIntentLaunchable(pm, c)) return c
            }

            val cleanerLaunch = runCatching { pm.getLaunchIntentForPackage("com.miui.cleanmaster") }.getOrNull()
            if (cleanerLaunch != null) {
                cleanerLaunch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                return cleanerLaunch
            }

            val manageStorage = Intent(StorageManager.ACTION_MANAGE_STORAGE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (isIntentLaunchable(pm, manageStorage)) return manageStorage

            return Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        private fun activeRamBoostFeedback(): String? {
            return if (SystemClock.elapsedRealtime() < ramBoostUntilElapsedMs) {
                ramBoostBadgeText
            } else {
                null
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

        fun isWallpaperLight(context: Context, which: Int = WallpaperManager.FLAG_SYSTEM): Boolean? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) return null
            val colors = runCatching {
                WallpaperManager.getInstance(context).getWallpaperColors(which)
            }.getOrNull() ?: return null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val hints = colors.colorHints
                if ((hints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT) != 0) return true
                if ((hints and WallpaperColors.HINT_SUPPORTS_DARK_THEME) != 0) return false
            }
            val pLum = colors.primaryColor.luminance()
            val sLum = colors.secondaryColor?.luminance() ?: pLum
            return (pLum * 0.65f + sLum * 0.35f) >= 0.52f
        }

        internal fun resolveLockscreenTheme(
            context: Context,
            style: WidgetThemeStyle,
            now: Calendar
        ): ResolvedWidgetTheme {
            if (style == WidgetThemeStyle.TRANSPARENT) {
                // Inspect the Lockscreen wallpaper separately (FLAG_LOCK -> fallback FLAG_SYSTEM -> dark default)
                val lockLight = isWallpaperLight(context, WallpaperManager.FLAG_LOCK)
                    ?: isWallpaperLight(context, WallpaperManager.FLAG_SYSTEM)
                    ?: false
                val isDark = !lockLight
                return if (isDark) {
                    ResolvedWidgetTheme(
                        isDark = true,
                        rootBgRes = R.drawable.bg_widget_transparent_dark,
                        pillBgRes = R.drawable.bg_widget_pill_trans_dark,
                        primaryColor = Color.parseColor("#F8FAFC"),
                        secondaryColor = Color.parseColor("#E2E8F0"),
                        trackColor = WidgetColorPalette.trackColor(true),
                        expandedCardBgRes = R.drawable.bg_island_glass_dark
                    )
                } else {
                    ResolvedWidgetTheme(
                        isDark = false,
                        rootBgRes = R.drawable.bg_widget_transparent_light,
                        pillBgRes = R.drawable.bg_widget_pill_trans_light,
                        primaryColor = Color.parseColor("#0F172A"),
                        secondaryColor = Color.parseColor("#334155"),
                        trackColor = WidgetColorPalette.trackColor(false),
                        expandedCardBgRes = R.drawable.bg_island_glass_light
                    )
                }
            }
            return resolveTheme(context, style, now)
        }

        internal fun resolveTheme(context: Context, style: WidgetThemeStyle, now: Calendar): ResolvedWidgetTheme {
            val sysDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            if (style == WidgetThemeStyle.TRANSPARENT) {
                val wallpaperLight = isWallpaperLight(context) ?: !sysDark
                val isDark = !wallpaperLight
                return if (isDark) {
                    ResolvedWidgetTheme(
                        isDark = true,
                        rootBgRes = R.drawable.bg_widget_transparent_dark,
                        pillBgRes = R.drawable.bg_widget_pill_trans_dark,
                        primaryColor = Color.parseColor("#F8FAFC"),
                        secondaryColor = Color.parseColor("#E2E8F0"),
                        trackColor = WidgetColorPalette.trackColor(true),
                        expandedCardBgRes = R.drawable.bg_island_glass_dark
                    )
                } else {
                    ResolvedWidgetTheme(
                        isDark = false,
                        rootBgRes = R.drawable.bg_widget_transparent_light,
                        pillBgRes = R.drawable.bg_widget_pill_trans_light,
                        primaryColor = Color.parseColor("#0F172A"),
                        secondaryColor = Color.parseColor("#334155"),
                        trackColor = WidgetColorPalette.trackColor(false),
                        expandedCardBgRes = R.drawable.bg_island_glass_light
                    )
                }
            }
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
                WidgetThemeStyle.TRANSPARENT -> Triple(
                    true, R.drawable.bg_widget_transparent_dark, R.drawable.bg_widget_pill_trans_dark
                )
            }
            val primary = if (isDark) Color.parseColor("#F3F4F6") else Color.parseColor("#111827")
            val secondary = if (isDark) Color.parseColor("#CBD5E1") else Color.parseColor("#4B5563")
            val track = WidgetColorPalette.trackColor(isDark)
            return ResolvedWidgetTheme(isDark, rootBgRes, pillBgRes, primary, secondary, track, rootBgRes)
        }

        private fun buildRemoteViews(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_home_info)
            val prefs = WidgetPrefs(context)
            val today = Calendar.getInstance()
            val theme = resolveTheme(context, prefs.themeStyle, today)
            val layoutStyle = prefs.layoutStyle

            views.setInt(R.id.wRoot, "setBackgroundResource", theme.rootBgRes)
            views.setInt(R.id.wCompassPill, "setBackgroundResource", theme.pillBgRes)
            views.setInt(R.id.wMusicPill, "setBackgroundResource", theme.pillBgRes)

            views.setTextColor(R.id.wClockTime, theme.primaryColor)
            views.setTextColor(R.id.wClockSeconds, theme.secondaryColor)
            views.setTextColor(R.id.wSolarDate, theme.primaryColor)
            views.setTextColor(R.id.wLunarDate, theme.secondaryColor)
            views.setTextColor(R.id.wCurTemp, theme.primaryColor)
            views.setTextColor(R.id.wWeatherDesc, theme.primaryColor)
            views.setTextColor(R.id.wTempMinMax, theme.secondaryColor)
            views.setTextColor(R.id.wHumidity, theme.secondaryColor)
            views.setTextColor(R.id.wLocation, theme.primaryColor)
            views.setTextColor(R.id.wCompassDir, theme.secondaryColor)

            // 1. Today Solar + Lunar Date + Continuous Vertical Flip to Today's Holiday/Birthday/Countdown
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

            val calHighlight = DeviceCalendarReader.readTodayHighlight(context, today)
            val eventHeaderColor = if (calHighlight.isToday) {
                if (theme.isDark) WidgetColorPalette.AMBER_DARK else WidgetColorPalette.AMBER_LIGHT
            } else {
                if (theme.isDark) WidgetColorPalette.SKY_DARK else WidgetColorPalette.SKY_LIGHT
            }
            views.setTextColor(R.id.wEventHeader, eventHeaderColor)
            views.setTextViewText(R.id.wEventHeader, calHighlight.header)
            views.setTextColor(R.id.wEventTitle, theme.primaryColor)
            views.setTextViewText(R.id.wEventTitle, calHighlight.title)

            // 2. Animated Day/Night Weather + Right Slot (Active Music Tile OR Wind Compass)
            val mediaSnap = MediaSessionBridge.readSnapshot(context)
            bindWeatherAndRightSlotRemoteViews(views, prefs.loadWeather(), mediaSnap, today, theme.isDark)

            // 3. Bottom Metrics (render ONLY the active layout style)
            val bat = DeviceStatusReader.readPhoneBattery(context)
            val hs = DeviceStatusReader.readHeadsetStatus(context)
            val mem = DeviceStatusReader.readSystemMemory(context)
            val boostBadge = activeRamBoostFeedback()

            views.setViewVisibility(R.id.wSectionHybrid, if (layoutStyle == WidgetLayoutStyle.HYBRID) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.wSectionRings, if (layoutStyle == WidgetLayoutStyle.RINGS) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.wSectionBars, if (layoutStyle == WidgetLayoutStyle.BARS) View.VISIBLE else View.GONE)

            when (layoutStyle) {
                WidgetLayoutStyle.HYBRID -> bindHybridRemoteViews(views, theme, bat, hs, mem, boostBadge)
                WidgetLayoutStyle.RINGS -> bindRingsRemoteViews(views, theme, bat, hs, mem, boostBadge)
                WidgetLayoutStyle.BARS -> bindBarsRemoteViews(views, theme, bat, hs, mem, boostBadge)
            }

            // 4. Dedicated 1-tap actions (NEVER opens MainActivity of Đọc Thông Báo from any widget tap!)
            val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

            // Clock -> Clock App
            views.setOnClickPendingIntent(
                R.id.wClockArea,
                PendingIntent.getActivity(context, 3003, resolveClockAppIntent(context), piFlags)
            )

            // Solar/Lunar Date -> Calendar App
            views.setOnClickPendingIntent(
                R.id.wDateArea,
                PendingIntent.getActivity(context, 3006, resolveCalendarAppIntent(context), piFlags)
            )

            // Weather -> Refresh now
            val refreshIntent = Intent(context, HomeInfoWidgetProvider::class.java).apply {
                action = ACTION_REFRESH_WEATHER
            }
            val refreshPi = PendingIntent.getBroadcast(context, 3002, refreshIntent, piFlags)
            views.setOnClickPendingIntent(R.id.wWeatherArea, refreshPi)

            // Compass -> Weather App
            val weatherAppIntent = resolveWeatherAppIntent(context)
            views.setOnClickPendingIntent(
                R.id.wCompassPill,
                if (weatherAppIntent != null) {
                    PendingIntent.getActivity(context, 3004, weatherAppIntent, piFlags)
                } else {
                    refreshPi
                }
            )

            // Music Tile -> Floating Media Controller Popup
            val mediaPopupIntent = Intent(context, MediaPopupActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            views.setOnClickPendingIntent(
                R.id.wMusicPill,
                PendingIntent.getActivity(context, 3005, mediaPopupIntent, piFlags)
            )

            // Pin -> Battery Settings | Tai nghe -> Audio Output Switcher Popup | Bộ nhớ -> Storage Cleaner | RAM -> 1-Tap Boost
            val batPi = PendingIntent.getActivity(context, 3011, resolveBatterySettingsIntent(context), piFlags)
            val audioOutputIntent = Intent(context, AudioOutputPopupActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val audioOutputPi = PendingIntent.getActivity(context, 3012, audioOutputIntent, piFlags)
            val ramBoostIntent = Intent(context, HomeInfoWidgetProvider::class.java).apply {
                action = ACTION_BOOST_RAM
            }
            val ramBoostPi = PendingIntent.getBroadcast(context, 3013, ramBoostIntent, piFlags)
            val storagePi = PendingIntent.getActivity(context, 3014, resolveStorageCleanIntent(context), piFlags)

            when (layoutStyle) {
                WidgetLayoutStyle.HYBRID -> {
                    views.setOnClickPendingIntent(R.id.wHybBatArea, batPi)
                    views.setOnClickPendingIntent(R.id.wHybHsArea, audioOutputPi)
                    views.setOnClickPendingIntent(R.id.wHybStoragePill, storagePi)
                    views.setOnClickPendingIntent(R.id.wHybRamPill, ramBoostPi)
                }
                WidgetLayoutStyle.RINGS -> {
                    views.setOnClickPendingIntent(R.id.wRingBatArea, batPi)
                    views.setOnClickPendingIntent(R.id.wRingHsArea, audioOutputPi)
                    views.setOnClickPendingIntent(R.id.wRingStorageArea, storagePi)
                    views.setOnClickPendingIntent(R.id.wRingRamArea, ramBoostPi)
                }
                WidgetLayoutStyle.BARS -> {
                    views.setOnClickPendingIntent(R.id.wBatteryPill, batPi)
                    views.setOnClickPendingIntent(R.id.wHeadsetPill, audioOutputPi)
                    views.setOnClickPendingIntent(R.id.wStoragePill, storagePi)
                    views.setOnClickPendingIntent(R.id.wRamPill, ramBoostPi)
                }
            }

            return views
        }

        private fun bindWeatherAndRightSlotRemoteViews(
            views: RemoteViews,
            weather: WeatherSnapshot?,
            media: MediaPlaybackSnapshot?,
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
            } else {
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
            }

            if (media != null) {
                views.setViewVisibility(R.id.wCompassPill, View.GONE)
                views.setViewVisibility(R.id.wMusicPill, View.VISIBLE)
                views.setImageViewBitmap(
                    R.id.wMusicArt,
                    WidgetGraphicRenderer.renderRoundedArtworkBitmap(
                        source = media.artwork,
                        sizePx = 112,
                        cornerRadiusPx = 22f,
                        isDark = isDark
                    )
                )
                views.setViewVisibility(R.id.wMusicEqFlipper, if (media.isPlaying) View.VISIBLE else View.GONE)
                views.setViewVisibility(R.id.wMusicEqPaused, if (media.isPlaying) View.GONE else View.VISIBLE)
            } else {
                views.setViewVisibility(R.id.wMusicPill, View.GONE)
                views.setViewVisibility(R.id.wCompassPill, View.VISIBLE)
                if (weather == null) {
                    views.setImageViewBitmap(
                        R.id.wCompassDial,
                        WidgetGraphicRenderer.renderWindCompassBitmap(135, 0f, isDark)
                    )
                    views.setTextViewText(R.id.wCompassDir, "La bàn")
                } else {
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
            }
        }

        private fun bindHybridRemoteViews(
            views: RemoteViews,
            theme: ResolvedWidgetTheme,
            bat: PhoneBatteryStatus,
            hs: HeadsetStatus,
            mem: SystemMemoryStatus,
            boostBadge: String?
        ) {
            views.setInt(R.id.wHybridLeftCard, "setBackgroundResource", theme.pillBgRes)
            views.setInt(R.id.wHybStoragePill, "setBackgroundResource", theme.pillBgRes)
            views.setInt(R.id.wHybRamPill, "setBackgroundResource", theme.pillBgRes)

            val batColor = WidgetColorPalette.batteryColor(bat.percent, theme.isDark)
            val tempColor = WidgetColorPalette.temperatureColor(bat.tempCelsius, theme.isDark)
            val powerColor = WidgetColorPalette.chargingPowerColor(bat.chargingWatts, theme.isDark)

            views.setImageViewBitmap(
                R.id.wHybBatRing,
                WidgetGraphicRenderer.renderCircularGaugeBitmap(
                    percent = bat.percent,
                    valueText = "${bat.percent}%",
                    iconType = GaugeIconType.PHONE,
                    accentColor = batColor,
                    trackColor = theme.trackColor,
                    isDark = theme.isDark,
                    isCharging = bat.isCharging,
                    chargingBoltColor = powerColor
                )
            )
            views.setInt(R.id.wHybTempIcon, "setColorFilter", tempColor)
            views.setTextColor(R.id.wHybBatTemp, tempColor)
            views.setTextViewText(
                R.id.wHybBatTemp,
                if (bat.isCharging && bat.chargingWatts != null) {
                    String.format(Locale.US, "%.1f°", bat.tempCelsius)
                } else {
                    String.format(Locale.US, "%.1f°C", bat.tempCelsius)
                }
            )
            if (bat.isCharging) {
                views.setViewVisibility(R.id.wHybChargeGroup, View.VISIBLE)
                views.setInt(R.id.wHybBoltIcon, "setColorFilter", powerColor)
                views.setTextColor(R.id.wHybWatts, powerColor)
                views.setTextViewText(R.id.wHybWatts, bat.chargingWatts?.let { "${it}W" }.orEmpty())
            } else {
                views.setViewVisibility(R.id.wHybChargeGroup, View.GONE)
            }

            val hsPct = hs.effectivePercent()
            val hsColor = WidgetColorPalette.headsetColor(hs.connected, hsPct, theme.isDark)
            views.setImageViewBitmap(
                R.id.wHybHsRing,
                WidgetGraphicRenderer.renderCircularGaugeBitmap(
                    percent = if (hs.connected) (hsPct ?: 100) else 0,
                    valueText = if (!hs.connected) "--" else (hsPct?.let { "$it%" } ?: "Bật"),
                    iconType = if (hs.connected) GaugeIconType.HEADSET else GaugeIconType.HEADSET_OFF,
                    accentColor = hsColor,
                    trackColor = theme.trackColor,
                    isDark = theme.isDark
                )
            )
            if (hs.connected) {
                views.setViewVisibility(R.id.wHybHsOffIcon, View.GONE)
                views.setViewVisibility(R.id.wHybHsSub, View.VISIBLE)
                views.setTextColor(R.id.wHybHsSub, theme.primaryColor)
                views.setTextViewText(R.id.wHybHsSub, formatHeadsetRingSublabel(hs))
            } else {
                views.setViewVisibility(R.id.wHybHsSub, View.GONE)
                views.setViewVisibility(R.id.wHybHsOffIcon, View.VISIBLE)
                views.setInt(R.id.wHybHsOffIcon, "setColorFilter", hsColor)
            }

            // Storage ON TOP
            val stColor = WidgetColorPalette.storageColor(mem.storagePercent, theme.isDark)
            views.setInt(R.id.wHybStorageIcon, "setColorFilter", stColor)
            views.setTextColor(R.id.wHybStorageTitle, stColor)
            views.setTextViewText(R.id.wHybStorageTitle, "Bộ nhớ ${mem.storagePercent}%")
            views.setTextColor(R.id.wHybStorageDetail, theme.secondaryColor)
            views.setTextViewText(R.id.wHybStorageDetail, mem.formatStorageDetail())
            views.setImageViewBitmap(
                R.id.wHybStorageBar,
                WidgetGraphicRenderer.renderProgressBarBitmap(mem.storagePercent, stColor, theme.trackColor)
            )

            // RAM Boost ON BOTTOM
            val ramColor = if (boostBadge != null) {
                if (theme.isDark) WidgetColorPalette.GREEN_DARK else WidgetColorPalette.GREEN_LIGHT
            } else {
                WidgetColorPalette.ramColor(mem.ramPercent, theme.isDark)
            }
            views.setInt(R.id.wHybRamIcon, "setColorFilter", ramColor)
            views.setTextColor(R.id.wHybRamTitle, ramColor)
            views.setTextViewText(
                R.id.wHybRamTitle,
                if (boostBadge != null) "Tăng tốc" else "RAM ${mem.ramPercent}%"
            )
            views.setTextColor(R.id.wHybRamDetail, if (boostBadge != null) ramColor else theme.secondaryColor)
            views.setTextViewText(R.id.wHybRamDetail, boostBadge ?: mem.formatRamDetail())
            views.setImageViewBitmap(
                R.id.wHybRamBar,
                WidgetGraphicRenderer.renderProgressBarBitmap(mem.ramPercent, ramColor, theme.trackColor)
            )
        }

        private fun bindRingsRemoteViews(
            views: RemoteViews,
            theme: ResolvedWidgetTheme,
            bat: PhoneBatteryStatus,
            hs: HeadsetStatus,
            mem: SystemMemoryStatus,
            boostBadge: String?
        ) {
            views.setInt(R.id.wSectionRings, "setBackgroundResource", theme.pillBgRes)

            val batColor = WidgetColorPalette.batteryColor(bat.percent, theme.isDark)
            val tempColor = WidgetColorPalette.temperatureColor(bat.tempCelsius, theme.isDark)
            val powerColor = WidgetColorPalette.chargingPowerColor(bat.chargingWatts, theme.isDark)

            views.setImageViewBitmap(
                R.id.wRingBat,
                WidgetGraphicRenderer.renderCircularGaugeBitmap(
                    percent = bat.percent,
                    valueText = "${bat.percent}%",
                    iconType = GaugeIconType.PHONE,
                    accentColor = batColor,
                    trackColor = theme.trackColor,
                    isDark = theme.isDark,
                    isCharging = bat.isCharging,
                    chargingBoltColor = powerColor
                )
            )
            views.setInt(R.id.wRingTempIcon, "setColorFilter", tempColor)
            views.setTextColor(R.id.wRingBatTemp, tempColor)
            views.setTextViewText(
                R.id.wRingBatTemp,
                if (bat.isCharging && bat.chargingWatts != null) {
                    String.format(Locale.US, "%.1f°", bat.tempCelsius)
                } else {
                    String.format(Locale.US, "%.1f°C", bat.tempCelsius)
                }
            )
            if (bat.isCharging) {
                views.setViewVisibility(R.id.wRingChargeGroup, View.VISIBLE)
                views.setInt(R.id.wRingBoltIcon, "setColorFilter", powerColor)
                views.setTextColor(R.id.wRingWatts, powerColor)
                views.setTextViewText(R.id.wRingWatts, bat.chargingWatts?.let { "${it}W" }.orEmpty())
            } else {
                views.setViewVisibility(R.id.wRingChargeGroup, View.GONE)
            }

            val hsPct = hs.effectivePercent()
            val hsColor = WidgetColorPalette.headsetColor(hs.connected, hsPct, theme.isDark)
            views.setImageViewBitmap(
                R.id.wRingHs,
                WidgetGraphicRenderer.renderCircularGaugeBitmap(
                    percent = if (hs.connected) (hsPct ?: 100) else 0,
                    valueText = if (!hs.connected) "--" else (hsPct?.let { "$it%" } ?: "Bật"),
                    iconType = if (hs.connected) GaugeIconType.HEADSET else GaugeIconType.HEADSET_OFF,
                    accentColor = hsColor,
                    trackColor = theme.trackColor,
                    isDark = theme.isDark
                )
            )
            if (hs.connected) {
                views.setViewVisibility(R.id.wRingHsOffIcon, View.GONE)
                views.setViewVisibility(R.id.wRingHsSub, View.VISIBLE)
                views.setTextColor(R.id.wRingHsSub, theme.primaryColor)
                views.setTextViewText(R.id.wRingHsSub, formatHeadsetRingSublabel(hs))
            } else {
                views.setViewVisibility(R.id.wRingHsSub, View.GONE)
                views.setViewVisibility(R.id.wRingHsOffIcon, View.VISIBLE)
                views.setInt(R.id.wRingHsOffIcon, "setColorFilter", hsColor)
            }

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

            val ramColor = if (boostBadge != null) {
                if (theme.isDark) WidgetColorPalette.GREEN_DARK else WidgetColorPalette.GREEN_LIGHT
            } else {
                WidgetColorPalette.ramColor(mem.ramPercent, theme.isDark)
            }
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
            views.setTextColor(R.id.wRingRamSub, if (boostBadge != null) ramColor else theme.secondaryColor)
            views.setTextViewText(
                R.id.wRingRamSub,
                boostBadge ?: String.format(Locale.US, "%.1f/%.0fG", mem.ramUsedGb, mem.ramTotalGb)
            )
        }

        private fun bindBarsRemoteViews(
            views: RemoteViews,
            theme: ResolvedWidgetTheme,
            bat: PhoneBatteryStatus,
            hs: HeadsetStatus,
            mem: SystemMemoryStatus,
            boostBadge: String?
        ) {
            views.setInt(R.id.wBatteryPill, "setBackgroundResource", theme.pillBgRes)
            views.setInt(R.id.wHeadsetPill, "setBackgroundResource", theme.pillBgRes)
            views.setInt(R.id.wStoragePill, "setBackgroundResource", theme.pillBgRes)
            views.setInt(R.id.wRamPill, "setBackgroundResource", theme.pillBgRes)

            val batColor = WidgetColorPalette.batteryColor(bat.percent, theme.isDark)
            val tempColor = WidgetColorPalette.temperatureColor(bat.tempCelsius, theme.isDark)
            val powerColor = WidgetColorPalette.chargingPowerColor(bat.chargingWatts, theme.isDark)

            views.setInt(R.id.wBatIcon, "setColorFilter", batColor)
            views.setTextColor(R.id.wBatPercent, batColor)
            views.setTextViewText(R.id.wBatPercent, "${bat.percent}%")
            if (bat.isCharging) {
                views.setViewVisibility(R.id.wBarChargeGroup, View.VISIBLE)
                views.setInt(R.id.wBarBoltIcon, "setColorFilter", powerColor)
                views.setTextColor(R.id.wBarWatts, powerColor)
                views.setTextViewText(R.id.wBarWatts, bat.chargingWatts?.let { "${it}W" }.orEmpty())
            } else {
                views.setViewVisibility(R.id.wBarChargeGroup, View.GONE)
            }
            views.setInt(R.id.wTempIcon, "setColorFilter", tempColor)
            views.setTextColor(R.id.wBatTemp, tempColor)
            views.setTextViewText(R.id.wBatTemp, String.format(Locale.US, "%.1f°C", bat.tempCelsius))
            views.setImageViewBitmap(
                R.id.wBatBar,
                WidgetGraphicRenderer.renderProgressBarBitmap(bat.percent, batColor, theme.trackColor)
            )

            val hsPct = hs.effectivePercent()
            val hsColor = WidgetColorPalette.headsetColor(hs.connected, hsPct, theme.isDark)
            views.setImageViewResource(
                R.id.wHeadsetIcon,
                if (hs.connected) R.drawable.ic_w_headset else R.drawable.ic_w_headset_off
            )
            views.setInt(R.id.wHeadsetIcon, "setColorFilter", hsColor)
            if (hs.connected) {
                views.setViewVisibility(R.id.wHeadsetOffIcon, View.GONE)
                views.setViewVisibility(R.id.wHeadsetBadge, View.VISIBLE)
                views.setTextColor(R.id.wHeadsetName, theme.primaryColor)
                views.setTextViewText(R.id.wHeadsetName, hs.name)
                views.setTextColor(R.id.wHeadsetBadge, hsColor)
                views.setTextViewText(R.id.wHeadsetBadge, hs.formatWidgetBadge())
                views.setImageViewBitmap(
                    R.id.wHeadsetBar,
                    WidgetGraphicRenderer.renderProgressBarBitmap(hsPct ?: 100, hsColor, theme.trackColor)
                )
            } else {
                views.setViewVisibility(R.id.wHeadsetBadge, View.GONE)
                views.setViewVisibility(R.id.wHeadsetOffIcon, View.VISIBLE)
                views.setInt(R.id.wHeadsetOffIcon, "setColorFilter", hsColor)
                views.setTextColor(R.id.wHeadsetName, theme.secondaryColor)
                views.setTextViewText(R.id.wHeadsetName, "Tai nghe")
                views.setImageViewBitmap(
                    R.id.wHeadsetBar,
                    WidgetGraphicRenderer.renderProgressBarBitmap(0, hsColor, theme.trackColor)
                )
            }

            val stColor = WidgetColorPalette.storageColor(mem.storagePercent, theme.isDark)
            views.setInt(R.id.wBarStorageIcon, "setColorFilter", stColor)
            views.setTextColor(R.id.wStorageTitle, stColor)
            views.setTextViewText(R.id.wStorageTitle, "Bộ nhớ ${mem.storagePercent}%")
            views.setTextColor(R.id.wStorageDetail, theme.secondaryColor)
            views.setTextViewText(R.id.wStorageDetail, mem.formatStorageDetail())
            views.setImageViewBitmap(
                R.id.wStorageBar,
                WidgetGraphicRenderer.renderProgressBarBitmap(mem.storagePercent, stColor, theme.trackColor)
            )

            val ramColor = if (boostBadge != null) {
                if (theme.isDark) WidgetColorPalette.GREEN_DARK else WidgetColorPalette.GREEN_LIGHT
            } else {
                WidgetColorPalette.ramColor(mem.ramPercent, theme.isDark)
            }
            views.setInt(R.id.wBarRamIcon, "setColorFilter", ramColor)
            views.setTextColor(R.id.wRamTitle, ramColor)
            views.setTextViewText(
                R.id.wRamTitle,
                if (boostBadge != null) "Tăng tốc" else "RAM ${mem.ramPercent}%"
            )
            views.setTextColor(R.id.wRamDetail, if (boostBadge != null) ramColor else theme.secondaryColor)
            views.setTextViewText(R.id.wRamDetail, boostBadge ?: mem.formatRamDetail())
            views.setImageViewBitmap(
                R.id.wRamBar,
                WidgetGraphicRenderer.renderProgressBarBitmap(mem.ramPercent, ramColor, theme.trackColor)
            )
        }

        private fun formatHeadsetRingSublabel(hs: HeadsetStatus): String {
            if (!hs.connected) return ""
            if (hs.hasDetailedBattery()) return hs.formatWidgetBadge()
            return hs.name.ifBlank { "Tai nghe" }
        }

        /**
         * Renders identical live widget visuals onto the in-app preview, Island card, or Lockscreen overlay.
         */
        fun bindViewPreview(
            context: Context,
            root: View,
            overrideTheme: ResolvedWidgetTheme? = null
        ) {
            val prefs = WidgetPrefs(context)
            val today = Calendar.getInstance()
            val theme = overrideTheme ?: resolveTheme(context, prefs.themeStyle, today)
            val layoutStyle = prefs.layoutStyle

            val rootBgView = root.findViewById<View>(R.id.wRoot) ?: root
            rootBgView.setBackgroundResource(theme.rootBgRes)
            root.findViewById<View>(R.id.wCompassPill)?.setBackgroundResource(theme.pillBgRes)
            root.findViewById<View>(R.id.wMusicPill)?.setBackgroundResource(theme.pillBgRes)
            root.findViewById<TextClock>(R.id.wClockTime)?.setTextColor(theme.primaryColor)
            root.findViewById<TextClock>(R.id.wClockSeconds)?.setTextColor(theme.secondaryColor)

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

            val calHighlight = DeviceCalendarReader.readTodayHighlight(context, today)
            val eventHeaderColor = if (calHighlight.isToday) {
                if (theme.isDark) WidgetColorPalette.AMBER_DARK else WidgetColorPalette.AMBER_LIGHT
            } else {
                if (theme.isDark) WidgetColorPalette.SKY_DARK else WidgetColorPalette.SKY_LIGHT
            }
            root.findViewById<TextView>(R.id.wEventHeader)?.apply {
                text = calHighlight.header
                setTextColor(eventHeaderColor)
            }
            root.findViewById<TextView>(R.id.wEventTitle)?.apply {
                text = calHighlight.title
                setTextColor(theme.primaryColor)
            }
            root.findViewById<ViewFlipper>(R.id.wDateFlipper)?.apply {
                if (!isFlipping) startFlipping()
            }

            // Animated Weather + Humidity + Active Music OR Wind Compass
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

            if (weather == null) {
                tvCurTemp?.text = "--°"
                tvDesc?.text = "Chạm Làm mới"
                tvMinMax?.text = "↓--° ↑--° · "
                tvHumidity?.text = "--%"
                tvLoc?.text = "Chưa có thời tiết"
            } else {
                tvCurTemp?.text = "${weather.currentTemp}°"
                tvDesc?.text = WeatherParser.descriptionVi(weather.currentCode, effectiveIsDay)
                tvLoc?.text = weather.locationName
                val d0 = weather.days.firstOrNull()
                tvMinMax?.text = if (d0 != null) "↓${d0.minTemp}° ↑${d0.maxTemp}° · " else ""
                val hum = weather.humidity.takeIf { it in 0..100 } ?: d0?.rainProb
                tvHumidity?.text = if (hum != null) "$hum%" else "--%"
            }

            val media = MediaSessionBridge.readSnapshot(context)
            val compassPill = root.findViewById<View>(R.id.wCompassPill)
            val musicPill = root.findViewById<View>(R.id.wMusicPill)
            if (media != null) {
                compassPill?.visibility = View.GONE
                musicPill?.visibility = View.VISIBLE
                root.findViewById<ImageView>(R.id.wMusicArt)?.setImageBitmap(
                    WidgetGraphicRenderer.renderRoundedArtworkBitmap(
                        source = media.artwork,
                        sizePx = 112,
                        cornerRadiusPx = 22f,
                        isDark = theme.isDark
                    )
                )
                val eqFlipper = root.findViewById<ViewFlipper>(R.id.wMusicEqFlipper)
                val eqPaused = root.findViewById<View>(R.id.wMusicEqPaused)
                if (media.isPlaying) {
                    eqFlipper?.visibility = View.VISIBLE
                    if (eqFlipper != null && !eqFlipper.isFlipping) eqFlipper.startFlipping()
                    eqPaused?.visibility = View.GONE
                } else {
                    eqFlipper?.visibility = View.GONE
                    eqPaused?.visibility = View.VISIBLE
                }
            } else {
                musicPill?.visibility = View.GONE
                compassPill?.visibility = View.VISIBLE
                val ivCompass = root.findViewById<ImageView>(R.id.wCompassDial)
                val tvCompassDir = root.findViewById<TextView>(R.id.wCompassDir)?.apply { setTextColor(theme.secondaryColor) }
                if (weather == null) {
                    ivCompass?.setImageBitmap(WidgetGraphicRenderer.renderWindCompassBitmap(135, 0f, theme.isDark))
                    tvCompassDir?.text = "La bàn"
                } else {
                    ivCompass?.setImageBitmap(
                        WidgetGraphicRenderer.renderWindCompassBitmap(
                            weather.windDirectionDeg,
                            weather.windSpeedKmh,
                            theme.isDark
                        )
                    )
                    tvCompassDir?.text = WeatherParser.windDirectionVi(weather.windDirectionDeg)
                }
            }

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
            val powerColor = WidgetColorPalette.chargingPowerColor(bat.chargingWatts, theme.isDark)
            val hsPct = hs.effectivePercent()
            val hsColor = WidgetColorPalette.headsetColor(hs.connected, hsPct, theme.isDark)
            val ramColor = WidgetColorPalette.ramColor(mem.ramPercent, theme.isDark)
            val stColor = WidgetColorPalette.storageColor(mem.storagePercent, theme.isDark)

            when (layoutStyle) {
                WidgetLayoutStyle.HYBRID -> {
                    root.findViewById<View>(R.id.wHybridLeftCard)?.setBackgroundResource(theme.pillBgRes)
                    root.findViewById<View>(R.id.wHybStoragePill)?.setBackgroundResource(theme.pillBgRes)
                    root.findViewById<View>(R.id.wHybRamPill)?.setBackgroundResource(theme.pillBgRes)

                    root.findViewById<ImageView>(R.id.wHybBatRing)?.setImageBitmap(
                        WidgetGraphicRenderer.renderCircularGaugeBitmap(
                            bat.percent, "${bat.percent}%", GaugeIconType.PHONE,
                            batColor, theme.trackColor, theme.isDark, bat.isCharging, powerColor
                        )
                    )
                    root.findViewById<ImageView>(R.id.wHybTempIcon)?.setColorFilter(tempColor)
                    root.findViewById<TextView>(R.id.wHybBatTemp)?.apply {
                        text = if (bat.isCharging && bat.chargingWatts != null) {
                            String.format(Locale.US, "%.1f°", bat.tempCelsius)
                        } else {
                            String.format(Locale.US, "%.1f°C", bat.tempCelsius)
                        }
                        setTextColor(tempColor)
                    }
                    val hybChargeGroup = root.findViewById<View>(R.id.wHybChargeGroup)
                    if (bat.isCharging) {
                        hybChargeGroup?.visibility = View.VISIBLE
                        root.findViewById<ImageView>(R.id.wHybBoltIcon)?.setColorFilter(powerColor)
                        root.findViewById<TextView>(R.id.wHybWatts)?.apply {
                            text = bat.chargingWatts?.let { "${it}W" }.orEmpty()
                            setTextColor(powerColor)
                        }
                    } else {
                        hybChargeGroup?.visibility = View.GONE
                    }

                    root.findViewById<ImageView>(R.id.wHybHsRing)?.setImageBitmap(
                        WidgetGraphicRenderer.renderCircularGaugeBitmap(
                            if (hs.connected) (hsPct ?: 100) else 0,
                            if (!hs.connected) "--" else (hsPct?.let { "$it%" } ?: "Bật"),
                            if (hs.connected) GaugeIconType.HEADSET else GaugeIconType.HEADSET_OFF,
                            hsColor, theme.trackColor, theme.isDark
                        )
                    )
                    val hybOff = root.findViewById<ImageView>(R.id.wHybHsOffIcon)
                    val hybSub = root.findViewById<TextView>(R.id.wHybHsSub)
                    if (hs.connected) {
                        hybOff?.visibility = View.GONE
                        hybSub?.visibility = View.VISIBLE
                        hybSub?.text = formatHeadsetRingSublabel(hs)
                        hybSub?.setTextColor(theme.primaryColor)
                    } else {
                        hybSub?.visibility = View.GONE
                        hybOff?.visibility = View.VISIBLE
                        hybOff?.setColorFilter(hsColor)
                    }

                    root.findViewById<ImageView>(R.id.wHybStorageIcon)?.setColorFilter(stColor)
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

                    root.findViewById<ImageView>(R.id.wHybRamIcon)?.setColorFilter(ramColor)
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
                }
                WidgetLayoutStyle.RINGS -> {
                    root.findViewById<View>(R.id.wSectionRings)?.setBackgroundResource(theme.pillBgRes)
                    root.findViewById<ImageView>(R.id.wRingBat)?.setImageBitmap(
                        WidgetGraphicRenderer.renderCircularGaugeBitmap(
                            bat.percent, "${bat.percent}%", GaugeIconType.PHONE,
                            batColor, theme.trackColor, theme.isDark, bat.isCharging, powerColor
                        )
                    )
                    root.findViewById<ImageView>(R.id.wRingTempIcon)?.setColorFilter(tempColor)
                    root.findViewById<TextView>(R.id.wRingBatTemp)?.apply {
                        text = if (bat.isCharging && bat.chargingWatts != null) {
                            String.format(Locale.US, "%.1f°", bat.tempCelsius)
                        } else {
                            String.format(Locale.US, "%.1f°C", bat.tempCelsius)
                        }
                        setTextColor(tempColor)
                    }
                    val ringChargeGroup = root.findViewById<View>(R.id.wRingChargeGroup)
                    if (bat.isCharging) {
                        ringChargeGroup?.visibility = View.VISIBLE
                        root.findViewById<ImageView>(R.id.wRingBoltIcon)?.setColorFilter(powerColor)
                        root.findViewById<TextView>(R.id.wRingWatts)?.apply {
                            text = bat.chargingWatts?.let { "${it}W" }.orEmpty()
                            setTextColor(powerColor)
                        }
                    } else {
                        ringChargeGroup?.visibility = View.GONE
                    }

                    root.findViewById<ImageView>(R.id.wRingHs)?.setImageBitmap(
                        WidgetGraphicRenderer.renderCircularGaugeBitmap(
                            if (hs.connected) (hsPct ?: 100) else 0,
                            if (!hs.connected) "--" else (hsPct?.let { "$it%" } ?: "Bật"),
                            if (hs.connected) GaugeIconType.HEADSET else GaugeIconType.HEADSET_OFF,
                            hsColor, theme.trackColor, theme.isDark
                        )
                    )
                    val ringOff = root.findViewById<ImageView>(R.id.wRingHsOffIcon)
                    val ringSub = root.findViewById<TextView>(R.id.wRingHsSub)
                    if (hs.connected) {
                        ringOff?.visibility = View.GONE
                        ringSub?.visibility = View.VISIBLE
                        ringSub?.text = formatHeadsetRingSublabel(hs)
                        ringSub?.setTextColor(theme.primaryColor)
                    } else {
                        ringSub?.visibility = View.GONE
                        ringOff?.visibility = View.VISIBLE
                        ringOff?.setColorFilter(hsColor)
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
                }
                WidgetLayoutStyle.BARS -> {
                    root.findViewById<View>(R.id.wBatteryPill)?.setBackgroundResource(theme.pillBgRes)
                    root.findViewById<View>(R.id.wHeadsetPill)?.setBackgroundResource(theme.pillBgRes)
                    root.findViewById<View>(R.id.wStoragePill)?.setBackgroundResource(theme.pillBgRes)
                    root.findViewById<View>(R.id.wRamPill)?.setBackgroundResource(theme.pillBgRes)

                    root.findViewById<ImageView>(R.id.wBatIcon)?.setColorFilter(batColor)
                    root.findViewById<TextView>(R.id.wBatPercent)?.apply {
                        text = "${bat.percent}%"
                        setTextColor(batColor)
                    }
                    val barChargeGroup = root.findViewById<View>(R.id.wBarChargeGroup)
                    if (bat.isCharging) {
                        barChargeGroup?.visibility = View.VISIBLE
                        root.findViewById<ImageView>(R.id.wBarBoltIcon)?.setColorFilter(powerColor)
                        root.findViewById<TextView>(R.id.wBarWatts)?.apply {
                            text = bat.chargingWatts?.let { "${it}W" }.orEmpty()
                            setTextColor(powerColor)
                        }
                    } else {
                        barChargeGroup?.visibility = View.GONE
                    }
                    root.findViewById<ImageView>(R.id.wTempIcon)?.setColorFilter(tempColor)
                    root.findViewById<TextView>(R.id.wBatTemp)?.apply {
                        text = String.format(Locale.US, "%.1f°C", bat.tempCelsius)
                        setTextColor(tempColor)
                    }
                    root.findViewById<ImageView>(R.id.wBatBar)?.setImageBitmap(
                        WidgetGraphicRenderer.renderProgressBarBitmap(bat.percent, batColor, theme.trackColor)
                    )

                    root.findViewById<ImageView>(R.id.wHeadsetIcon)?.apply {
                        setImageResource(if (hs.connected) R.drawable.ic_w_headset else R.drawable.ic_w_headset_off)
                        setColorFilter(hsColor)
                    }
                    val barOff = root.findViewById<ImageView>(R.id.wHeadsetOffIcon)
                    val barBadge = root.findViewById<TextView>(R.id.wHeadsetBadge)
                    if (hs.connected) {
                        barOff?.visibility = View.GONE
                        barBadge?.visibility = View.VISIBLE
                        root.findViewById<TextView>(R.id.wHeadsetName)?.apply {
                            text = hs.name
                            setTextColor(theme.primaryColor)
                        }
                        barBadge?.text = hs.formatWidgetBadge()
                        barBadge?.setTextColor(hsColor)
                        root.findViewById<ImageView>(R.id.wHeadsetBar)?.setImageBitmap(
                            WidgetGraphicRenderer.renderProgressBarBitmap(hsPct ?: 100, hsColor, theme.trackColor)
                        )
                    } else {
                        barBadge?.visibility = View.GONE
                        barOff?.visibility = View.VISIBLE
                        barOff?.setColorFilter(hsColor)
                        root.findViewById<TextView>(R.id.wHeadsetName)?.apply {
                            text = "Tai nghe"
                            setTextColor(theme.secondaryColor)
                        }
                        root.findViewById<ImageView>(R.id.wHeadsetBar)?.setImageBitmap(
                            WidgetGraphicRenderer.renderProgressBarBitmap(0, hsColor, theme.trackColor)
                        )
                    }

                    root.findViewById<ImageView>(R.id.wBarStorageIcon)?.setColorFilter(stColor)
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

                    root.findViewById<ImageView>(R.id.wBarRamIcon)?.setColorFilter(ramColor)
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
                }
            }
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
