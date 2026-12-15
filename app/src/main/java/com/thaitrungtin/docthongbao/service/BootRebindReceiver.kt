package com.thaitrungtin.docthongbao.service

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.service.notification.NotificationListenerService
import com.thaitrungtin.docthongbao.data.AppSettings

/**
 * Automatically asks Android to rebind the NotificationListenerService after device boot
 * or right after an in-place APK upgrade, so the user does not have to reopen the app.
 */
class BootRebindReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action !in SUPPORTED_ACTIONS) return

        val settings = AppSettings(context)
        if (settings.netBlockEnabled && settings.getNetBlockedPackages().isNotEmpty()) {
            AppNetBlockVpnService.startOrRefresh(context)
        }

        if (!settings.masterEnabled) return
        if (!NotificationReaderService.hasNotificationAccess(context)) return

        runCatching {
            NotificationListenerService.requestRebind(
                ComponentName(context, NotificationReaderService::class.java)
            )
        }
    }

    companion object {
        private val SUPPORTED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON"
        )
    }
}
