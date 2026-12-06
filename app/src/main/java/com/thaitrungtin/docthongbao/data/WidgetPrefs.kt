package com.thaitrungtin.docthongbao.data

import android.content.Context
import android.content.SharedPreferences
import java.util.Calendar

enum class WidgetThemeStyle(val code: Int) {
    LIGHT(0),
    DARK(1),
    TRANSLUCENT(2),
    AUTO(3),
    TIME_OF_DAY(4),
    TRANSPARENT(5);

    companion object {
        fun fromCode(code: Int): WidgetThemeStyle =
            entries.firstOrNull { it.code == code } ?: LIGHT
    }
}

enum class WidgetLayoutStyle(val code: Int) {
    HYBRID(0),
    RINGS(1),
    BARS(2);

    companion object {
        fun fromCode(code: Int): WidgetLayoutStyle =
            entries.firstOrNull { it.code == code } ?: HYBRID
    }
}

data class DailyForecast(
    val dateIso: String,
    val weatherCode: Int,
    val minTemp: Int,
    val maxTemp: Int,
    val rainProb: Int
)

data class WeatherSnapshot(
    val locationName: String,
    val currentTemp: Int,
    val currentCode: Int,
    val isDay: Boolean = true,
    val humidity: Int = -1,
    val feelsLike: Int = Int.MIN_VALUE,
    val windSpeedKmh: Float = 0f,
    val windDirectionDeg: Int = 0,
    val sourceLabel: String = "Open-Meteo",
    val days: List<DailyForecast>,
    val updatedAtMs: Long
)

data class HeadsetDetailedBattery(
    val leftPercent: Int?,
    val rightPercent: Int?,
    val casePercent: Int?,
    val updatedAtMs: Long
)

class WidgetPrefs(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    var themeStyle: WidgetThemeStyle
        get() = WidgetThemeStyle.fromCode(prefs.getInt(KEY_THEME, WidgetThemeStyle.LIGHT.code))
        set(value) = prefs.edit().putInt(KEY_THEME, value.code).apply()

    var layoutStyle: WidgetLayoutStyle
        get() = WidgetLayoutStyle.fromCode(prefs.getInt(KEY_LAYOUT, WidgetLayoutStyle.HYBRID.code))
        set(value) = prefs.edit().putInt(KEY_LAYOUT, value.code).apply()

    var lastLat: Double
        get() = Double.fromBits(prefs.getLong(KEY_LAT, DEFAULT_LAT.toBits()))
        set(value) = prefs.edit().putLong(KEY_LAT, value.toBits()).apply()

    var lastLon: Double
        get() = Double.fromBits(prefs.getLong(KEY_LON, DEFAULT_LON.toBits()))
        set(value) = prefs.edit().putLong(KEY_LON, value.toBits()).apply()

    var hasSavedLocation: Boolean
        get() = prefs.getBoolean(KEY_HAS_LOC, false)
        set(value) = prefs.edit().putBoolean(KEY_HAS_LOC, value).apply()

    // Dynamic Island ("Đảo thông minh") settings
    var hyperIslandNativeEnabled: Boolean
        get() = prefs.getBoolean(KEY_HYPER_ISLAND_NATIVE, false)
        set(value) = prefs.edit().putBoolean(KEY_HYPER_ISLAND_NATIVE, value).apply()

    // Lockscreen pass-through Widget & Live Delivery/Ride overlay settings
    var lockscreenWidgetEnabled: Boolean
        get() = prefs.getBoolean(KEY_LOCKSCREEN_WIDGET_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_LOCKSCREEN_WIDGET_ENABLED, value).apply()

    var lockscreenShowDelivery: Boolean
        get() = prefs.getBoolean(KEY_LOCKSCREEN_SHOW_DELIVERY, true)
        set(value) = prefs.edit().putBoolean(KEY_LOCKSCREEN_SHOW_DELIVERY, value).apply()

    var lockscreenYPercent: Int
        get() = prefs.getInt(KEY_LOCKSCREEN_Y_PERCENT, 9).coerceIn(4, 72)
        set(value) = prefs.edit().putInt(KEY_LOCKSCREEN_Y_PERCENT, value.coerceIn(4, 72)).apply()

    var lockscreenBgAlpha: Int
        get() = prefs.getInt(KEY_LOCKSCREEN_BG_ALPHA, 74).coerceIn(0, 100)
        set(value) = prefs.edit().putInt(KEY_LOCKSCREEN_BG_ALPHA, value.coerceIn(0, 100)).apply()

    fun saveLockscreenConfig(yPercent: Int, bgAlpha: Int) {
        prefs.edit()
            .putInt(KEY_LOCKSCREEN_Y_PERCENT, yPercent.coerceIn(4, 72))
            .putInt(KEY_LOCKSCREEN_BG_ALPHA, bgAlpha.coerceIn(0, 100))
            .apply()
    }

    var islandEnabled: Boolean
        get() = prefs.getBoolean(KEY_ISLAND_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_ISLAND_ENABLED, value).apply()

    var islandShowDelivery: Boolean
        get() = prefs.getBoolean(KEY_ISLAND_SHOW_DELIVERY, true)
        set(value) = prefs.edit().putBoolean(KEY_ISLAND_SHOW_DELIVERY, value).apply()

    var islandShowMusic: Boolean
        get() = prefs.getBoolean(KEY_ISLAND_SHOW_MUSIC, false)
        set(value) = prefs.edit().putBoolean(KEY_ISLAND_SHOW_MUSIC, value).apply()

    /**
     * When true (default for HyperOS / Xiaomi devices with native Music Island),
     * our Island skips its own Music page and automatically yields (hides to center camera hitbox)
     * whenever music is playing. One horizontal swipe flips to Widget/Delivery (auto-widened to
     * cover the native pill seamlessly), and one more swipe yields back to the native Music Island.
     */
    var islandYieldNativeMusic: Boolean
        get() = prefs.getBoolean(KEY_ISLAND_YIELD_NATIVE_MUSIC, true)
        set(value) = prefs.edit().putBoolean(KEY_ISLAND_YIELD_NATIVE_MUSIC, value).apply()

    var islandAlwaysShowIdle: Boolean
        get() = prefs.getBoolean(KEY_ISLAND_ALWAYS_IDLE, true)
        set(value) = prefs.edit().putBoolean(KEY_ISLAND_ALWAYS_IDLE, value).apply()

    var islandHasMeasured: Boolean
        get() = prefs.getBoolean(KEY_ISLAND_HAS_MEASURED, false)
        set(value) = prefs.edit().putBoolean(KEY_ISLAND_HAS_MEASURED, value).apply()

    var islandMeasuredYDp: Int
        get() = prefs.getInt(KEY_ISLAND_MEASURED_Y_DP, 8).coerceIn(0, 48)
        set(value) = prefs.edit().putInt(KEY_ISLAND_MEASURED_Y_DP, value.coerceIn(0, 48)).apply()

    var islandMeasuredWDp: Int
        get() = prefs.getInt(KEY_ISLAND_MEASURED_W_DP, 118).coerceIn(64, 220)
        set(value) = prefs.edit().putInt(KEY_ISLAND_MEASURED_W_DP, value.coerceIn(64, 220)).apply()

    var islandMeasuredHDp: Int
        get() = prefs.getInt(KEY_ISLAND_MEASURED_H_DP, 33).coerceIn(20, 50)
        set(value) = prefs.edit().putInt(KEY_ISLAND_MEASURED_H_DP, value.coerceIn(20, 50)).apply()

    fun saveMeasuredIsland(yDp: Int, wDp: Int, hDp: Int) {
        prefs.edit()
            .putBoolean(KEY_ISLAND_HAS_MEASURED, true)
            .putInt(KEY_ISLAND_MEASURED_Y_DP, yDp.coerceIn(0, 48))
            .putInt(KEY_ISLAND_MEASURED_W_DP, wDp.coerceIn(64, 220))
            .putInt(KEY_ISLAND_MEASURED_H_DP, hDp.coerceIn(20, 50))
            .apply()
    }

    var islandHasIdleMeasured: Boolean
        get() = prefs.getBoolean(KEY_ISLAND_HAS_IDLE_MEASURED, false)
        set(value) = prefs.edit().putBoolean(KEY_ISLAND_HAS_IDLE_MEASURED, value).apply()

    var islandIdleYDp: Int
        get() = prefs.getInt(KEY_ISLAND_IDLE_Y_DP, 9).coerceIn(0, 48)
        set(value) = prefs.edit().putInt(KEY_ISLAND_IDLE_Y_DP, value.coerceIn(0, 48)).apply()

    var islandIdleWDp: Int
        get() = prefs.getInt(KEY_ISLAND_IDLE_W_DP, 94).coerceIn(50, 200)
        set(value) = prefs.edit().putInt(KEY_ISLAND_IDLE_W_DP, value.coerceIn(50, 200)).apply()

    var islandIdleHDp: Int
        get() = prefs.getInt(KEY_ISLAND_IDLE_H_DP, 28).coerceIn(18, 48)
        set(value) = prefs.edit().putInt(KEY_ISLAND_IDLE_H_DP, value.coerceIn(18, 48)).apply()

    fun saveMeasuredIdleIsland(yDp: Int, wDp: Int, hDp: Int) {
        prefs.edit()
            .putBoolean(KEY_ISLAND_HAS_IDLE_MEASURED, true)
            .putInt(KEY_ISLAND_IDLE_Y_DP, yDp.coerceIn(0, 48))
            .putInt(KEY_ISLAND_IDLE_W_DP, wDp.coerceIn(50, 200))
            .putInt(KEY_ISLAND_IDLE_H_DP, hDp.coerceIn(18, 48))
            .apply()
    }

    fun saveWeather(snapshot: WeatherSnapshot) {
        val encodedDays = snapshot.days.take(4).joinToString(";") { d ->
            "${d.dateIso},${d.weatherCode},${d.minTemp},${d.maxTemp},${d.rainProb}"
        }
        prefs.edit()
            .putString(KEY_LOC_NAME, snapshot.locationName)
            .putInt(KEY_CUR_TEMP, snapshot.currentTemp)
            .putInt(KEY_CUR_CODE, snapshot.currentCode)
            .putBoolean(KEY_IS_DAY, snapshot.isDay)
            .putInt(KEY_HUMIDITY, snapshot.humidity)
            .putInt(KEY_FEELS_LIKE, snapshot.feelsLike)
            .putFloat(KEY_WIND_SPEED, snapshot.windSpeedKmh)
            .putInt(KEY_WIND_DIR, snapshot.windDirectionDeg)
            .putString(KEY_SOURCE, snapshot.sourceLabel)
            .putInt(KEY_SCHEMA_VER, CURRENT_WEATHER_SCHEMA)
            .putString(KEY_DAYS, encodedDays)
            .putLong(KEY_UPDATED_AT, snapshot.updatedAtMs)
            .apply()
    }

    fun needsWeatherSchemaUpgrade(): Boolean =
        prefs.getInt(KEY_SCHEMA_VER, 0) < CURRENT_WEATHER_SCHEMA

    fun loadWeather(): WeatherSnapshot? {
        val updated = prefs.getLong(KEY_UPDATED_AT, 0L)
        if (updated <= 0L) return null
        val locName = prefs.getString(KEY_LOC_NAME, null).orEmpty().ifEmpty { "Vị trí hiện tại" }
        val curTemp = prefs.getInt(KEY_CUR_TEMP, 28)
        val curCode = prefs.getInt(KEY_CUR_CODE, 1)
        val defaultIsDay = Calendar.getInstance().get(Calendar.HOUR_OF_DAY) in 6..17
        val isDay = if (prefs.contains(KEY_IS_DAY)) {
            prefs.getBoolean(KEY_IS_DAY, defaultIsDay)
        } else {
            defaultIsDay
        }
        val humidity = prefs.getInt(KEY_HUMIDITY, -1)
        val feelsLike = prefs.getInt(KEY_FEELS_LIKE, Int.MIN_VALUE)
        val windSpeed = prefs.getFloat(KEY_WIND_SPEED, 0f)
        val windDir = prefs.getInt(KEY_WIND_DIR, 0)
        val source = prefs.getString(KEY_SOURCE, "Open-Meteo").orEmpty().ifEmpty { "Open-Meteo" }
        val rawDays = prefs.getString(KEY_DAYS, "").orEmpty()
        val days = rawDays.split(';').mapNotNull { token ->
            val p = token.split(',')
            if (p.size < 5) null else DailyForecast(
                dateIso = p[0],
                weatherCode = p[1].toIntOrNull() ?: 1,
                minTemp = p[2].toIntOrNull() ?: curTemp,
                maxTemp = p[3].toIntOrNull() ?: curTemp,
                rainProb = p[4].toIntOrNull() ?: 0
            )
        }
        return WeatherSnapshot(
            locationName = locName,
            currentTemp = curTemp,
            currentCode = curCode,
            isDay = isDay,
            humidity = humidity,
            feelsLike = feelsLike,
            windSpeedKmh = windSpeed,
            windDirectionDeg = windDir,
            sourceLabel = source,
            days = days,
            updatedAtMs = updated
        )
    }

    fun saveHeadsetBattery(address: String, level: Int) {
        if (address.isBlank() || level !in 0..100) return
        prefs.edit().putInt("$PREFIX_BT_BAT$address", level).apply()
    }

    fun getCachedHeadsetBattery(address: String): Int? {
        val key = "$PREFIX_BT_BAT$address"
        if (!prefs.contains(key)) return null
        return prefs.getInt(key, -1).takeIf { it in 0..100 }
    }

    fun saveDetailedHeadsetBattery(
        key: String,
        left: Int?,
        right: Int?,
        caseBattery: Int?,
        nowMs: Long = System.currentTimeMillis()
    ) {
        if (key.isBlank()) return
        if (left == null && right == null && caseBattery == null) return
        val encoded = "${left ?: -1},${right ?: -1},${caseBattery ?: -1},$nowMs"
        prefs.edit().putString("$PREFIX_BT_DETAIL$key", encoded).apply()
    }

    fun getDetailedHeadsetBattery(
        key: String,
        maxAgeMs: Long = 10 * 60 * 1000L,
        nowMs: Long = System.currentTimeMillis()
    ): HeadsetDetailedBattery? {
        if (key.isBlank()) return null
        val raw = prefs.getString("$PREFIX_BT_DETAIL$key", null) ?: return null
        val parts = raw.split(',')
        if (parts.size < 4) return null
        val updatedAt = parts[3].toLongOrNull() ?: return null
        if (nowMs - updatedAt > maxAgeMs) return null
        val left = parts[0].toIntOrNull()?.takeIf { it in 0..100 }
        val right = parts[1].toIntOrNull()?.takeIf { it in 0..100 }
        val caseBat = parts[2].toIntOrNull()?.takeIf { it in 0..100 }
        if (left == null && right == null && caseBat == null) return null
        return HeadsetDetailedBattery(left, right, caseBat, updatedAt)
    }

    fun clearBleDetailedBattery() {
        prefs.edit().remove("$PREFIX_BT_DETAIL$KEY_BLE_LATEST").apply()
    }

    companion object {
        const val KEY_BLE_LATEST = "ble_latest"
        private const val CURRENT_WEATHER_SCHEMA = 3

        private const val PREF_NAME = "doc_thong_bao_widget_prefs"
        private const val KEY_THEME = "widget_theme"
        private const val KEY_LAYOUT = "widget_layout"
        private const val KEY_LAT = "last_lat"
        private const val KEY_LON = "last_lon"
        private const val KEY_HAS_LOC = "has_loc"
        private const val KEY_LOC_NAME = "loc_name"
        private const val KEY_CUR_TEMP = "cur_temp"
        private const val KEY_CUR_CODE = "cur_code"
        private const val KEY_IS_DAY = "cur_is_day"
        private const val KEY_HUMIDITY = "cur_humidity"
        private const val KEY_FEELS_LIKE = "cur_feels_like"
        private const val KEY_WIND_SPEED = "cur_wind_speed"
        private const val KEY_WIND_DIR = "cur_wind_dir"
        private const val KEY_SOURCE = "cur_source"
        private const val KEY_SCHEMA_VER = "weather_schema_ver"
        private const val KEY_DAYS = "daily_forecasts"
        private const val KEY_UPDATED_AT = "updated_at_ms"
        private const val PREFIX_BT_BAT = "bt_bat_"
        private const val PREFIX_BT_DETAIL = "bt_detail_"
        private const val KEY_ISLAND_ENABLED = "island_enabled"
        private const val KEY_HYPER_ISLAND_NATIVE = "hyper_island_native_enabled"
        private const val KEY_LOCKSCREEN_WIDGET_ENABLED = "lockscreen_widget_enabled"
        private const val KEY_LOCKSCREEN_SHOW_DELIVERY = "lockscreen_show_delivery"
        private const val KEY_LOCKSCREEN_Y_PERCENT = "lockscreen_y_percent"
        private const val KEY_LOCKSCREEN_BG_ALPHA = "lockscreen_bg_alpha"
        private const val KEY_ISLAND_SHOW_DELIVERY = "island_show_delivery"
        private const val KEY_ISLAND_SHOW_MUSIC = "island_show_music"
        private const val KEY_ISLAND_YIELD_NATIVE_MUSIC = "island_yield_native_music"
        private const val KEY_ISLAND_ALWAYS_IDLE = "island_always_idle"
        private const val KEY_ISLAND_HAS_MEASURED = "island_has_measured"
        private const val KEY_ISLAND_MEASURED_Y_DP = "island_measured_y_dp"
        private const val KEY_ISLAND_MEASURED_W_DP = "island_measured_w_dp"
        private const val KEY_ISLAND_MEASURED_H_DP = "island_measured_h_dp"
        private const val KEY_ISLAND_HAS_IDLE_MEASURED = "island_has_idle_measured"
        private const val KEY_ISLAND_IDLE_Y_DP = "island_idle_y_dp"
        private const val KEY_ISLAND_IDLE_W_DP = "island_idle_w_dp"
        private const val KEY_ISLAND_IDLE_H_DP = "island_idle_h_dp"

        private const val DEFAULT_LAT = 10.8231
        private const val DEFAULT_LON = 106.6297
    }
}
