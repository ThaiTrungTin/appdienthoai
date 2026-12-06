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
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

enum class WeatherIconType {
    CLEAR_DAY,
    CLEAR_NIGHT,
    PARTLY_DAY,
    PARTLY_NIGHT,
    CLOUDY,
    FOG,
    DRIZZLE,
    RAIN,
    STORM
}

object WeatherParser {

    fun descriptionVi(code: Int, isDay: Boolean = true): String = when (code) {
        0 -> if (isDay) "Trời nắng" else "Đêm quang"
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

    fun iconType(code: Int, isDay: Boolean = true): WeatherIconType = when (code) {
        0 -> if (isDay) WeatherIconType.CLEAR_DAY else WeatherIconType.CLEAR_NIGHT
        1, 2 -> if (isDay) WeatherIconType.PARTLY_DAY else WeatherIconType.PARTLY_NIGHT
        3 -> WeatherIconType.CLOUDY
        45, 48 -> WeatherIconType.FOG
        51, 53, 55, 56, 57 -> WeatherIconType.DRIZZLE
        61, 63, 65, 66, 67, 80, 81, 82 -> WeatherIconType.RAIN
        95, 96, 99 -> WeatherIconType.STORM
        else -> if (isDay) WeatherIconType.PARTLY_DAY else WeatherIconType.PARTLY_NIGHT
    }

    /**
     * Formats Vietnamese District (Quận/Huyện/TP thuộc tỉnh) + Province/City cleanly:
     * e.g. "Thành phố Thủ Đức" + "Thành phố Hồ Chí Minh" -> "Thủ Đức, TP. HCM"
     *      "Quận Bình Thạnh" + "Thành phố Hồ Chí Minh" -> "Bình Thạnh, TP. HCM"
     *      "Quận 7" + "Thành phố Hồ Chí Minh" -> "Quận 7, TP. HCM"
     *      "Thành phố Dĩ An" + "Tỉnh Bình Dương" -> "Dĩ An, Bình Dương"
     */
    fun formatDistrictAndProvince(district: String?, province: String?): String {
        val cleanProvince = cleanVietnamProvince(province)
        var cleanDistrict = cleanVietnamDistrict(district)

        if (cleanDistrict.equals(cleanProvince, ignoreCase = true) ||
            cleanDistrict.equals("Hồ Chí Minh", ignoreCase = true) ||
            cleanDistrict.equals("TP. HCM", ignoreCase = true) ||
            cleanDistrict.equals("Ho Chi Minh", ignoreCase = true) ||
            cleanDistrict.equals("Ho Chi Minh City", ignoreCase = true)
        ) {
            cleanDistrict = ""
        }

        return listOf(cleanDistrict, cleanProvince)
            .filter { it.isNotEmpty() }
            .joinToString(", ")
    }

    private fun cleanVietnamDistrict(raw: String?): String {
        var s = raw?.trim().orEmpty()
        if (s.isEmpty()) return ""

        // Keep numeric districts like "Quận 1", "Quận 7", "District 7" -> "Quận 7"
        val engNumDistrict = Regex("""^District\s+(\d+)$""", RegexOption.IGNORE_CASE).matchEntire(s)
        if (engNumDistrict != null) {
            return "Quận ${engNumDistrict.groupValues[1]}"
        }
        if (Regex("""^Quận\s+\d+$""", RegexOption.IGNORE_CASE).matches(s)) {
            return s
        }

        // Remove verbose administrative prefixes for named districts/cities/towns
        val prefixes = listOf(
            "Thành phố ", "TP. ", "TP ", "Quận ", "Huyện ", "Thị xã ",
            "Phường ", "Xã ", "Thị trấn "
        )
        for (p in prefixes) {
            if (s.startsWith(p, ignoreCase = true)) {
                s = s.substring(p.length).trim()
                break
            }
        }
        // Clean English trailing "District" / "City"
        s = s.replace(Regex("""\s+(District|City|Town)$""", RegexOption.IGNORE_CASE), "").trim()
        return s
    }

    private fun cleanVietnamProvince(raw: String?): String {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return ""
        val lower = s.lowercase(Locale.ROOT)
        return when {
            lower.contains("hồ chí minh") || lower.contains("ho chi minh") -> "TP. HCM"
            lower.contains("hà nội") || lower.contains("ha noi") || lower.contains("hanoi") -> "Hà Nội"
            lower.contains("đà nẵng") || lower.contains("da nang") -> "Đà Nẵng"
            lower.contains("hải phòng") || lower.contains("hai phong") -> "Hải Phòng"
            lower.contains("cần thơ") || lower.contains("can tho") -> "Cần Thơ"
            else -> s
                .replace(Regex("""^(Thành phố|Tỉnh)\s+""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""\s+(Province|City)$""", RegexOption.IGNORE_CASE), "")
                .trim()
        }
    }

    /**
     * Pure-Kotlin parser for Open-Meteo forecast JSON (zero external libraries, JVM unit-testable).
     */
    fun parseOpenMeteoJson(
        rawJson: String,
        locationName: String,
        nowMs: Long,
        fallbackIsDay: Boolean = true
    ): WeatherSnapshot? {
        val currentSection = extractObject(rawJson, "current") ?: return null
        val dailySection = extractObject(rawJson, "daily") ?: return null

        val curTemp = extractNumber(currentSection, "temperature_2m")?.roundToInt() ?: return null
        val curCode = extractNumber(currentSection, "weather_code")?.roundToInt() ?: 1
        val isDayNum = extractNumber(currentSection, "is_day")?.roundToInt()
        val isDay = if (isDayNum != null) isDayNum != 0 else fallbackIsDay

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
            isDay = isDay,
            days = days,
            updatedAtMs = nowMs
        )
    }

    /**
     * Parses district + province from an OpenStreetMap Nominatim reverse-geocode JSON response.
     */
    fun parseNominatimDistrictProvince(rawJson: String): String? {
        val addressObj = extractObject(rawJson, "address") ?: return null
        val district = extractSimpleString(addressObj, "city_district")
            ?: extractSimpleString(addressObj, "county")
            ?: extractSimpleString(addressObj, "town")
            ?: extractSimpleString(addressObj, "suburb")
            ?: extractSimpleString(addressObj, "quarter")
        val province = extractSimpleString(addressObj, "city")
            ?: extractSimpleString(addressObj, "state")
            ?: extractSimpleString(addressObj, "region")
        val formatted = formatDistrictAndProvince(district, province)
        return formatted.takeIf { it.isNotEmpty() }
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

    private fun extractSimpleString(obj: String, key: String): String? {
        val regex = Regex(""""$key"\s*:\s*"([^"]+)"""")
        return regex.find(obj)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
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

    private const val LOCATION_FRESHNESS_MS = 5 * 60 * 1000L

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

    fun refreshWeatherSync(context: Context): WeatherSnapshot? {
        val prefs = WidgetPrefs(context)
        val loc = getBestLocation(context)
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

        val locName = resolveDistrictAndProvince(context, lat, lon)
            ?: prefs.loadWeather()?.locationName
            ?: "TP. HCM"

        val urlStr = String.format(
            Locale.US,
            "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f" +
                "&current=temperature_2m,weather_code,is_day" +
                "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
                "&timezone=auto&forecast_days=2",
            lat,
            lon
        )

        val fallbackDay = Calendar.getInstance().get(Calendar.HOUR_OF_DAY) in 6..17
        val json = httpGet(urlStr) ?: return prefs.loadWeather()
        val parsed = WeatherParser.parseOpenMeteoJson(
            rawJson = json,
            locationName = locName,
            nowMs = System.currentTimeMillis(),
            fallbackIsDay = fallbackDay
        ) ?: return prefs.loadWeather()
        prefs.saveWeather(parsed)
        return parsed
    }

    @SuppressLint("MissingPermission")
    private fun getBestLocation(context: Context): Location? {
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

        val now = System.currentTimeMillis()
        if (best != null && (now - best.time) <= LOCATION_FRESHNESS_MS) {
            return best
        }

        // Request a quick fresh fix on Android 11+ if cached location is missing or stale (> 5 min)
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
        return best
    }

    @Suppress("DEPRECATION")
    private fun resolveDistrictAndProvince(context: Context, lat: Double, lon: Double): String? {
        var partialFallback: String? = null

        // 1. Try Android's built-in Geocoder (prioritizing subAdminArea = Quận/Huyện + adminArea = Tỉnh/TP)
        runCatching {
            if (Geocoder.isPresent()) {
                val geocoder = Geocoder(context, Locale("vi", "VN"))
                val list = geocoder.getFromLocation(lat, lon, 1)
                val addr = list?.firstOrNull()
                if (addr != null) {
                    val province = addr.adminArea?.takeIf { it.isNotBlank() }
                        ?: addr.locality?.takeIf { it.isNotBlank() }
                    val district = addr.subAdminArea?.takeIf { it.isNotBlank() }
                        ?: addr.locality?.takeIf {
                            it.isNotBlank() && !it.equals(province, ignoreCase = true)
                        }
                        ?: addr.subLocality?.takeIf { it.isNotBlank() }
                    val formatted = WeatherParser.formatDistrictAndProvince(district, province)
                    if (formatted.contains(",")) {
                        return formatted
                    }
                    if (formatted.isNotEmpty()) {
                        partialFallback = formatted
                    }
                }
            }
        }

        // 2. OpenStreetMap Nominatim reverse geocoder (accurate Vietnam district + province)
        val nomUrl = String.format(
            Locale.US,
            "https://nominatim.openstreetmap.org/reverse?format=jsonv2&lat=%.5f&lon=%.5f&accept-language=vi&zoom=12",
            lat,
            lon
        )
        httpGet(nomUrl)?.let { nomRaw ->
            WeatherParser.parseNominatimDistrictProvince(nomRaw)?.let { formatted ->
                if (formatted.contains(",")) return formatted
                if (partialFallback == null) partialFallback = formatted
            }
        }

        // 3. BigDataCloud free reverse geocoder fallback
        val bdcUrl = String.format(
            Locale.US,
            "https://api.bigdatacloud.net/data/reverse-geocode-client?latitude=%.4f&longitude=%.4f&localityLanguage=vi",
            lat,
            lon
        )
        httpGet(bdcUrl)?.let { raw ->
            val locality = extractSimpleString(raw, "locality")
            val city = extractSimpleString(raw, "city") ?: extractSimpleString(raw, "principalSubdivision")
            val formatted = WeatherParser.formatDistrictAndProvince(locality, city)
            if (formatted.isNotEmpty()) return formatted
        }

        return partialFallback
    }

    private fun extractSimpleString(json: String, key: String): String? {
        val regex = Regex(""""$key"\s*:\s*"([^"]+)"""")
        return regex.find(json)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun httpGet(urlStr: String): String? {
        return try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 7_000
                readTimeout = 9_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "DocThongBao-AndroidWidget/2.1 (Vietnamese Utility App)")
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
