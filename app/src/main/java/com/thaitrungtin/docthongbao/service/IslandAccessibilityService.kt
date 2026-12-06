package com.thaitrungtin.docthongbao.service

import android.accessibilityservice.AccessibilityService
import android.content.res.Configuration
import android.view.accessibility.AccessibilityEvent
import com.thaitrungtin.docthongbao.island.IslandOverlayManager

/**
 * Minimalist AccessibilityService whose ONLY role is to provide a TYPE_ACCESSIBILITY_OVERLAY
 * window context so the Smart Dynamic Island capsule wraps seamlessly over the punch-hole camera
 * inside the status bar. Never reads screen content or user input (canRetrieveWindowContent=false).
 */
class IslandAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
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
        IslandOverlayManager.detachAccessibilityHost(this)
        super.onDestroy()
    }
}
