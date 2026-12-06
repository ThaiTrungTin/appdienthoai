package com.thaitrungtin.docthongbao.data

import android.content.Context
import android.content.SharedPreferences

enum class WidgetThemeStyle(val code: Int) {
    LIGHT(0),
    DARK(1),
    TRANSLUCENT(2),
    AUTO(3);

    companion object {
        fun fromCode(code: Int): WidgetThemeStyle =
            entries.firstOrNull { it.code == code } ?: LIGHT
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
    val days: List<DailyForecast>,
    val updatedAtMs: Long
)

class WidgetPrefs(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    var themeStyle: WidgetThemeStyle
        get() = WidgetThemeStyle.fromCode(prefs.getInt(KEY_THEME, WidgetThemeStyle.LIGHT.code))
        set(value) = prefs.edit().putInt(KEY_THEME, value.code).apply()

    var lastLat: Double
        get() = Double.fromBits(prefs.getLong(KEY_LAT, DEFAULT_LAT.toBits()))
        set(value) = prefs.edit().putLong(KEY_LAT, value.toBits()).apply()

    var lastLon: Double
        get() = Double.fromBits(prefs.getLong(KEY_LON, DEFAULT_LON.toBits()))
        set(value) = prefs.edit().putLong(KEY_LON, value.toBits()).apply()

    var hasSavedLocation: Boolean
        get() = prefs.getBoolean(KEY_HAS_LOC, false)
        set(value) = prefs.edit().putBoolean(KEY_HAS_LOC, value).apply()

    fun saveWeather(snapshot: WeatherSnapshot) {
        val encodedDays = snapshot.days.take(4).joinToString(";") { d ->
            "${d.dateIso},${d.weatherCode},${d.minTemp},${d.maxTemp},${d.rainProb}"
        }
        prefs.edit()
            .putString(KEY_LOC_NAME, snapshot.locationName)
            .putInt(KEY_CUR_TEMP, snapshot.currentTemp)
            .putInt(KEY_CUR_CODE, snapshot.currentCode)
            .putString(KEY_DAYS, encodedDays)
            .putLong(KEY_UPDATED_AT, snapshot.updatedAtMs)
            .apply()
    }

    fun loadWeather(): WeatherSnapshot? {
        val updated = prefs.getLong(KEY_UPDATED_AT, 0L)
        if (updated <= 0L) return null
        val locName = prefs.getString(KEY_LOC_NAME, null).orEmpty().ifEmpty { "Vị trí hiện tại" }
        val curTemp = prefs.getInt(KEY_CUR_TEMP, 28)
        val curCode = prefs.getInt(KEY_CUR_CODE, 1)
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

    companion object {
        private const val PREF_NAME = "doc_thong_bao_widget_prefs"
        private const val KEY_THEME = "widget_theme"
        private const val KEY_LAT = "last_lat"
        private const val KEY_LON = "last_lon"
        private const val KEY_HAS_LOC = "has_loc"
        private const val KEY_LOC_NAME = "loc_name"
        private const val KEY_CUR_TEMP = "cur_temp"
        private const val KEY_CUR_CODE = "cur_code"
        private const val KEY_DAYS = "daily_forecasts"
        private const val KEY_UPDATED_AT = "updated_at_ms"
        private const val PREFIX_BT_BAT = "bt_bat_"

        // Default fallback (TP. HCM) until GPS acquires user's live location
        private const val DEFAULT_LAT = 10.8231
        private const val DEFAULT_LON = 106.6297
    }
}
