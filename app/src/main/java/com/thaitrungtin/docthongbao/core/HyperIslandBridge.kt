package com.thaitrungtin.docthongbao.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import com.thaitrungtin.docthongbao.R
import com.thaitrungtin.docthongbao.data.WidgetPrefs
import com.thaitrungtin.docthongbao.ui.AudioOutputPopupActivity
import com.thaitrungtin.docthongbao.ui.FloatingWidgetPopupActivity
import com.thaitrungtin.docthongbao.widget.HomeInfoWidgetProvider
import com.thaitrungtin.docthongbao.widget.WidgetGraphicRenderer
import java.util.Locale

data class HyperIslandPayloadInput(
    val leftLabel: String,
    val chipText: String,
    val title: String,
    val content: String,
    val progressPercent: Int? = null
)

/**
 * Pure-Kotlin JSON payload builder for Xiaomi HyperOS 3 native HyperIsland (param_v2 + param_island).
 * 100% JVM unit-testable.
 */
object HyperIslandPayloadBuilder {

    const val PIC_KEY_ICON = "miui.focus.pic_icon"

    fun buildParamV2Json(input: HyperIslandPayloadInput): String {
        val left = escapeJson(input.leftLabel.take(16))
        val chip = escapeJson(input.chipText.take(10))
        val title = escapeJson(input.title)
        val content = escapeJson(input.content)
        val ticker = escapeJson("${input.title} · ${input.chipText}")
        val progressBlock = input.progressPercent?.let { p ->
            ""","progressInfo":{"progress":${p.coerceIn(0, 100)},"colorProgress":"#38BDF8"}"""
        }.orEmpty()

        return """{"param_v2":{"protocol":1,"business":"status","updatable":true,"enableFloat":false,"ticker":"$ticker","tickerPic":"$PIC_KEY_ICON","aodTitle":"$chip","aodPic":"$PIC_KEY_ICON","baseInfo":{"title":"$title","content":"$content"},"param_island":{"islandProperty":1,"bigIslandArea":{"imageTextInfoLeft":{"type":1,"picInfo":{"type":1,"pic":"$PIC_KEY_ICON"},"textInfo":{"title":"$left","narrowFont":true}},"textInfo":{"title":"$chip","narrowFont":true}},"smallIslandArea":{"picInfo":{"type":1,"pic":"$PIC_KEY_ICON"}}}$progressBlock}}"""
    }

    fun formatShortChip(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.length <= 8) trimmed else trimmed.take(8)
    }

    private fun escapeJson(s: String): String {
        val sb = StringBuilder(s.length + 8)
        for (ch in s) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch.code < 0x20) sb.append(' ') else sb.append(ch)
            }
        }
        return sb.toString()
    }
}

/**
 * Native bridge pushing live status cards (Delivery, Unread Messages, Headset %, Battery Temp & Widget shortcut)
 * directly into Xiaomi HyperOS 3 native HyperIsland & Android 16 Promoted Live Updates
 * (requiring android.permission.POST_PROMOTED_NOTIFICATIONS in AndroidManifest.xml).
 */
object HyperIslandBridge {

    const val CHANNEL_ID = "doc_thong_bao_hyperisland"
    const val NOTIF_ID = 2048
    const val ACTION_DISMISS_UNREAD = "com.thaitrungtin.docthongbao.hyperisland.DISMISS_UNREAD"
    const val EXTRA_DISMISS_PKG = "extra_dismiss_pkg"

    private const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"
    private const val EXTRA_SHORT_CRITICAL_TEXT = "android.shortCriticalText"
    private const val ACTION_APP_PROMOTION_SETTINGS = "android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS"

    fun canPostPromotedNotifications(context: Context): Boolean {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        val apiResult = runCatching {
            val method = NotificationManager::class.java.getMethod("canPostPromotedNotifications")
            (method.invoke(nm) as? Boolean) ?: false
        }.getOrNull()
        if (apiResult != null) return apiResult
        return canShowXiaomiFocus(context)
    }

    fun canShowXiaomiFocus(context: Context): Boolean {
        return runCatching {
            val uri = Uri.parse("content://miui.statusbar.notification.public")
            val extras = Bundle().apply { putString("package", context.packageName) }
            val result = context.contentResolver.call(uri, "canShowFocus", null, extras)
            result?.getBoolean("canShowFocus", false) ?: false
        }.getOrDefault(false)
    }

    fun openHyperIslandSettings(context: Context) {
        val candidates = listOf(
            Intent(ACTION_APP_PROMOTION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            },
            Intent("miui.intent.action.NOTIFICATION_FOCUS_SETTINGS"),
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
        )
        for (intent in candidates) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val ok = runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (ok) return
        }
    }

    fun cancel(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching { nm.cancel(NOTIF_ID) }
    }

    fun syncNow(context: Context, forceDemoIfIdle: Boolean = false) {
        val prefs = WidgetPrefs(context)
        if (!prefs.hyperIslandNativeEnabled && !forceDemoIfIdle) {
            cancel(context)
            return
        }

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        ensureChannel(context, nm)

        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val widgetPopupIntent = Intent(context, FloatingWidgetPopupActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openWidgetPi = PendingIntent.getActivity(context, 5101, widgetPopupIntent, piFlags)

        val ramBoostIntent = Intent(context, HomeInfoWidgetProvider::class.java).apply {
            action = HomeInfoWidgetProvider.ACTION_BOOST_RAM
        }
        val ramBoostPi = PendingIntent.getBroadcast(context, 5102, ramBoostIntent, piFlags)

        val audioOutputIntent = Intent(context, AudioOutputPopupActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val audioOutputPi = PendingIntent.getActivity(context, 5103, audioOutputIntent, piFlags)

        val deliveries = if (prefs.islandShowDelivery) DeliveryTrackerStore.snapshot() else emptyList()
        val unreadGroups = UnreadNotifStore.groupedApps()
        val hs = DeviceStatusReader.readHeadsetStatus(context)
        val bat = DeviceStatusReader.readPhoneBattery(context)
        val mem = DeviceStatusReader.readSystemMemory(context)
        val weather = prefs.loadWeather()

        val payload: HyperIslandPayloadInput
        val largeIconBmp: Bitmap
        val contentPi: PendingIntent
        val action1: Notification.Action
        val action2: Notification.Action

        when {
            deliveries.isNotEmpty() -> {
                val order = deliveries.first()
                payload = HyperIslandPayloadInput(
                    leftLabel = order.appName,
                    chipText = HyperIslandPayloadBuilder.formatShortChip(order.compactBadge),
                    title = "${order.appName} · ${order.title}",
                    content = order.detail,
                    progressPercent = order.progressPercent
                )
                largeIconBmp = loadAppIconBitmap(context, order.packageName) ?: fallbackDrawableBitmap(context, R.drawable.ic_island_delivery)
                val appLaunchPi = order.contentIntent ?: runCatching {
                    context.packageManager.getLaunchIntentForPackage(order.packageName)?.let { launch ->
                        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        PendingIntent.getActivity(context, 5110, launch, piFlags)
                    }
                }.getOrNull() ?: openWidgetPi
                contentPi = appLaunchPi
                action1 = Notification.Action.Builder(null, "Mở ${order.appName}", appLaunchPi).build()
                action2 = Notification.Action.Builder(null, "Xem Widget", openWidgetPi).build()
            }
            unreadGroups.isNotEmpty() -> {
                val g = unreadGroups.first()
                val shortChip = if (g.appName.length <= 5) "${g.appName} ${g.count}" else "${g.count} tin"
                payload = HyperIslandPayloadInput(
                    leftLabel = g.appName,
                    chipText = HyperIslandPayloadBuilder.formatShortChip(shortChip),
                    title = "${g.appName} (${g.count}) · ${g.latestTitle}",
                    content = g.latestBody.ifBlank { "Có ${g.count} thông báo chưa đọc" }
                )
                largeIconBmp = loadAppIconBitmap(context, g.packageName) ?: fallbackDrawableBitmap(context, R.drawable.ic_notif_small)
                val openMsgPi = g.latestContentIntent ?: runCatching {
                    context.packageManager.getLaunchIntentForPackage(g.packageName)?.let { launch ->
                        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        PendingIntent.getActivity(context, 5111, launch, piFlags)
                    }
                }.getOrNull() ?: openWidgetPi
                val dismissIntent = Intent(context, HomeInfoWidgetProvider::class.java).apply {
                    action = ACTION_DISMISS_UNREAD
                    putExtra(EXTRA_DISMISS_PKG, g.packageName)
                }
                val dismissPi = PendingIntent.getBroadcast(context, 5112, dismissIntent, piFlags)
                contentPi = openMsgPi
                action1 = Notification.Action.Builder(null, "Xem Widget", openWidgetPi).build()
                action2 = Notification.Action.Builder(null, "Ẩn tin", dismissPi).build()
            }
            hs.connected -> {
                val pct = hs.effectivePercent()
                val chip = when {
                    pct != null -> "$pct%"
                    hs.isWired -> "Dây"
                    else -> "Bật"
                }
                payload = HyperIslandPayloadInput(
                    leftLabel = hs.name,
                    chipText = chip,
                    title = "${hs.name} · ${hs.formatCompactBattery()}",
                    content = String.format(
                        Locale.US,
                        "Pin máy %d%% (%.1f°C) · RAM %d%% · Chạm để mở Widget",
                        bat.percent, bat.tempCelsius, mem.ramPercent
                    )
                )
                largeIconBmp = fallbackDrawableBitmap(context, R.drawable.ic_w_headset)
                contentPi = openWidgetPi
                action1 = Notification.Action.Builder(null, "Đầu ra loa/TN", audioOutputPi).build()
                action2 = Notification.Action.Builder(null, "Tăng tốc RAM", ramBoostPi).build()
            }
            else -> {
                val tempShort = String.format(Locale.US, "%.1f°", bat.tempCelsius)
                val weatherPrefix = weather?.let { "${it.currentTemp}° ${it.locationName} · " }.orEmpty()
                payload = HyperIslandPayloadInput(
                    leftLabel = "Nhiệt độ",
                    chipText = tempShort,
                    title = "${weatherPrefix}Pin ${bat.percent}% · $tempShort",
                    content = "RAM ${mem.ramPercent}% (${mem.formatRamDetail()}) · Bộ nhớ ${mem.storagePercent}% · Chạm để mở Widget"
                )
                largeIconBmp = fallbackDrawableBitmap(context, R.drawable.ic_w_temp)
                contentPi = openWidgetPi
                action1 = Notification.Action.Builder(null, "Mở Widget", openWidgetPi).build()
                action2 = Notification.Action.Builder(null, "Tăng tốc RAM", ramBoostPi).build()
            }
        }

        val builder = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_small)
            .setLargeIcon(largeIconBmp)
            .setContentTitle(payload.title)
            .setContentText(payload.content)
            .setStyle(Notification.BigTextStyle().bigText(payload.content))
            .setContentIntent(contentPi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setColorized(false)
            .setGroupSummary(false)
            .setCategory(Notification.CATEGORY_STATUS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(action1)
            .addAction(action2)
        if (payload.progressPercent != null) {
            builder.setProgress(100, payload.progressPercent.coerceIn(0, 100), false)
        }

        // Android 16 (API 36) official framework setter for status-bar Live Update chip text
        runCatching {
            val setter = Notification.Builder::class.java.getMethod("setShortCriticalText", CharSequence::class.java)
            setter.invoke(builder, payload.chipText)
        }

        val extras = Bundle().apply {
            // Android 16 Promoted Ongoing Live Update extras
            putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true)
            putString(EXTRA_SHORT_CRITICAL_TEXT, payload.chipText)
            // Xiaomi HyperOS 3 HyperIsland (Focus Notification param_v2) extras
            putString("miui.focus.param", HyperIslandPayloadBuilder.buildParamV2Json(payload))
            putBundle(
                "miui.focus.pics",
                Bundle().apply {
                    putParcelable(HyperIslandPayloadBuilder.PIC_KEY_ICON, Icon.createWithBitmap(largeIconBmp))
                }
            )
        }
        builder.addExtras(extras)

        runCatching {
            nm.notify(NOTIF_ID, builder.build())
        }
    }

    private fun ensureChannel(context: Context, nm: NotificationManager) {
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.hyperisland_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = context.getString(R.string.hyperisland_channel_desc)
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(channel)
    }

    private fun loadAppIconBitmap(context: Context, pkg: String): Bitmap? {
        val d = runCatching { context.packageManager.getApplicationIcon(pkg) }.getOrNull() ?: return null
        val raw = drawableToBitmap(d, 96)
        return WidgetGraphicRenderer.renderRoundedArtworkBitmap(raw, sizePx = 96, cornerRadiusPx = 24f, isDark = true)
    }

    private fun fallbackDrawableBitmap(context: Context, resId: Int): Bitmap {
        val d = runCatching { context.getDrawable(resId) }.getOrNull()
        return if (d != null) drawableToBitmap(d, 72) else Bitmap.createBitmap(72, 72, Bitmap.Config.ARGB_8888)
    }

    private fun drawableToBitmap(drawable: Drawable, sizePx: Int): Bitmap {
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            return drawable.bitmap
        }
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, sizePx, sizePx)
        drawable.draw(canvas)
        return bmp
    }
}
