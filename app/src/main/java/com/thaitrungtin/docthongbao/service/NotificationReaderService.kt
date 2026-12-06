package com.thaitrungtin.docthongbao.service

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import com.thaitrungtin.docthongbao.core.FilterInput
import com.thaitrungtin.docthongbao.core.NotificationDeduplicator
import com.thaitrungtin.docthongbao.core.NotificationFilter
import com.thaitrungtin.docthongbao.core.NotificationFormatter
import com.thaitrungtin.docthongbao.core.NotificationPayload
import com.thaitrungtin.docthongbao.core.SpeechOptions
import com.thaitrungtin.docthongbao.core.VoiceSpeaker
import com.thaitrungtin.docthongbao.data.AppPriority
import com.thaitrungtin.docthongbao.data.AppSettings
import com.thaitrungtin.docthongbao.data.SpeechLogEntry
import com.thaitrungtin.docthongbao.data.SpeechLogStore
import java.util.Calendar
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

class NotificationReaderService : NotificationListenerService() {

    private lateinit var settings: AppSettings
    private lateinit var speaker: VoiceSpeaker
    private val mainHandler = Handler(Looper.getMainLooper())
    private val deduplicator = NotificationDeduplicator()
    private val pendingTasks: MutableSet<Runnable> =
        Collections.newSetFromMap(ConcurrentHashMap())

    override fun onCreate() {
        super.onCreate()
        settings = AppSettings(this)
        speaker = VoiceSpeaker.getInstance(this)
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        setConnected(true)
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        setConnected(false)
        cancelPendingTasks()
    }

    override fun onDestroy() {
        setConnected(false)
        cancelPendingTasks()
        speaker.shutdown()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?, rankingMap: RankingMap?) {
        if (sbn == null) return
        if (!settings.masterEnabled) return

        val pkg = sbn.packageName ?: return
        val notification = sbn.notification ?: return
        val extras = notification.extras

        val explicitPriority = settings.getExplicitPriority(pkg)
        val importance = extractImportance(sbn.key, rankingMap)

        val progressMax = extras?.getInt(Notification.EXTRA_PROGRESS_MAX, 0) ?: 0
        val progressIndeterminate =
            extras?.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false) ?: false

        val filterInput = FilterInput(
            packageName = pkg,
            ownPackageName = packageName,
            isOngoing = sbn.isOngoing || (notification.flags and Notification.FLAG_ONGOING_EVENT) != 0,
            isForegroundService = (notification.flags and Notification.FLAG_FOREGROUND_SERVICE) != 0,
            isGroupSummary = (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0,
            hasProgress = progressMax > 0 || progressIndeterminate,
            category = notification.category,
            importance = importance,
            explicitPriority = explicitPriority
        )

        if (NotificationFilter.skipReason(filterInput) != null) {
            return
        }

        val priority = explicitPriority ?: settings.defaultUnlistedPriority
        if (priority == AppPriority.MUTED) {
            return
        }

        val rawAppName = resolveAppLabel(pkg)
        val customAlias = settings.getCustomAlias(pkg)
        val spokenAppName = NotificationFormatter.resolveSpokenAppName(rawAppName, customAlias)

        val template = extras?.getString(Notification.EXTRA_TEMPLATE)
        val hasMessagingStyle = template?.contains("MessagingStyle") == true

        val rawTitle = extractTitle(notification)
        val rawText = extractBody(notification)

        val payload = NotificationPayload(
            packageName = pkg,
            rawAppName = rawAppName,
            customAlias = customAlias,
            title = rawTitle,
            text = rawText,
            category = notification.category,
            hasMessagingStyle = hasMessagingStyle
        )

        val cleanTitle = NotificationFormatter.cleanTitle(rawTitle, spokenAppName)
        val speechText = NotificationFormatter.formatSpeech(
            payload = payload,
            priority = priority,
            importantReadMode = settings.importantReadMode
        ) ?: return

        val cooldownMs = settings.cooldownSeconds * 1000L
        val nowElapsed = SystemClock.elapsedRealtime()
        if (!deduplicator.shouldAllow(pkg, cleanTitle, priority, cooldownMs, nowElapsed)) {
            return
        }

        // Check runtime audio/screen/quiet-hour conditions before scheduling.
        val earlyBlock = checkRuntimeGuardReason()
        if (earlyBlock != null) {
            SpeechLogStore.add(
                SpeechLogEntry(
                    timestampMs = System.currentTimeMillis(),
                    appName = spokenAppName,
                    detail = "Bỏ qua ($earlyBlock)",
                    priority = priority,
                    spoken = false
                )
            )
            return
        }

        val delayMs = settings.delayAfterTingMs
        val task = object : Runnable {
            override fun run() {
                pendingTasks.remove(this)
                if (!settings.masterEnabled) return

                val lateBlock = checkRuntimeGuardReason()
                if (lateBlock != null) {
                    SpeechLogStore.add(
                        SpeechLogEntry(
                            timestampMs = System.currentTimeMillis(),
                            appName = spokenAppName,
                            detail = "Bỏ qua ($lateBlock)",
                            priority = priority,
                            spoken = false
                        )
                    )
                    return
                }

                SpeechLogStore.add(
                    SpeechLogEntry(
                        timestampMs = System.currentTimeMillis(),
                        appName = spokenAppName,
                        detail = speechText,
                        priority = priority,
                        spoken = true
                    )
                )

                speaker.speak(
                    text = speechText,
                    options = SpeechOptions(
                        rate = settings.speechRate,
                        pitch = settings.speechPitch,
                        channelMode = settings.audioChannelMode
                    ),
                    flush = false
                )
            }
        }

        pendingTasks.add(task)
        if (delayMs <= 0L) {
            mainHandler.post(task)
        } else {
            mainHandler.postDelayed(task, delayMs)
        }
    }

    private fun extractImportance(key: String, rankingMap: RankingMap?): Int? {
        if (rankingMap == null) return null
        val ranking = Ranking()
        return if (rankingMap.getRanking(key, ranking)) ranking.importance else null
    }

    private fun extractTitle(notification: Notification): String? {
        val extras = notification.extras ?: return null
        val direct = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim()
        if (!direct.isNullOrEmpty()) return direct

        val bigTitle = extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString()?.trim()
        if (!bigTitle.isNullOrEmpty()) return bigTitle

        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
        val lastMsg = style?.messages?.lastOrNull()
        val sender = lastMsg?.person?.name?.toString()?.trim()
        if (!sender.isNullOrEmpty()) return sender

        return style?.conversationTitle?.toString()?.trim()
    }

    private fun extractBody(notification: Notification): String? {
        val extras = notification.extras ?: return null
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim()
        if (!text.isNullOrEmpty()) return text

        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim()
        if (!bigText.isNullOrEmpty()) return bigText

        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
        return style?.messages?.lastOrNull()?.text?.toString()?.trim()
    }

    private fun resolveAppLabel(pkg: String): String {
        return try {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info)?.toString()?.trim().orEmpty().ifEmpty { pkg }
        } catch (_: PackageManager.NameNotFoundException) {
            pkg
        }
    }

    private fun checkRuntimeGuardReason(): String? {
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        // Never talk over a phone call or VoIP call.
        val mode = audioManager.mode
        if (mode == AudioManager.MODE_IN_CALL ||
            mode == AudioManager.MODE_IN_COMMUNICATION ||
            mode == AudioManager.MODE_RINGTONE
        ) {
            return "Đang có cuộc gọi"
        }

        if (settings.respectSilentVibrate &&
            audioManager.ringerMode != AudioManager.RINGER_MODE_NORMAL
        ) {
            return "Chế độ Im lặng / Rung"
        }

        if (settings.respectDnd) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val filter = runCatching { nm.currentInterruptionFilter }
                .getOrDefault(NotificationManager.INTERRUPTION_FILTER_ALL)
            if (filter != NotificationManager.INTERRUPTION_FILTER_ALL &&
                filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
            ) {
                return "Không làm phiền (DND)"
            }
        }

        if (settings.skipWhenScreenOn) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            if (pm.isInteractive) {
                return "Màn hình đang bật"
            }
        }

        if (settings.onlyWhenHeadphonesConnected && !isHeadphoneOrBluetoothConnected(audioManager)) {
            return "Chưa kết nối tai nghe"
        }

        if (settings.quietHoursEnabled) {
            val cal = Calendar.getInstance()
            val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
            if (NotificationFilter.isWithinQuietHours(
                    nowMin,
                    settings.quietStartMinute,
                    settings.quietEndMinute
                )
            ) {
                return "Trong giờ yên lặng"
            }
        }

        return null
    }

    private fun isHeadphoneOrBluetoothConnected(audioManager: AudioManager): Boolean {
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        return outputs.any { device ->
            when (device.type) {
                AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_USB_HEADSET,
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> true
                else -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    (device.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                        device.type == AudioDeviceInfo.TYPE_BLE_SPEAKER)
            }
        }
    }

    private fun cancelPendingTasks() {
        val copy = pendingTasks.toList()
        pendingTasks.clear()
        for (task in copy) {
            mainHandler.removeCallbacks(task)
        }
    }

    companion object {
        @Volatile
        var isConnected: Boolean = false
            private set

        private val connectionListeners = CopyOnWriteArrayList<(Boolean) -> Unit>()

        fun addConnectionListener(listener: (Boolean) -> Unit) {
            connectionListeners.add(listener)
        }

        fun removeConnectionListener(listener: (Boolean) -> Unit) {
            connectionListeners.remove(listener)
        }

        private fun setConnected(connected: Boolean) {
            isConnected = connected
            for (listener in connectionListeners) {
                listener(connected)
            }
        }

        fun hasNotificationAccess(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ) ?: return false
            val target = ComponentName(context, NotificationReaderService::class.java)
            return enabled.split(':').any { entry ->
                ComponentName.unflattenFromString(entry) == target
            }
        }
    }
}
