package com.thaitrungtin.docthongbao.service

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.view.accessibility.AccessibilityEvent
import androidx.core.content.ContextCompat
import com.thaitrungtin.docthongbao.island.IslandOverlayManager

/**
 * Minimalist AccessibilityService whose ONLY role is to provide a TYPE_ACCESSIBILITY_OVERLAY
 * window context so the Smart Dynamic Island capsule wraps seamlessly over the punch-hole camera
 * and the pass-through Lockscreen Widget / Ride-Delivery card displays cleanly on the lockscreen.
 * Never reads screen content or user input (canRetrieveWindowContent=false).
 */
class IslandAccessibilityService : AccessibilityService() {

    private var screenReceiverRegistered = false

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
        registerScreenReceiver()
        IslandOverlayManager.attachAccessibilityHost(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally empty — this service never inspects screen text or user inputs.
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
}
