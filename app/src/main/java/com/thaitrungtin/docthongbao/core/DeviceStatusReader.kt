package com.thaitrungtin.docthongbao.core

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.thaitrungtin.docthongbao.data.WidgetPrefs
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.roundToInt

data class PhoneBatteryStatus(
    val percent: Int,
    val tempCelsius: Float,
    val isCharging: Boolean,
    val chargingWatts: Int? = null
) {
    fun formatTempOrPowerCompact(): String {
        val tempStr = String.format(Locale.US, "%.1f°", tempCelsius)
        return if (isCharging && chargingWatts != null) {
            "$tempStr·${chargingWatts}W"
        } else {
            "${tempStr}C"
        }
    }

    fun formatPercentWithCharge(): String = when {
        isCharging && chargingWatts != null -> "$percent% ⚡${chargingWatts}W"
        isCharging -> "$percent% ⚡"
        else -> "$percent%"
    }
}

data class SystemMemoryStatus(
    val ramUsedGb: Float,
    val ramTotalGb: Float,
    val ramPercent: Int,
    val storageUsedGb: Float,
    val storageTotalGb: Float,
    val storagePercent: Int
) {
    fun formatRamDetail(): String =
        String.format(Locale.US, "%.1f/%.0f GB", ramUsedGb, ramTotalGb)

    fun formatStorageDetail(): String =
        String.format(Locale.US, "%.0f/%.0f GB", storageUsedGb, storageTotalGb)
}

data class BlePodBattery(
    val leftPercent: Int?,
    val rightPercent: Int?,
    val casePercent: Int?
)

data class HeadsetStatus(
    val connected: Boolean,
    val name: String,
    val batteryPercent: Int?,
    val leftPercent: Int? = null,
    val rightPercent: Int? = null,
    val casePercent: Int? = null,
    val isWired: Boolean = false,
    val deviceAddress: String = ""
) {
    fun hasDetailedBattery(): Boolean =
        leftPercent != null || rightPercent != null || casePercent != null

    /**
     * Best single representative battery % for progress bar & color coding.
     */
    fun effectivePercent(): Int? {
        if (batteryPercent != null) return batteryPercent
        val ears = listOfNotNull(leftPercent, rightPercent)
        if (ears.isNotEmpty()) return ears.min()
        return casePercent
    }

    fun formatCompactBattery(): String {
        val parts = ArrayList<String>(3)
        leftPercent?.let { parts.add("T:$it%") }
        rightPercent?.let { parts.add("P:$it%") }
        casePercent?.let { parts.add("Hộp:$it%") }
        if (parts.isNotEmpty()) return parts.joinToString(" · ")
        batteryPercent?.let { return "Pin $it%" }
        return if (isWired) "Tai nghe dây" else "Đã kết nối"
    }

    /**
     * Ultra-compact right-side badge for the single-line headset tile on the widget.
     */
    fun formatWidgetBadge(): String {
        if (!connected) return "Chưa kết nối"
        val parts = ArrayList<String>(3)
        leftPercent?.let { parts.add("T$it") }
        rightPercent?.let { parts.add("P$it") }
        casePercent?.let { parts.add("H$it") }
        if (parts.isNotEmpty()) return parts.joinToString(" ")
        batteryPercent?.let { return "$it%" }
        return if (isWired) "Dây" else "Bật"
    }
}

/**
 * Pure-Kotlin parser for Apple AirPods / Beats BLE Proximity Pairing battery beacons (0x004C).
 * Zero Android dependencies -> 100% JVM unit-testable.
 */
object AirPodsBleParser {
    const val APPLE_MANUFACTURER_ID = 0x004C

    fun parseManufacturerData(data: ByteArray?): BlePodBattery? {
        if (data == null || data.size < 27) return null
        if ((data[0].toInt() and 0xFF) != 0x07) return null
        if ((data[1].toInt() and 0xFF) != 0x19) return null

        val statusByte = data[5].toInt() and 0xFF
        val flipped = (statusByte and 0x20) == 0

        val byte6 = data[6].toInt() and 0xFF
        val byte7 = data[7].toInt() and 0xFF

        val primaryRaw = (byte6 ushr 4) and 0x0F
        val secondaryRaw = byte6 and 0x0F
        val caseRaw = byte7 and 0x0F

        val leftRaw = if (flipped) secondaryRaw else primaryRaw
        val rightRaw = if (flipped) primaryRaw else secondaryRaw

        val left = decodeNibble(leftRaw)
        val right = decodeNibble(rightRaw)
        val caseBat = decodeNibble(caseRaw)
        if (left == null && right == null && caseBat == null) return null
        return BlePodBattery(leftPercent = left, rightPercent = right, casePercent = caseBat)
    }

    private fun decodeNibble(raw: Int): Int? =
        if (raw in 0..10) (raw * 10).coerceIn(0, 100) else null
}

/**
 * Universally inspects phone battery, RAM, internal storage, and connected Bluetooth/wired
 * headphones (including Left / Right / Case percentages via Android Bluetooth Metadata API
 * and optional short-burst AirPods/Beats BLE proximity reading).
 */
object DeviceStatusReader {

    private const val META_LEFT_BATTERY = 10
    private const val META_RIGHT_BATTERY = 11
    private const val META_CASE_BATTERY = 12

    private const val BLE_PROBE_COOLDOWN_MS = 25_000L
    private const val BLE_PROBE_DURATION_MS = 2_500L

    private val bleProbeRunning = AtomicBoolean(false)
    @Volatile
    private var lastBleProbeElapsedMs = 0L

    fun computeChargingWatts(currentRaw: Int, voltageMv: Int): Int? {
        if (voltageMv <= 0 || currentRaw == Int.MIN_VALUE) return null
        val absCurrent = abs(currentRaw.toLong()).toDouble()
        if (absCurrent < 100.0) return null
        // Android BatteryManager specifies microamperes (µA); guard against rare OEM kernels reporting mA.
        val amps = if (absCurrent >= 10_000.0) absCurrent / 1_000_000.0 else absCurrent / 1_000.0
        val volts = voltageMv / 1_000.0
        val watts = (amps * volts).roundToInt()
        return watts.takeIf { it in 1..240 }
    }

    fun readPhoneBattery(context: Context): PhoneBatteryStatus {
        val intent = context.applicationContext.registerReceiver(
            null,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        )
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val percent = if (level >= 0 && scale > 0) (level * 100 / scale).coerceIn(0, 100) else 0
        val tempTenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 300) ?: 300
        val voltageMv = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val watts = if (charging && status == BatteryManager.BATTERY_STATUS_CHARGING) {
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            val currentNow = runCatching {
                bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: 0
            }.getOrDefault(0)
            computeChargingWatts(currentNow, voltageMv)
        } else {
            null
        }

        return PhoneBatteryStatus(
            percent = percent,
            tempCelsius = tempTenths / 10.0f,
            isCharging = charging,
            chargingWatts = watts
        )
    }

    fun readSystemMemory(context: Context): SystemMemoryStatus {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        val totalRam = mi.totalMem.coerceAtLeast(1L)
        val usedRam = (totalRam - mi.availMem).coerceAtLeast(0L)
        val ramPct = ((usedRam * 100L) / totalRam).toInt().coerceIn(0, 100)
        val ramTotalGb = totalRam / 1_000_000_000f
        val ramUsedGb = usedRam / 1_000_000_000f

        val stat = StatFs(Environment.getDataDirectory().path)
        val totalStorage = stat.totalBytes.coerceAtLeast(1L)
        val usedStorage = (totalStorage - stat.availableBytes).coerceAtLeast(0L)
        val storagePct = ((usedStorage * 100L) / totalStorage).toInt().coerceIn(0, 100)
        val storageTotalGb = totalStorage / 1_000_000_000f
        val storageUsedGb = usedStorage / 1_000_000_000f

        return SystemMemoryStatus(
            ramUsedGb = ramUsedGb,
            ramTotalGb = ramTotalGb,
            ramPercent = ramPct,
            storageUsedGb = storageUsedGb,
            storageTotalGb = storageTotalGb,
            storagePercent = storagePct
        )
    }

    fun hasBluetoothPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.BLUETOOTH_CONNECT
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun hasBluetoothScanPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.BLUETOOTH_SCAN
        ) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    fun readHeadsetStatus(context: Context): HeadsetStatus {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)

        val btAudioDevice = outputs.firstOrNull { d ->
            d.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                d.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    (d.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                        d.type == AudioDeviceInfo.TYPE_BLE_SPEAKER))
        }

        val prefs = WidgetPrefs(context)

        // 1. Try Bluetooth bonded devices with active connection + detailed L/R/Case + overall battery
        if (hasBluetoothPermission(context)) {
            val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            val adapter: BluetoothAdapter? = btManager?.adapter
            if (adapter != null && adapter.isEnabled) {
                val bonded = runCatching { adapter.bondedDevices }.getOrNull().orEmpty()
                val connectedDevices = bonded.filter { isDeviceConnectedReflect(it) }

                val activeAudioName = btAudioDevice?.productName?.toString()?.trim().orEmpty()
                val matched = connectedDevices.firstOrNull { dev ->
                    val name = safeDeviceName(dev)
                    activeAudioName.isNotEmpty() && name.equals(activeAudioName, ignoreCase = true)
                } ?: connectedDevices.firstOrNull()

                if (matched != null) {
                    val name = safeDeviceName(matched).ifEmpty {
                        activeAudioName.ifEmpty { "Tai nghe Bluetooth" }
                    }
                    val address = matched.address.orEmpty()
                    val battery = readBluetoothBatteryLevel(matched)
                        ?: prefs.getCachedHeadsetBattery(address)
                    if (battery != null && address.isNotEmpty()) {
                        prefs.saveHeadsetBattery(address, battery)
                    }

                    // Try Android Fast Pair / OEM Bluetooth Metadata (Left / Right / Case)
                    var left = readBluetoothMetadataBattery(matched, META_LEFT_BATTERY)
                    var right = readBluetoothMetadataBattery(matched, META_RIGHT_BATTERY)
                    var caseBat = readBluetoothMetadataBattery(matched, META_CASE_BATTERY)

                    if (left != null || right != null || caseBat != null) {
                        prefs.saveDetailedHeadsetBattery(address, left, right, caseBat)
                    } else {
                        // Fall back to recent detailed cache (from metadata or AirPods/Beats BLE probe)
                        val cachedDetail = prefs.getDetailedHeadsetBattery(address)
                            ?: prefs.getDetailedHeadsetBattery(WidgetPrefs.KEY_BLE_LATEST)
                        if (cachedDetail != null) {
                            left = cachedDetail.leftPercent
                            right = cachedDetail.rightPercent
                            caseBat = cachedDetail.casePercent
                        }
                    }

                    return HeadsetStatus(
                        connected = true,
                        name = name,
                        batteryPercent = battery,
                        leftPercent = left,
                        rightPercent = right,
                        casePercent = caseBat,
                        isWired = false,
                        deviceAddress = address
                    )
                }
            }
        }

        // 2. Fallback to AudioManager Bluetooth output (works even before BLUETOOTH_CONNECT is granted)
        if (btAudioDevice != null) {
            val name = btAudioDevice.productName?.toString()?.trim().orEmpty()
                .ifEmpty { "Tai nghe Bluetooth" }
            val cachedBle = prefs.getDetailedHeadsetBattery(WidgetPrefs.KEY_BLE_LATEST)
            return HeadsetStatus(
                connected = true,
                name = name,
                batteryPercent = null,
                leftPercent = cachedBle?.leftPercent,
                rightPercent = cachedBle?.rightPercent,
                casePercent = cachedBle?.casePercent,
                isWired = false
            )
        }

        // 3. Wired / USB-C headset
        val wiredDevice = outputs.firstOrNull { d ->
            d.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                d.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                d.type == AudioDeviceInfo.TYPE_USB_HEADSET
        }
        if (wiredDevice != null) {
            return HeadsetStatus(
                connected = true,
                name = "Tai nghe dây",
                batteryPercent = null,
                isWired = true
            )
        }

        return HeadsetStatus(
            connected = false,
            name = "",
            batteryPercent = null,
            isWired = false
        )
    }

    /**
     * Performs a tiny 2.5-second hardware-filtered BLE burst ONLY when a Bluetooth headset is
     * already connected, BLUETOOTH_SCAN is granted, and cooldown has elapsed, to capture
     * Left/Right/Case battery for AirPods/Beats headsets that broadcast BLE proximity beacons.
     * Never scans continuously -> zero background battery impact.
     */
    @SuppressLint("MissingPermission")
    fun triggerQuickBleBatteryProbeIfNeeded(context: Context, onUpdated: () -> Unit) {
        if (!hasBluetoothScanPermission(context)) return
        val appCtx = context.applicationContext
        val status = readHeadsetStatus(appCtx)
        if (!status.connected || status.isWired) return

        val nowElapsed = SystemClock.elapsedRealtime()
        if (nowElapsed - lastBleProbeElapsedMs < BLE_PROBE_COOLDOWN_MS) return
        if (!bleProbeRunning.compareAndSet(false, true)) return
        lastBleProbeElapsedMs = nowElapsed

        val btManager = appCtx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val scanner = btManager?.adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner
        if (scanner == null) {
            bleProbeRunning.set(false)
            return
        }

        val handler = Handler(Looper.getMainLooper())
        var bestRssi = -76
        var bestReading: BlePodBattery? = null

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                if (result.rssi < bestRssi) return
                val mfgData = result.scanRecord?.getManufacturerSpecificData(
                    AirPodsBleParser.APPLE_MANUFACTURER_ID
                ) ?: return
                val parsed = AirPodsBleParser.parseManufacturerData(mfgData) ?: return
                bestRssi = result.rssi
                bestReading = parsed
            }
        }

        val filter = ScanFilter.Builder()
            .setManufacturerData(
                AirPodsBleParser.APPLE_MANUFACTURER_ID,
                byteArrayOf(0x07, 0x19)
            )
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        val started = runCatching {
            scanner.startScan(listOf(filter), settings, callback)
            true
        }.getOrDefault(false)

        if (!started) {
            bleProbeRunning.set(false)
            return
        }

        handler.postDelayed({
            runCatching { scanner.stopScan(callback) }
            bleProbeRunning.set(false)
            val reading = bestReading
            if (reading != null) {
                val prefs = WidgetPrefs(appCtx)
                prefs.saveDetailedHeadsetBattery(
                    WidgetPrefs.KEY_BLE_LATEST,
                    reading.leftPercent,
                    reading.rightPercent,
                    reading.casePercent
                )
                if (status.deviceAddress.isNotEmpty()) {
                    prefs.saveDetailedHeadsetBattery(
                        status.deviceAddress,
                        reading.leftPercent,
                        reading.rightPercent,
                        reading.casePercent
                    )
                }
                onUpdated()
            }
        }, BLE_PROBE_DURATION_MS)
    }

    @SuppressLint("MissingPermission")
    private fun safeDeviceName(device: BluetoothDevice): String {
        return runCatching { device.name?.trim().orEmpty() }.getOrDefault("")
    }

    private fun isDeviceConnectedReflect(device: BluetoothDevice): Boolean {
        return runCatching {
            val m = device.javaClass.getMethod("isConnected")
            (m.invoke(device) as? Boolean) == true
        }.getOrDefault(false)
    }

    private fun readBluetoothBatteryLevel(device: BluetoothDevice): Int? {
        return runCatching {
            val m = device.javaClass.getMethod("getBatteryLevel")
            val level = m.invoke(device) as? Int ?: -1
            level.takeIf { it in 0..100 }
        }.getOrNull()
    }

    private fun readBluetoothMetadataBattery(device: BluetoothDevice, key: Int): Int? {
        return runCatching {
            val m = device.javaClass.getMethod("getMetadata", Int::class.javaPrimitiveType)
            val bytes = m.invoke(device, key) as? ByteArray ?: return@runCatching null
            val text = String(bytes, Charsets.UTF_8).trim()
            text.toIntOrNull()?.takeIf { it in 0..100 }
        }.getOrNull()
    }
}
