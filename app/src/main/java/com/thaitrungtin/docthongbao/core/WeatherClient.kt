package com.thaitrungtin.docthongbao.core

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import com.thaitrungtin.docthongbao.data.DailyForecast
import com.thaitrungtin.docthongbao.data.WeatherSnapshot
import com.thaitrungtin.docthongbao.data.WidgetPrefs
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

enum class WeatherIconType {
    CLEAR,
    PARTLY_CLOUDY,
    CLOUDY,
    FOG,
    DRIZZLE,
    RAIN,
    STORM
}

object WeatherParser {

    fun descriptionVi(code: Int): String = when (code) {
        0 -> "Trời quang"
        1 -> "Ít mây"
        2 -> "Mây rải rác"
        3 -> "Nhiều mây"
        45, 48 -> "Sương mù"
        51, 53, 55, 56, 57 -> "Mưa phùn"
        61, 80 -> "Mưa nhẹ"
        63, 81 -> "Mưa vừa"
        65, 66, 67, 82 -> "Mưa to"
        71, 73, 75, 77, 85, 86 -> "Tuyết nhẹ"
        95, 96, 99 -> "Mưa dông"
        else -> "Có mây"
    }

    fun iconType(code: Int): WeatherIconType = when (code) {
        0 -> WeatherIconType.CLEAR
        1, 2 -> WeatherIconType.PARTLY_CLOUDY
        3 -> WeatherIconType.CLOUDY
        45, 48 -> WeatherIconType.FOG
        51, 53, 55, 56, 57 -> WeatherIconType.DRIZZLE
        61, 63, 65, 66, 67, 80, 81, 82 -> WeatherIconType.RAIN
        95, 96, 99 -> WeatherIconType.STORM
        else -> WeatherIconType.PARTLY_CLOUDY
    }

    /**
     * Pure-Kotlin parser for Open-Meteo forecast JSON (zero external libraries, JVM unit-testable).
     */
    fun parseOpenMeteoJson(
        rawJson: String,
        locationName: String,
        nowMs: Long
    ): WeatherSnapshot? {
        val currentSection = extractObject(rawJson, "current") ?: return null
        val dailySection = extractObject(rawJson, "daily") ?: return null

        val curTemp = extractNumber(currentSection, "temperature_2m")?.roundToInt() ?: return null
        val curCode = extractNumber(currentSection, "weather_code")?.roundToInt() ?: 1

        val dates = extractStringArray(dailySection, "time")
        val codes = extractNumberArray(dailySection, "weather_code")
        val maxTemps = extractNumberArray(dailySection, "temperature_2m_max")
        val minTemps = extractNumberArray(dailySection, "temperature_2m_min")
        val rainProbs = extractNumberArray(dailySection, "precipitation_probability_max")

        val count = minOf(dates.size, codes.size, maxTemps.size, minTemps.size, 4)
        val days = ArrayList<DailyForecast>(count)
        for (i in 0 until count) {
            days.add(
                DailyForecast(
                    dateIso = dates[i],
                    weatherCode = codes[i].roundToInt(),
                    minTemp = minTemps[i].roundToInt(),
                    maxTemp = maxTemps[i].roundToInt(),
                    rainProb = rainProbs.getOrNull(i)?.roundToInt()?.coerceIn(0, 100) ?: 0
                )
            )
        }

        return WeatherSnapshot(
            locationName = locationName,
            currentTemp = curTemp,
            currentCode = curCode,
            days = days,
            updatedAtMs = nowMs
        )
    }

    private fun extractObject(json: String, key: String): String? {
        val marker = """"$key""""
        val keyIdx = json.indexOf(marker)
        if (keyIdx < 0) return null
        val braceStart = json.indexOf('{', keyIdx + marker.length)
        if (braceStart < 0) return null
        var depth = 0
        for (i in braceStart until json.length) {
            when (json[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return json.substring(braceStart, i + 1)
                }
            }
        }
        return null
    }

    private fun extractNumber(obj: String, key: String): Double? {
        val regex = Regex(""""$key"\s*:\s*(-?\d+(?:\.\d+)?)""")
        return regex.find(obj)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
    }

    private fun extractStringArray(obj: String, key: String): List<String> {
        val arr = extractArrayRaw(obj, key) ?: return emptyList()
        return Regex(""""([^"]+)"""").findAll(arr).map { it.groupValues[1] }.toList()
    }

    private fun extractNumberArray(obj: String, key: String): List<Double> {
        val arr = extractArrayRaw(obj, key) ?: return emptyList()
        return arr.split(',').mapNotNull { it.trim().toDoubleOrNull() }
    }

    private fun extractArrayRaw(obj: String, key: String): String? {
        val regex = Regex(""""$key"\s*:\s*\[([^\]]*)\]""")
        return regex.find(obj)?.groupValues?.getOrNull(1)
    }
}

object WeatherClient {

    fun hasLocationPermission(context: Context): Boolean {
        val coarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val fine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return coarse || fine
    }

    /**
     * Fetches current location (best cached network/GPS/passive fix) and refreshes Open-Meteo weather.
     * Safe to invoke from a background executor.
     */
    fun refreshWeatherSync(context: Context): WeatherSnapshot? {
        val prefs = WidgetPrefs(context)
        val loc = getBestLastLocation(context)
        val lat: Double
        val lon: Double
        if (loc != null) {
            lat = loc.latitude
            lon = loc.longitude
            prefs.lastLat = lat
            prefs.lastLon = lon
            prefs.hasSavedLocation = true
        } else {
            lat = prefs.lastLat
            lon = prefs.lastLon
        }

        val locName = resolvePlaceName(context, lat, lon)
            ?: prefs.loadWeather()?.locationName
            ?: "TP. Hồ Chí Minh"

        val urlStr = String.format(
            Locale.US,
            "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f" +
                "&current=temperature_2m,weather_code" +
                "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
                "&timezone=auto&forecast_days=4",
            lat,
            lon
        )

        val json = httpGet(urlStr) ?: return prefs.loadWeather()
        val parsed = WeatherParser.parseOpenMeteoJson(json, locName, System.currentTimeMillis())
            ?: return prefs.loadWeather()
        prefs.saveWeather(parsed)
        return parsed
    }

    @SuppressLint("MissingPermission")
    private fun getBestLastLocation(context: Context): Location? {
        if (!hasLocationPermission(context)) return null
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val providers = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(LocationManager.FUSED_PROVIDER)
            }
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.GPS_PROVIDER)
            add(LocationManager.PASSIVE_PROVIDER)
        }
        var best: Location? = null
        for (provider in providers) {
            val loc = runCatching { lm.getLastKnownLocation(provider) }.getOrNull() ?: continue
            if (best == null || loc.time > best.time) {
                best = loc
            }
        }
        if (best != null) return best

        // If no cached fix exists yet (e.g. just granted location permission), request a quick single fix on Android 11+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val freshProvider = when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    runCatching { lm.isProviderEnabled(LocationManager.FUSED_PROVIDER) }.getOrDefault(false) ->
                    LocationManager.FUSED_PROVIDER
                runCatching { lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false) ->
                    LocationManager.NETWORK_PROVIDER
                runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false) ->
                    LocationManager.GPS_PROVIDER
                else -> null
            }
            if (freshProvider != null) {
                val ref = AtomicReference<Location?>(null)
                val latch = CountDownLatch(1)
                val cancel = CancellationSignal()
                runCatching {
                    lm.getCurrentLocation(
                        freshProvider,
                        cancel,
                        context.mainExecutor
                    ) { location ->
                        ref.set(location)
                        latch.countDown()
                    }
                    if (!latch.await(4, TimeUnit.SECONDS)) {
                        cancel.cancel()
                    }
                }
                ref.get()?.let { return it }
            }
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun resolvePlaceName(context: Context, lat: Double, lon: Double): String? {
        // 1. Try Android's built-in Geocoder first
        runCatching {
            if (Geocoder.isPresent()) {
                val geocoder = Geocoder(context, Locale("vi", "VN"))
                val list = geocoder.getFromLocation(lat, lon, 1)
                val addr = list?.firstOrNull()
                if (addr != null) {
                    val sub = addr.subLocality?.takeIf { it.isNotBlank() }
                        ?: addr.subAdminArea?.takeIf { it.isNotBlank() }
                    val city = addr.adminArea?.takeIf { it.isNotBlank() }
                        ?: addr.locality?.takeIf { it.isNotBlank() }
                    val formatted = formatVietnamPlace(sub, city)
                    if (formatted.isNotEmpty()) return formatted
                }
            }
        }

        // 2. Lightweight free fallback reverse geocoder (no API key)
        val fallbackUrl = String.format(
            Locale.US,
            "https://api.bigdatacloud.net/data/reverse-geocode-client?latitude=%.4f&longitude=%.4f&localityLanguage=vi",
            lat,
            lon
        )
        val raw = httpGet(fallbackUrl) ?: return null
        val locality = extractSimpleString(raw, "locality")
        val city = extractSimpleString(raw, "city") ?: extractSimpleString(raw, "principalSubdivision")
        return formatVietnamPlace(locality, city).takeIf { it.isNotEmpty() }
    }

    private fun formatVietnamPlace(sub: String?, city: String?): String {
        val cleanSub = sub?.trim()?.removePrefix("Phường ")?.removePrefix("Xã ")?.removePrefix("Quận ").orEmpty()
        var cleanCity = city?.trim().orEmpty()
            .replace("Thành phố Hồ Chí Minh", "TP. HCM", ignoreCase = true)
            .replace("Hồ Chí Minh", "TP. HCM", ignoreCase = true)
            .replace("Thành phố ", "TP. ", ignoreCase = true)
            .replace("Tỉnh ", "", ignoreCase = true)
        if (cleanCity.equals(cleanSub, ignoreCase = true)) cleanCity = ""
        return listOf(cleanSub, cleanCity).filter { it.isNotEmpty() }.joinToString(", ")
    }

    private fun extractSimpleString(json: String, key: String): String? {
        val regex = Regex(""""$key"\s*:\s*"([^"]+)"""")
        return regex.find(json)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun httpGet(urlStr: String): String? {
        return try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8_000
                readTimeout = 10_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "DocThongBao-Widget")
            }
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                conn.disconnect()
                return null
            }
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            conn.disconnect()
            body
        } catch (_: Exception) {
            null
        }
    }
}
