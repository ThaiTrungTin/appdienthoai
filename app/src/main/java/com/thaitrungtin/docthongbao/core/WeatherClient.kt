package com.thaitrungtin.docthongbao.core

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.net.Uri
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
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class MetarObservation(
    val icaoId: String,
    val tempCelsius: Int,
    val humidityPercent: Int?,
    val windSpeedKmh: Float?,
    val windDirectionDeg: Int?,
    val distanceKm: Double
)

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

    fun windDirectionVi(degrees: Int): String {
        val norm = ((degrees % 360) + 360) % 360
        val idx = ((norm + 22.5) / 45.0).toInt() % 8
        return when (idx) {
            0 -> "Bắc"
            1 -> "Đông Bắc"
            2 -> "Đông"
            3 -> "Đông Nam"
            4 -> "Nam"
            5 -> "Tây Nam"
            6 -> "Tây"
            else -> "Tây Bắc"
        }
    }

    fun windDirectionShortVi(degrees: Int): String {
        val norm = ((degrees % 360) + 360) % 360
        val idx = ((norm + 22.5) / 45.0).toInt() % 8
        return when (idx) {
            0 -> "Bắc"
            1 -> "Đ.Bắc"
            2 -> "Đông"
            3 -> "Đ.Nam"
            4 -> "Nam"
            5 -> "T.Nam"
            6 -> "Tây"
            else -> "T.Bắc"
        }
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

        val engNumDistrict = Regex("""^District\s+(\d+)$""", RegexOption.IGNORE_CASE).matchEntire(s)
        if (engNumDistrict != null) {
            return "Quận ${engNumDistrict.groupValues[1]}"
        }
        if (Regex("""^Quận\s+\d+$""", RegexOption.IGNORE_CASE).matches(s)) {
            return s
        }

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
     * Pure-Kotlin parser for Open-Meteo forecast JSON including humidity, feels-like,
     * wind speed, wind direction (for live wind compass), and today's min/max range.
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
        val humidity = extractNumber(currentSection, "relative_humidity_2m")?.roundToInt()?.coerceIn(0, 100) ?: -1
        val feelsLike = extractNumber(currentSection, "apparent_temperature")?.roundToInt() ?: Int.MIN_VALUE
        val windSpeed = extractNumber(currentSection, "wind_speed_10m")?.toFloat()?.coerceAtLeast(0f) ?: 0f
        val windDir = extractNumber(currentSection, "wind_direction_10m")?.roundToInt() ?: 0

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
            humidity = humidity,
            feelsLike = feelsLike,
            windSpeedKmh = windSpeed,
            windDirectionDeg = ((windDir % 360) + 360) % 360,
            sourceLabel = "Open-Meteo",
            days = days,
            updatedAtMs = nowMs
        )
    }

    /**
     * Parses district + province from an OpenStreetMap Nominatim reverse-geocode JSON response.
     * Strictly prioritizes city_district / county / town (Quận/Huyện/TP Thủ Đức) over suburb/ward.
     */
    fun parseNominatimDistrictProvince(rawJson: String): String? {
        val addressObj = extractObject(rawJson, "address") ?: return null
        val district = extractSimpleString(addressObj, "city_district")
            ?: extractSimpleString(addressObj, "county")
            ?: extractSimpleString(addressObj, "town")
            ?: extractSimpleString(addressObj, "municipality")
            ?: extractSimpleString(addressObj, "suburb")
        val province = extractSimpleString(addressObj, "city")
            ?: extractSimpleString(addressObj, "state")
            ?: extractSimpleString(addressObj, "region")
        val formatted = formatDistrictAndProvince(district, province)
        return formatted.takeIf { it.isNotEmpty() }
    }

    /**
     * Parses min/max range strings from OEM Weather providers (e.g. "25°/34°", "34°/25°", "25~34").
     */
    fun parseTemperatureRange(raw: String?): Pair<Int, Int>? {
        if (raw.isNullOrBlank()) return null
        val nums = Regex("""-?\d+""").findAll(raw).mapNotNull { it.value.toIntOrNull() }.toList()
        if (nums.size < 2) return null
        val lo = minOf(nums[0], nums[1])
        val hi = maxOf(nums[0], nums[1])
        return lo to hi
    }

    /**
     * Magnus-Tetens formula converting real station temperature & dewpoint (°C) to relative humidity (%).
     */
    fun calculateRelativeHumidity(tempC: Double, dewpointC: Double): Int {
        val satDew = exp((17.625 * dewpointC) / (243.04 + dewpointC))
        val satTemp = exp((17.625 * tempC) / (243.04 + tempC))
        if (satTemp <= 0.0) return 0
        return ((100.0 * satDew) / satTemp).roundToInt().coerceIn(0, 100)
    }

    /**
     * Parses official NOAA AviationWeather METAR JSON array and selects the closest live airport
     * meteorological station within 55 km (e.g. VVTS Tân Sơn Nhất for TP. HCM / Thủ Đức).
     */
    fun parseClosestMetarJson(
        rawJson: String,
        userLat: Double,
        userLon: Double,
        maxDistanceKm: Double = 55.0
    ): MetarObservation? {
        val trimmed = rawJson.trim()
        if (!trimmed.startsWith("[")) return null
        var best: MetarObservation? = null
        var i = 0
        while (i < trimmed.length) {
            if (trimmed[i] == '{') {
                var depth = 0
                val start = i
                var end = -1
                for (j in i until trimmed.length) {
                    when (trimmed[j]) {
                        '{' -> depth++
                        '}' -> {
                            depth--
                            if (depth == 0) {
                                end = j
                                break
                            }
                        }
                    }
                }
                if (end < 0) break
                val obj = trimmed.substring(start, end + 1)
                parseSingleMetarObject(obj, userLat, userLon)?.let { obs ->
                    if (obs.distanceKm <= maxDistanceKm &&
                        (best == null || obs.distanceKm < best!!.distanceKm)
                    ) {
                        best = obs
                    }
                }
                i = end + 1
            } else {
                i++
            }
        }
        return best
    }

    private fun parseSingleMetarObject(obj: String, userLat: Double, userLon: Double): MetarObservation? {
        val icao = extractSimpleString(obj, "icaoId") ?: return null
        val temp = extractNumber(obj, "temp") ?: return null
        val stLat = extractNumber(obj, "lat") ?: return null
        val stLon = extractNumber(obj, "lon") ?: return null
        val dewp = extractNumber(obj, "dewp")
        val humidity = dewp?.let { calculateRelativeHumidity(temp, it) }
        val wspdKnots = extractNumber(obj, "wspd")
        val windKmh = wspdKnots?.let { (it * 1.852).toFloat().coerceAtLeast(0f) }
        val wdir = extractNumber(obj, "wdir")?.roundToInt()?.let { ((it % 360) + 360) % 360 }
        val dist = haversineKm(userLat, userLon, stLat, stLon)
        return MetarObservation(
            icaoId = icao,
            tempCelsius = temp.roundToInt(),
            humidityPercent = humidity,
            windSpeedKmh = windKmh,
            windDirectionDeg = wdir,
            distanceKm = dist
        )
    }

    private fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * r * asin(sqrt(a.coerceIn(0.0, 1.0)))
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

private data class OemWeatherOverlay(
    val cityName: String?,
    val currentTemp: Int?,
    val minTemp: Int?,
    val maxTemp: Int?,
    val humidity: Int?
)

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

        // Attempt optional read of built-in Xiaomi/HyperOS Weather ContentProvider if OEM allows it
        val oemOverlay = tryReadSystemWeatherProvider(context)
        // Fetch live nearby airport weather station (METAR, e.g. VVTS Tân Sơn Nhất) for ground-truth temp & humidity
        val metar = fetchClosestMetar(lat, lon)

        val locName = resolveDistrictAndProvince(context, lat, lon, oemOverlay?.cityName)
            ?: prefs.loadWeather()?.locationName
            ?: "TP. HCM"

        val urlStr = String.format(
            Locale.US,
            "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f" +
                "&current=temperature_2m,relative_humidity_2m,apparent_temperature,weather_code,is_day,wind_speed_10m,wind_direction_10m" +
                "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
                "&timezone=auto&forecast_days=2",
            lat,
            lon
        )

        val fallbackDay = Calendar.getInstance().get(Calendar.HOUR_OF_DAY) in 6..17
        val json = httpGet(urlStr)
        val base = if (json != null) {
            WeatherParser.parseOpenMeteoJson(
                rawJson = json,
                locationName = locName,
                nowMs = System.currentTimeMillis(),
                fallbackIsDay = fallbackDay
            )
        } else {
            prefs.loadWeather()
        } ?: return null

        val withMetar = mergeWithMetar(base, metar)
        val merged = mergeWithOemWeather(withMetar, oemOverlay, locName)
        prefs.saveWeather(merged)
        return merged
    }

    private fun fetchClosestMetar(lat: Double, lon: Double): MetarObservation? {
        val url = String.format(
            Locale.US,
            "https://aviationweather.gov/api/data/metar?bbox=%.3f,%.3f,%.3f,%.3f&format=json",
            lat - 0.45,
            lon - 0.45,
            lat + 0.45,
            lon + 0.45
        )
        val raw = httpGet(url) ?: return null
        return WeatherParser.parseClosestMetarJson(raw, lat, lon)
    }

    private fun mergeWithMetar(base: WeatherSnapshot, metar: MetarObservation?): WeatherSnapshot {
        if (metar == null) return base
        val curTemp = metar.tempCelsius
        val adjustedDays = if (base.days.isNotEmpty()) {
            val d0 = base.days[0]
            val fixedD0 = d0.copy(
                minTemp = minOf(d0.minTemp, curTemp),
                maxTemp = maxOf(d0.maxTemp, curTemp)
            )
            listOf(fixedD0) + base.days.drop(1)
        } else {
            base.days
        }
        return base.copy(
            currentTemp = curTemp,
            humidity = metar.humidityPercent ?: base.humidity,
            windSpeedKmh = metar.windSpeedKmh ?: base.windSpeedKmh,
            windDirectionDeg = metar.windDirectionDeg ?: base.windDirectionDeg,
            sourceLabel = "Trạm ${metar.icaoId}",
            days = adjustedDays
        )
    }

    private fun mergeWithOemWeather(
        base: WeatherSnapshot,
        oem: OemWeatherOverlay?,
        locName: String
    ): WeatherSnapshot {
        if (oem == null) return base.copy(locationName = locName)
        val mergedDays = if (oem.minTemp != null && oem.maxTemp != null && base.days.isNotEmpty()) {
            val d0 = base.days[0].copy(minTemp = oem.minTemp, maxTemp = oem.maxTemp)
            listOf(d0) + base.days.drop(1)
        } else {
            base.days
        }
        return base.copy(
            locationName = locName,
            currentTemp = oem.currentTemp ?: base.currentTemp,
            humidity = oem.humidity ?: base.humidity,
            sourceLabel = "Thời tiết máy",
            days = mergedDays
        )
    }

    /**
     * Safely probes built-in Xiaomi/MIUI/HyperOS Weather ContentProvider (`content://weather/weather`).
     * Returns null immediately with zero errors if the ROM restricts access (Android 14/15 HyperOS).
     */
    private fun tryReadSystemWeatherProvider(context: Context): OemWeatherOverlay? {
        return runCatching {
            val uri = Uri.parse("content://weather/weather")
            context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                if (!c.moveToFirst()) return@use null
                fun colStr(vararg names: String): String? {
                    for (n in names) {
                        val idx = c.getColumnIndex(n)
                        if (idx >= 0) {
                            val v = runCatching { c.getString(idx) }.getOrNull()?.trim()
                            if (!v.isNullOrEmpty()) return v
                        }
                    }
                    return null
                }
                val city = colStr("city_name", "city")
                val tempStr = colStr("temperature", "temp")
                val temp = tempStr?.let { Regex("""-?\d+""").find(it)?.value?.toIntOrNull() }
                val range = WeatherParser.parseTemperatureRange(
                    colStr("temperature_range", "temp_range")
                )
                val humStr = colStr("humidity", "aqi_humidity")
                val hum = humStr?.let { Regex("""\d+""").find(it)?.value?.toIntOrNull() }?.takeIf { it in 0..100 }
                if (temp == null && range == null && hum == null) return@use null
                OemWeatherOverlay(
                    cityName = city,
                    currentTemp = temp,
                    minTemp = range?.first,
                    maxTemp = range?.second,
                    humidity = hum
                )
            }
        }.getOrNull()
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
    private fun resolveDistrictAndProvince(
        context: Context,
        lat: Double,
        lon: Double,
        oemCityHint: String?
    ): String? {
        var wardFallback: String? = null
        var provinceHint: String? = null

        // 1. Try Android's Geocoder — accept ONLY true District (subAdminArea / distinct locality),
        // NEVER prematurely return a Ward (subLocality like "Hiệp Bình") before checking Nominatim!
        runCatching {
            if (Geocoder.isPresent()) {
                val geocoder = Geocoder(context, Locale("vi", "VN"))
                val list = geocoder.getFromLocation(lat, lon, 1)
                val addr = list?.firstOrNull()
                if (addr != null) {
                    val province = addr.adminArea?.takeIf { it.isNotBlank() }
                        ?: addr.locality?.takeIf { it.isNotBlank() }
                    provinceHint = province

                    val trueDistrict = addr.subAdminArea?.takeIf { it.isNotBlank() }
                        ?: addr.locality?.takeIf {
                            it.isNotBlank() && !it.equals(province, ignoreCase = true)
                        }
                        ?: oemCityHint?.takeIf { it.isNotBlank() }

                    if (!trueDistrict.isNullOrBlank()) {
                        val formatted = WeatherParser.formatDistrictAndProvince(trueDistrict, province)
                        if (formatted.contains(",")) return formatted
                    }

                    // Keep ward as last-resort fallback only
                    val ward = addr.subLocality?.takeIf { it.isNotBlank() }
                    if (!ward.isNullOrBlank() || !province.isNullOrBlank()) {
                        wardFallback = WeatherParser.formatDistrictAndProvince(ward, province)
                    }
                }
            }
        }

        // 2. OpenStreetMap Nominatim reverse geocoder (returns accurate Vietnam Quận/Huyện + Tỉnh/TP)
        val nomUrl = String.format(
            Locale.US,
            "https://nominatim.openstreetmap.org/reverse?format=jsonv2&lat=%.5f&lon=%.5f&accept-language=vi&zoom=12",
            lat,
            lon
        )
        httpGet(nomUrl)?.let { nomRaw ->
            WeatherParser.parseNominatimDistrictProvince(nomRaw)?.let { formatted ->
                if (formatted.contains(",")) return formatted
                if (wardFallback == null) wardFallback = formatted
            }
        }

        // 3. Combine OEM Weather district hint + Geocoder province if available
        if (!oemCityHint.isNullOrBlank()) {
            val combined = WeatherParser.formatDistrictAndProvince(oemCityHint, provinceHint)
            if (combined.isNotEmpty()) return combined
        }

        // 4. BigDataCloud fallback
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
            if (formatted.contains(",")) return formatted
        }

        return wardFallback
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
                setRequestProperty("User-Agent", "DocThongBao-AndroidWidget/2.2 (Vietnamese Utility App)")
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
