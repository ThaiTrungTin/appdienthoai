package com.thaitrungtin.docthongbao.service

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.thaitrungtin.docthongbao.R
import com.thaitrungtin.docthongbao.data.AppSettings
import com.thaitrungtin.docthongbao.ui.MainActivity

/**
 * 1-tap Quick Settings tile in HyperOS / Android Control Center to toggle
 * Per-App Network Blocking (Chế độ Ẩn thân) without opening the app.
 *
 * Strictly toggles ONLY apps queued in the temporary/blocked list (đỏ mờ <-> đỏ đậm);
 * pinned-but-online apps remain unaffected.
 */
class NetBlockTileService : TileService() {

    private val stateListener: (Boolean) -> Unit = { running -> updateTile(overrideActive = running) }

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
        val currentlyOn = AppNetBlockVpnService.isRunning || (settings.netBlockEnabled && blocked.isNotEmpty())

        if (currentlyOn) {
            settings.netBlockEnabled = false
            AppNetBlockVpnService.stop(this)
            updateTile(overrideActive = false)
            return
        }

        if (blocked.isEmpty() || AppNetBlockVpnService.prepareConsentIntent(this) != null) {
            // Open directly to Apps -> Chặn mạng tab so user can tap Wi-Fi on pinned/selected apps or approve VPN
            val open = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(MainActivity.EXTRA_OPEN_TAB, "net_blocked")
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
        val started = AppNetBlockVpnService.startOrRefresh(this)
        updateTile(overrideActive = started)
    }

    private fun updateTile(overrideActive: Boolean? = null) {
        val tile = qsTile ?: return
        val settings = AppSettings(this)
        val blockedCount = settings.getNetBlockedPackages().size
        val active = overrideActive ?: (AppNetBlockVpnService.isRunning || (settings.netBlockEnabled && blockedCount > 0))

        tile.icon = Icon.createWithResource(this, R.drawable.ic_tile_netblock)
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.netblock_tile_label)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                active -> "Đang chặn ($blockedCount app)"
                blockedCount > 0 -> "Đang tắt · $blockedCount app"
                else -> "Chọn app"
            }
        }
        tile.updateTile()
    }

    companion object {
        fun requestSync(context: Context) {
            runCatching {
                requestListeningState(
                    context.applicationContext,
                    ComponentName(context.applicationContext, NetBlockTileService::class.java)
                )
            }
        }
    }
}
