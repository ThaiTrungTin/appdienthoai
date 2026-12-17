package com.thaitrungtin.docthongbao.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.thaitrungtin.docthongbao.R
import com.thaitrungtin.docthongbao.core.NetBlockPolicy
import com.thaitrungtin.docthongbao.data.AppSettings
import com.thaitrungtin.docthongbao.ui.MainActivity
import java.io.FileInputStream
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 100% local-only per-app network firewall using Android's official VpnService.
 *
 * Only packages explicitly chosen by the user are routed via Builder.addAllowedApplication(pkg)
 * into a local blackhole TUN interface (blocking IPv4, IPv6, and DNS). All other apps — including
 * Google Play Services (FCM) and Xiaomi Push — completely bypass the VPN at 100% native speed.
 * Zero remote servers, zero telemetry, ~0% standby CPU via kernel-blocking TUN drain.
 */
class AppNetBlockVpnService : VpnService() {

    @Volatile
    private var tunInterface: ParcelFileDescriptor? = null

    @Volatile
    private var drainThread: Thread? = null

    @Volatile
    private var drainActive = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_STOP) {
            AppSettings(this).netBlockEnabled = false
            tearDownVpnAndStop()
            return START_NOT_STICKY
        }

        val settings = AppSettings(this)
        if (!settings.netBlockEnabled) {
            tearDownVpnAndStop()
            return START_NOT_STICKY
        }

        val effective = resolveInstalledBlockedPackages(settings)
        if (effective.isEmpty()) {
            settings.netBlockEnabled = false
            tearDownVpnAndStop()
            return START_NOT_STICKY
        }

        val ok = establishBlackholeTunnel(effective)
        if (!ok) {
            settings.netBlockEnabled = false
            tearDownVpnAndStop()
            return START_NOT_STICKY
        }

        startForegroundStatus(effective)
        setRunningState(true, effective.size)
        NetBlockTileService.requestSync(this)
        return START_STICKY
    }

    override fun onRevoke() {
        // User activated another VPN app or revoked VPN consent from Android System Settings
        AppSettings(this).netBlockEnabled = false
        tearDownVpnAndStop()
        super.onRevoke()
    }

    override fun onDestroy() {
        stopDrainAndCloseTun()
        setRunningState(false, 0)
        NetBlockTileService.requestSync(this)
        super.onDestroy()
    }

    private fun resolveInstalledBlockedPackages(settings: AppSettings): List<String> {
        val selected = settings.getNetBlockedPackages()
        if (selected.isEmpty()) return emptyList()
        val installed = runCatching {
            packageManager.getInstalledApplications(0).mapNotNull { it.packageName }.toSet()
        }.getOrDefault(emptySet())
        return NetBlockPolicy.resolveEffectiveBlockedPackages(
            selectedPackages = selected,
            installedPackages = installed,
            ownPackageName = packageName
        )
    }

    private fun establishBlackholeTunnel(targetPackages: List<String>): Boolean {
        stopDrainAndCloseTun()
        if (targetPackages.isEmpty()) return false

        val builder = Builder()
            .setSession(getString(R.string.netblock_vpn_session))
            .setMtu(1500)
            .addAddress(LOCAL_IPV4_ADDR, 32)
            .addRoute("0.0.0.0", 0)
            .addDnsServer(LOCAL_IPV4_DNS)

        // Block IPv6 & IPv6 DNS too so blocked apps cannot leak over cellular 4G/5G IPv6
        runCatching {
            builder.addAddress(LOCAL_IPV6_ADDR, 128)
            builder.addRoute("::", 0)
            builder.addDnsServer(LOCAL_IPV6_DNS)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            builder.setMetered(false)
        }

        var addedCount = 0
        for (pkg in targetPackages) {
            val added = runCatching {
                builder.addAllowedApplication(pkg)
                true
            }.getOrDefault(false)
            if (added) addedCount++
        }

        // CRITICAL SAFETY GUARD: Never establish a global VPN if 0 target apps were added!
        if (addedCount == 0) return false

        val pfd = runCatching { builder.establish() }.getOrNull() ?: return false
        tunInterface = pfd
        startPacketDrainThread(pfd)
        return true
    }

    private fun startPacketDrainThread(pfd: ParcelFileDescriptor) {
        drainActive = true
        val t = Thread({
            val buf = ByteArray(4096)
            try {
                FileInputStream(pfd.fileDescriptor).use { fis ->
                    while (drainActive && !Thread.currentThread().isInterrupted) {
                        val n = fis.read(buf)
                        if (n < 0) break
                        // Packets from blocked apps are intentionally discarded (local sinkhole)
                    }
                }
            } catch (_: Throwable) {
                // Normal exit when tunInterface is closed on stop/refresh
            }
        }, "NetBlockSinkhole")
        t.isDaemon = true
        drainThread = t
        t.start()
    }

    private fun stopDrainAndCloseTun() {
        drainActive = false
        val pfd = tunInterface
        tunInterface = null
        runCatching { pfd?.close() }
        val t = drainThread
        drainThread = null
        runCatching { t?.interrupt() }
    }

    private fun tearDownVpnAndStop() {
        stopDrainAndCloseTun()
        setRunningState(false, 0)
        NetBlockTileService.requestSync(this)
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
        stopSelf()
    }

    private fun startForegroundStatus(blockedPackages: List<String>) {
        ensureChannel()
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPi = PendingIntent.getActivity(this, 6101, openAppIntent, piFlags)

        val stopIntent = Intent(this, AppNetBlockVpnService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPi = PendingIntent.getService(this, 6102, stopIntent, piFlags)

        val names = blockedPackages.map { pkg ->
            runCatching {
                val ai = packageManager.getApplicationInfo(pkg, 0)
                packageManager.getApplicationLabel(ai)?.toString()?.trim().orEmpty().ifEmpty { pkg }
            }.getOrDefault(pkg)
        }
        val summary = NetBlockPolicy.formatBlockedSummary(names)

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_net_blocked)
            .setContentTitle("Đang chặn mạng ${blockedPackages.size} ứng dụng (Ẩn thân)")
            .setContentText("$summary · Thông báo FCM vẫn hoạt động bình thường")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setContentIntent(openPi)
            .addAction(0, "Tắt chặn", stopPi)
            .build()

        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }

        runCatching {
            ServiceCompat.startForeground(this, VPN_NOTIF_ID, notification, fgsType)
        }
    }

    private fun ensureChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.netblock_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.netblock_channel_desc)
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
        }
        nm.createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_ID = "doc_thong_bao_netblock_vpn"
        const val ACTION_START = "com.thaitrungtin.docthongbao.netblock.START"
        const val ACTION_STOP = "com.thaitrungtin.docthongbao.netblock.STOP"
        private const val VPN_NOTIF_ID = 2099
        private const val LOCAL_IPV4_ADDR = "10.215.173.1"
        private const val LOCAL_IPV4_DNS = "10.215.173.2"
        private const val LOCAL_IPV6_ADDR = "fd00:1:fd00:1:fd00:1:fd00:1"
        private const val LOCAL_IPV6_DNS = "fd00:1:fd00:1:fd00:1:fd00:2"

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var activeBlockedCount: Int = 0
            private set

        private val stateListeners = CopyOnWriteArrayList<(Boolean) -> Unit>()

        fun addStateListener(listener: (Boolean) -> Unit) {
            if (!stateListeners.contains(listener)) stateListeners.add(listener)
        }

        fun removeStateListener(listener: (Boolean) -> Unit) {
            stateListeners.remove(listener)
        }

        private fun setRunningState(running: Boolean, count: Int) {
            isRunning = running
            activeBlockedCount = count
            for (l in stateListeners) {
                runCatching { l(running) }
            }
        }

        /**
         * Returns null if VPN consent is already granted (can start immediately without prompting),
         * or a system consent Intent to launch via startActivityForResult.
         */
        fun prepareConsentIntent(context: Context): Intent? =
            runCatching { prepare(context.applicationContext) }.getOrNull()

        fun startOrRefresh(context: Context): Boolean {
            val appCtx = context.applicationContext
            val settings = AppSettings(appCtx)
            if (!settings.netBlockEnabled || settings.getNetBlockedPackages().isEmpty()) {
                stop(appCtx)
                return false
            }
            if (prepareConsentIntent(appCtx) != null) {
                return false
            }
            val intent = Intent(appCtx, AppNetBlockVpnService::class.java).apply {
                action = ACTION_START
            }
            return runCatching {
                ContextCompat.startForegroundService(appCtx, intent)
                true
            }.getOrDefault(false)
        }

        fun stop(context: Context) {
            val appCtx = context.applicationContext
            if (!isRunning) {
                setRunningState(false, 0)
                NetBlockTileService.requestSync(appCtx)
                return
            }
            val intent = Intent(appCtx, AppNetBlockVpnService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { appCtx.startService(intent) }
                .onFailure { runCatching { appCtx.stopService(intent) } }
            NetBlockTileService.requestSync(appCtx)
        }
    }
}
