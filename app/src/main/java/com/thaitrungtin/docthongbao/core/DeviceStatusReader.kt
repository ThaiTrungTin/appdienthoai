package com.thaitrungtin.docthongbao.core

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.thaitrungtin.docthongbao.data.WidgetPrefs

data class PhoneBatteryStatus(
    val percent: Int,
    val tempCelsius: Float,
    val isCharging: Boolean
)

data class HeadsetStatus(
    val connected: Boolean,
    val name: String,
    val batteryPercent: Int?,
    val isWired: Boolean
)

/**
 * Universally inspects phone battery + connected Bluetooth/wired headphones across all brands
 * (AirPods, Xiaomi/Redmi/Poco Buds, Samsung Buds, Sony, JBL, Anker, generic Bluetooth, wired USB-C).
 * Zero continuous BLE scanning -> zero background battery drain.
 */
object DeviceStatusReader {

    fun readPhoneBattery(context: Context): PhoneBatteryStatus {
        val intent = context.applicationContext.registerReceiver(
            null,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        )
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val percent = if (level >= 0 && scale > 0) (level * 100 / scale).coerceIn(0, 100) else 0
        val tempTenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 300) ?: 300
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        return PhoneBatteryStatus(
            percent = percent,
            tempCelsius = tempTenths / 10.0f,
            isCharging = charging
        )
    }

    fun hasBluetoothPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.BLUETOOTH_CONNECT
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

        // 1. Try Bluetooth bonded devices with active connection + battery level
        if (hasBluetoothPermission(context)) {
            val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            val adapter: BluetoothAdapter? = btManager?.adapter
            if (adapter != null && adapter.isEnabled) {
                val prefs = WidgetPrefs(context)
                val bonded = runCatching { adapter.bondedDevices }.getOrNull().orEmpty()
                val connectedDevices = bonded.filter { isDeviceConnectedReflect(it) }

                // Prefer the device matching active audio output name/address if present
                val activeAudioName = btAudioDevice?.productName?.toString()?.trim().orEmpty()
                val matched = connectedDevices.firstOrNull { dev ->
                    val name = safeDeviceName(dev)
                    activeAudioName.isNotEmpty() && name.equals(activeAudioName, ignoreCase = true)
                } ?: connectedDevices.firstOrNull()

                if (matched != null) {
                    val name = safeDeviceName(matched).ifEmpty {
                        activeAudioName.ifEmpty { "Tai nghe Bluetooth" }
                    }
                    val battery = readBluetoothBatteryLevel(matched)
                        ?: prefs.getCachedHeadsetBattery(matched.address)
                    if (battery != null) {
                        prefs.saveHeadsetBattery(matched.address, battery)
                    }
                    return HeadsetStatus(
                        connected = true,
                        name = name,
                        batteryPercent = battery,
                        isWired = false
                    )
                }
            }
        }

        // 2. Fallback to AudioManager Bluetooth output (works even before BLUETOOTH_CONNECT is granted!)
        if (btAudioDevice != null) {
            val name = btAudioDevice.productName?.toString()?.trim().orEmpty()
                .ifEmpty { "Tai nghe Bluetooth" }
            return HeadsetStatus(
                connected = true,
                name = name,
                batteryPercent = null,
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
}
