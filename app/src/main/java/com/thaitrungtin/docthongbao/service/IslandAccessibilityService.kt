package com.thaitrungtin.docthongbao.service

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import androidx.core.content.ContextCompat
import com.thaitrungtin.docthongbao.island.IslandOverlayManager
import java.util.Locale

/**
 * Minimalist AccessibilityService whose ONLY role is to provide a TYPE_ACCESSIBILITY_OVERLAY
 * window context so the Smart Dynamic Island capsule wraps seamlessly over the punch-hole camera
 * and the pass-through Lockscreen Widget / Ride-Delivery card displays cleanly on the lockscreen.
 * Never reads screen content or user input (canRetrieveWindowContent=false).
 * Uses window package/title metadata solely to distinguish Home Launcher from open apps so the
 * Island never pops up a duplicate Widget on top of the Home Screen Widget.
 */
class IslandAccessibilityService : AccessibilityService() {

    private var screenReceiverRegistered = false
    private var homeLauncherPackages: Set<String> = DEFAULT_HOME_LAUNCHERS
    private var homeLauncherLabels: Set<String> = emptySet()

    @Volatile
    private var lastForegroundPkg: String = ""

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_ON -> IslandOverlayManager.onScreenTurnedOn(context)
                Intent.ACTION_USER_PRESENT -> {
                    IslandOverlayManager.setOnHomeLauncher(isCurrentlyOnHomeScreen())
                    IslandOverlayManager.onDeviceUnlocked(context)
                }
                Intent.ACTION_SCREEN_OFF -> IslandOverlayManager.setScreenInteractive(false)
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        val (pkgs, labels) = resolveHomeLauncherInfo()
        homeLauncherPackages = pkgs
        homeLauncherLabels = labels
        registerScreenReceiver()
        IslandOverlayManager.attachAccessibilityHost(this)
        IslandOverlayManager.setOnHomeLauncher(isCurrentlyOnHomeScreen())
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        when (event?.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                val pkg = event.packageName?.toString()?.trim().orEmpty()
                if (isIgnoredTransientPackage(pkg)) return
                val cls = event.className?.toString().orEmpty()
                // Ignore our own overlay windows (pill, expanded card, lockscreen widget)
                if (pkg == packageName && !cls.startsWith("com.thaitrungtin.docthongbao.ui.")) {
                    return
                }
                lastForegroundPkg = pkg
                IslandOverlayManager.setOnHomeLauncher(isCurrentlyOnHomeScreen())
            }
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> {
                IslandOverlayManager.setOnHomeLauncher(isCurrentlyOnHomeScreen())
            }
        }
    }

    /**
     * Real-time Home Launcher check queried live at the exact moment the user taps the pill.
     * Combines active TYPE_APPLICATION window title (works even after swipe-home gestures or direct
     * unlock without waiting for a new event) with tracked foreground package from TYPE_WINDOW_STATE_CHANGED.
     */
    fun isCurrentlyOnHomeScreen(): Boolean {
        val windowsList = runCatching { windows }.getOrNull().orEmpty()
        val appWindows = windowsList
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .sortedByDescending { it.layer }

        val topWin = appWindows.firstOrNull { it.isFocused }
            ?: appWindows.firstOrNull { it.isActive }
            ?: appWindows.firstOrNull()

        // 1. Most reliable: exact package name of the top-most visible app window (launcher vs Facebook/YouTube...)
        val rootPkg = runCatching { topWin?.root?.packageName?.toString()?.trim() }.getOrNull()
        if (!rootPkg.isNullOrEmpty() && rootPkg != packageName && !isIgnoredTransientPackage(rootPkg)) {
            lastForegroundPkg = rootPkg
            return rootPkg in homeLauncherPackages
        }

        // 2. Fallback: window title
        val topTitle = topWin?.title?.toString()?.trim().orEmpty()
        if (topTitle.isNotEmpty()) {
            val lower = topTitle.lowercase(Locale.ROOT)
            if (isHomeWindowTitle(lower)) return true
            if (homeLauncherLabels.any { lbl -> lbl.isNotEmpty() && lower.contains(lbl) }) return true
        }
        if (lastForegroundPkg.isNotEmpty()) {
            return lastForegroundPkg in homeLauncherPackages
        }
        // Right after service boot/restart with no explicit app title -> assume Home if no named app window
        return topTitle.isEmpty()
    }

    private fun isHomeWindowTitle(lower: String): Boolean {
        return lower == "home" ||
            lower == "trang chủ" ||
            lower == "trang chu" ||
            lower == "desktop" ||
            lower.contains("màn hình chính") ||
            lower.contains("man hinh chinh") ||
            lower.contains("home screen") ||
            lower.contains("trình khởi chạy") ||
            lower.contains("trinh khoi chay") ||
            lower.contains("bàn làm việc") ||
            lower.contains("ban lam viec") ||
            lower.contains("launcher") ||
            lower.contains("miui home")
    }

    private fun isIgnoredTransientPackage(pkg: String): Boolean {
        if (pkg.isEmpty() || pkg in IGNORED_TRANSIENT_PACKAGES) return true
        val lower = pkg.lowercase(Locale.ROOT)
        return lower.contains("inputmethod") ||
            lower.contains("keyboard") ||
            lower.contains("gboard") ||
            lower.contains("laban")
    }

    override fun onInterrupt() = Unit

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        IslandOverlayManager.onConfigurationChanged(newConfig)
    }

    override fun onDestroy() {
        unregisterScreenReceiver()
        IslandOverlayManager.detachAccessibilityHost(this)
        super.onDestroy()
    }

    private fun resolveHomeLauncherInfo(): Pair<Set<String>, Set<String>> {
        val pkgs = HashSet<String>(DEFAULT_HOME_LAUNCHERS)
        val labels = HashSet<String>()
        runCatching {
            val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val resolved = packageManager.queryIntentActivities(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
            for (info in resolved) {
                val p = info.activityInfo?.packageName
                if (!p.isNullOrBlank()) pkgs.add(p)
                val lbl = runCatching { info.loadLabel(packageManager)?.toString()?.trim() }.getOrNull()
                if (!lbl.isNullOrBlank()) labels.add(lbl.lowercase(Locale.ROOT))
            }
        }
        return pkgs to labels
    }

    private fun registerScreenReceiver() {
        if (screenReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        runCatching {
            ContextCompat.registerReceiver(
                this,
                screenReceiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED
            )
            screenReceiverRegistered = true
        }
    }

    private fun unregisterScreenReceiver() {
        if (!screenReceiverRegistered) return
        runCatching { unregisterReceiver(screenReceiver) }
        screenReceiverRegistered = false
    }

    companion object {
        private val IGNORED_TRANSIENT_PACKAGES = setOf(
            "android",
            "com.android.systemui",
            "com.miui.notification",
            "com.miui.aod",
            "com.miui.freeform",
            "com.miui.touchassistant",
            "com.xiaomi.xmsf"
        )

        private val DEFAULT_HOME_LAUNCHERS = setOf(
            "com.miui.home",
            "com.mi.android.globallauncher",
            "com.android.launcher",
            "com.android.launcher3",
            "com.google.android.apps.nexuslauncher",
            "com.sec.android.app.launcher",
            "com.oppo.launcher",
            "com.oplus.launcher",
            "com.bbk.launcher2",
            "com.huawei.android.launcher"
        )
    }
}
