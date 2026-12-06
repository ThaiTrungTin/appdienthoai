package com.thaitrungtin.docthongbao.service

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.view.accessibility.AccessibilityEvent
import androidx.core.content.ContextCompat
import com.thaitrungtin.docthongbao.island.IslandOverlayManager

/**
 * Minimalist AccessibilityService whose ONLY role is to provide a TYPE_ACCESSIBILITY_OVERLAY
 * window context so the Smart Dynamic Island capsule wraps seamlessly over the punch-hole camera
 * and the pass-through Lockscreen Widget / Ride-Delivery card displays cleanly on the lockscreen.
 * Never reads screen content or user input (canRetrieveWindowContent=false).
 * Uses TYPE_WINDOW_STATE_CHANGED package name solely to tell Home Launcher apart from open apps
 * so the Island does not pop up a duplicate Widget on top of the Home Screen Widget.
 */
class IslandAccessibilityService : AccessibilityService() {

    private var screenReceiverRegistered = false
    private var homeLauncherPackages: Set<String> = DEFAULT_HOME_LAUNCHERS

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_ON -> IslandOverlayManager.onScreenTurnedOn(context)
                Intent.ACTION_USER_PRESENT -> IslandOverlayManager.onDeviceUnlocked(context)
                Intent.ACTION_SCREEN_OFF -> IslandOverlayManager.setScreenInteractive(false)
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        homeLauncherPackages = resolveHomeLauncherPackages()
        registerScreenReceiver()
        IslandOverlayManager.attachAccessibilityHost(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString()?.trim().orEmpty()
        if (pkg.isEmpty() || pkg == "android" || pkg == "com.android.systemui") return
        val lower = pkg.lowercase()
        if (lower.contains("inputmethod") || lower.contains("keyboard") || lower.contains("gboard") || lower.contains("laban")) {
            return
        }
        val cls = event.className?.toString().orEmpty()
        // Ignore our own overlay windows (pill, expanded card, lockscreen widget) so they never alter Home state
        if (pkg == packageName && !cls.startsWith("com.thaitrungtin.docthongbao.ui.")) {
            return
        }
        IslandOverlayManager.setOnHomeLauncher(pkg in homeLauncherPackages)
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

    private fun resolveHomeLauncherPackages(): Set<String> {
        val result = HashSet<String>(DEFAULT_HOME_LAUNCHERS)
        runCatching {
            val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val resolved = packageManager.queryIntentActivities(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
            for (info in resolved) {
                val p = info.activityInfo?.packageName
                if (!p.isNullOrBlank()) result.add(p)
            }
        }
        return result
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
