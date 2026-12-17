package com.thaitrungtin.docthongbao.service

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.thaitrungtin.docthongbao.R
import com.thaitrungtin.docthongbao.core.VoiceSpeaker
import com.thaitrungtin.docthongbao.data.AppSettings
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Quick Settings Tile in Android / HyperOS Control Center.
 * Turning OFF completely silences the app (cancels pending speech, stops TTS, stops foreground service).
 * Turning ON restores all saved settings immediately.
 */
class QuickToggleTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTileVisual()
    }

    override fun onClick() {
        super.onClick()
        val settings = AppSettings(this)
        val hasAccess = NotificationReaderService.hasNotificationAccess(this)

        if (!hasAccess) {
            val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pi = PendingIntent.getActivity(
                    this,
                    2001,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                runCatching { startActivityAndCollapse(pi) }
            } else {
                @Suppress("DEPRECATION")
                runCatching { startActivityAndCollapse(intent) }
            }
            refreshTileVisual()
            return
        }

        val newEnabled = !settings.masterEnabled
        settings.masterEnabled = newEnabled

        if (!newEnabled) {
            NotificationReaderService.cancelAllPendingAndStop(this)
            VoiceSpeaker.getInstance(this).shutdown()
        }
        NotificationReaderService.syncServiceFromUi(this)
        notifyMasterStateChanged(newEnabled)
        refreshTileVisual()
    }

    private fun refreshTileVisual() {
        val tile = qsTile ?: return
        val settings = AppSettings(this)
        val hasAccess = NotificationReaderService.hasNotificationAccess(this)

        tile.icon = Icon.createWithResource(this, R.drawable.ic_notif_small)
        tile.label = getString(R.string.tile_voice_label)

        when {
            !hasAccess -> {
                tile.state = Tile.STATE_INACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = getString(R.string.badge_no_perm)
                }
            }
            settings.masterEnabled -> {
                tile.state = Tile.STATE_ACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = getString(R.string.badge_active)
                }
            }
            else -> {
                tile.state = Tile.STATE_INACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = getString(R.string.badge_paused)
                }
            }
        }
        tile.updateTile()
    }

    companion object {
        private val masterListeners = CopyOnWriteArrayList<(Boolean) -> Unit>()

        fun addMasterStateListener(listener: (Boolean) -> Unit) {
            masterListeners.add(listener)
        }

        fun removeMasterStateListener(listener: (Boolean) -> Unit) {
            masterListeners.remove(listener)
        }

        private fun notifyMasterStateChanged(enabled: Boolean) {
            for (listener in masterListeners) {
                listener(enabled)
            }
        }

        fun requestSync(context: Context) {
            runCatching {
                requestListeningState(
                    context.applicationContext,
                    ComponentName(context.applicationContext, QuickToggleTileService::class.java)
                )
            }
        }
    }
}
