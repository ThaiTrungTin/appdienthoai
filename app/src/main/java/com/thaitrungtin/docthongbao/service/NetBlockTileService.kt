package com.thaitrungtin.docthongbao.service

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.thaitrungtin.docthongbao.data.AppSettings
import com.thaitrungtin.docthongbao.ui.MainActivity

/**
 * 1-tap Quick Settings tile in HyperOS / Android Control Center to toggle
 * Per-App Network Blocking (Chế độ Ẩn thân) without opening the app.
 */
class NetBlockTileService : TileService() {

    private val stateListener: (Boolean) -> Unit = { updateTile() }

    override fun onStartListening() {
        super.onStartListening()
        AppNetBlockVpnService.addStateListener(stateListener)
        updateTile()
    }

    override fun onStopListening() {
        AppNetBlockVpnService.removeStateListener(stateListener)
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        val settings = AppSettings(this)
        val blocked = settings.getNetBlockedPackages()
        val currentlyOn = AppNetBlockVpnService.isRunning || settings.netBlockEnabled

        if (currentlyOn) {
            settings.netBlockEnabled = false
            AppNetBlockVpnService.stop(this)
            updateTile()
            return
        }

        if (blocked.isEmpty() || AppNetBlockVpnService.prepareConsentIntent(this) != null) {
            // Need user to pick blocked apps or approve 1-time Android VPN dialog
            val open = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(MainActivity.EXTRA_OPEN_TAB, "apps")
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    val pi = PendingIntent.getActivity(
                        this,
                        6201,
                        open,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    startActivityAndCollapse(pi)
                } else {
                    @Suppress("DEPRECATION")
                    startActivityAndCollapse(open)
                }
            }
            return
        }

        settings.netBlockEnabled = true
        AppNetBlockVpnService.startOrRefresh(this)
        updateTile()
    }

    private fun updateTile() {
        val tile = qsTile ?: return
        val settings = AppSettings(this)
        val blockedCount = settings.getNetBlockedPackages().size
        val active = AppNetBlockVpnService.isRunning

        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "Chặn mạng"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                active -> "Ẩn thân ($blockedCount app)"
                blockedCount > 0 -> "Tắt · $blockedCount app"
                else -> "Chọn app"
            }
        }
        tile.updateTile()
    }
}
