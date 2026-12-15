package com.thaitrungtin.docthongbao.service

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.thaitrungtin.docthongbao.R
import com.thaitrungtin.docthongbao.core.AutoDismissEvaluator
import com.thaitrungtin.docthongbao.core.AutoDismissInput
import com.thaitrungtin.docthongbao.core.DeliveryTrackerStore
import com.thaitrungtin.docthongbao.core.DeviceStatusReader
import com.thaitrungtin.docthongbao.core.FilterInput
import com.thaitrungtin.docthongbao.core.GlobalGuardConfig
import com.thaitrungtin.docthongbao.core.HyperIslandBridge
import com.thaitrungtin.docthongbao.core.MediaSessionBridge
import com.thaitrungtin.docthongbao.core.NotificationDeduplicator
import com.thaitrungtin.docthongbao.core.NotificationFilter
import com.thaitrungtin.docthongbao.core.NotificationFormatter
import com.thaitrungtin.docthongbao.core.NotificationGuardEvaluator
import com.thaitrungtin.docthongbao.core.NotificationPayload
import com.thaitrungtin.docthongbao.core.RuntimeEnvironment
import com.thaitrungtin.docthongbao.core.SpeechOptions
import com.thaitrungtin.docthongbao.core.UnreadNotifEntry
import com.thaitrungtin.docthongbao.core.UnreadNotifFilter
import com.thaitrungtin.docthongbao.core.UnreadNotifStore
import com.thaitrungtin.docthongbao.core.VoiceSpeaker
import com.thaitrungtin.docthongbao.data.AppConditionOverrides
import com.thaitrungtin.docthongbao.data.AppPriority
import com.thaitrungtin.docthongbao.data.AppSettings
import com.thaitrungtin.docthongbao.data.SpeechLogEntry
import com.thaitrungtin.docthongbao.data.SpeechLogStore
import com.thaitrungtin.docthongbao.data.WidgetPrefs
import com.thaitrungtin.docthongbao.island.IslandOverlayManager
import com.thaitrungtin.docthongbao.ui.MainActivity
import com.thaitrungtin.docthongbao.widget.HomeInfoWidgetProvider
import java.util.Calendar
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs

class NotificationReaderService : NotificationListenerService() {

    private lateinit var settings: AppSettings
    private lateinit var speaker: VoiceSpeaker
    private val mainHandler = Handler(Looper.getMainLooper())
    private val deduplicator = NotificationDeduplicator()
    private val pendingTasks: MutableSet<Runnable> =
        Collections.newSetFromMap(ConcurrentHashMap())
    private val pendingTasksByKey = ConcurrentHashMap<String, Runnable>()
    private val autoDismissTasksByKey = ConcurrentHashMap<String, Runnable>()
    private val autoDismissedKeys: MutableSet<String> =
        Collections.newSetFromMap(ConcurrentHashMap())

    private var widgetReceiverRegistered = false
    private var lastWidgetBatPercent = -1
    private var lastWidgetBatTempTenths = Int.MIN_VALUE
    private var lastWidgetBatCharging = false
    private val delayedWidgetRefresh = Runnable {
        if (HomeInfoWidgetProvider.hasActiveWidgets(this)) {
            HomeInfoWidgetProvider.updateNow(this)
            DeviceStatusReader.triggerQuickBleBatteryProbeIfNeeded(this) {
                HomeInfoWidgetProvider.updateNow(this)
            }
        }
    }

    private val realtimeWidgetTicker: Runnable = object : Runnable {
        override fun run() {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            if (!pm.isInteractive) return
            if (HomeInfoWidgetProvider.hasActiveWidgets(this@NotificationReaderService)) {
                HomeInfoWidgetProvider.updateNow(this@NotificationReaderService)
                mainHandler.postDelayed(this, WIDGET_REALTIME_TICK_MS)
            }
        }
    }

    private fun startRealtimeWidgetTickerIfInteractive() {
        mainHandler.removeCallbacks(realtimeWidgetTicker)
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (pm.isInteractive && HomeInfoWidgetProvider.hasActiveWidgets(this)) {
            mainHandler.postDelayed(realtimeWidgetTicker, WIDGET_REALTIME_TICK_MS)
        }
    }

    private fun stopRealtimeWidgetTicker() {
        mainHandler.removeCallbacks(realtimeWidgetTicker)
    }

    private val widgetSyncReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val action = intent.action ?: return

            if (action == HomeInfoWidgetProvider.ACTION_BT_BATTERY_LEVEL_CHANGED) {
                val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                }
                val level = intent.getIntExtra(HomeInfoWidgetProvider.EXTRA_BT_BATTERY_LEVEL, -1)
                if (device != null && level in 0..100) {
                    WidgetPrefs(context).saveHeadsetBattery(device.address, level)
                }
                if (HomeInfoWidgetProvider.hasActiveWidgets(context)) {
                    HomeInfoWidgetProvider.updateNow(context)
                }
                return
            }

            if (action == Intent.ACTION_SCREEN_OFF) {
                stopRealtimeWidgetTicker()
                IslandOverlayManager.setScreenInteractive(false)
                return
            }

            if (action == Intent.ACTION_SCREEN_ON) {
                IslandOverlayManager.onScreenTurnedOn(context)
                HyperIslandBridge.syncNow(context)
            }

            if (action == Intent.ACTION_USER_PRESENT) {
                IslandOverlayManager.onDeviceUnlocked(context)
                HyperIslandBridge.syncNow(context)
            }

            if (action == BluetoothDevice.ACTION_ACL_DISCONNECTED) {
                if (!DeviceStatusReader.readHeadsetStatus(context).connected) {
                    WidgetPrefs(context).clearBleDetailedBattery()
                }
            }

            if (action == Intent.ACTION_BATTERY_CHANGED) {
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                val pct = if (level >= 0 && scale > 0) (level * 100 / scale).coerceIn(0, 100) else return
                val tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 300)
                val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL

                val changed = pct != lastWidgetBatPercent ||
                    charging != lastWidgetBatCharging ||
                    abs(tempTenths - lastWidgetBatTempTenths) >= 2
                if (changed) {
                    lastWidgetBatPercent = pct
                    lastWidgetBatTempTenths = tempTenths
                    lastWidgetBatCharging = charging
                    if (HomeInfoWidgetProvider.hasActiveWidgets(context)) {
                        HomeInfoWidgetProvider.updateNow(context)
                    }
                    IslandOverlayManager.refreshContent()
                    HyperIslandBridge.syncNow(context)
                }
                return
            }

            if (!HomeInfoWidgetProvider.hasActiveWidgets(context)) {
                if (action == BluetoothDevice.ACTION_ACL_CONNECTED ||
                    action == BluetoothDevice.ACTION_ACL_DISCONNECTED ||
                    action == AudioManager.ACTION_HEADSET_PLUG
                ) {
                    IslandOverlayManager.refreshContent()
                    HyperIslandBridge.syncNow(context)
                }
                return
            }

            when (action) {
                Intent.ACTION_SCREEN_ON,
                Intent.ACTION_USER_PRESENT -> {
                    HomeInfoWidgetProvider.updateNow(context)
                    HomeInfoWidgetProvider.refreshWeatherInBackground(context, forceNetwork = false)
                    DeviceStatusReader.triggerQuickBleBatteryProbeIfNeeded(context) {
                        HomeInfoWidgetProvider.updateNow(context)
                    }
                    startRealtimeWidgetTickerIfInteractive()
                }
                BluetoothDevice.ACTION_ACL_CONNECTED,
                BluetoothDevice.ACTION_ACL_DISCONNECTED,
                HomeInfoWidgetProvider.ACTION_BT_METADATA_CHANGED,
                BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED,
                BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED,
                BluetoothAdapter.ACTION_STATE_CHANGED,
                AudioManager.ACTION_HEADSET_PLUG -> {
                    HomeInfoWidgetProvider.updateNow(context)
                    IslandOverlayManager.refreshContent()
                    HyperIslandBridge.syncNow(context)
                    mainHandler.removeCallbacks(delayedWidgetRefresh)
                    mainHandler.postDelayed(delayedWidgetRefresh, 1800L)
                }
                Intent.ACTION_DATE_CHANGED,
                Intent.ACTION_TIMEZONE_CHANGED -> {
                    HomeInfoWidgetProvider.updateNow(context)
                    IslandOverlayManager.refreshContent()
                }
            }
        }
    }

    private val mediaWidgetListener: () -> Unit = {
        if (HomeInfoWidgetProvider.hasActiveWidgets(this)) {
            HomeInfoWidgetProvider.updateNow(this)
        }
    }

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        settings = AppSettings(this)
        speaker = VoiceSpeaker.getInstance(this)
        registerWidgetSyncReceiver()
        MediaSessionBridge.addListener(mediaWidgetListener)
        MediaSessionBridge.startObserving(this)
        IslandOverlayManager.attachFallbackHost(this)
        startRealtimeWidgetTickerIfInteractive()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!settings.masterEnabled) {
            cancelPendingTasks()
        }
        if (!hasActiveListenerFeature(settings)) {
            stopKeepAliveForeground()
            return START_NOT_STICKY
        }
        syncKeepAliveState()
        return START_STICKY
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        setConnected(true)
        syncKeepAliveState()
        MediaSessionBridge.startObserving(this)
        seedActiveNotificationsForIsland()
        IslandOverlayManager.refreshContent()
        HyperIslandBridge.syncNow(this)
        if (HomeInfoWidgetProvider.hasActiveWidgets(this)) {
            HomeInfoWidgetProvider.updateNow(this)
        }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        setConnected(false)
        cancelPendingTasks()
        cancelAutoDismissTasks()
        if (hasActiveListenerFeature(settings) && hasNotificationAccess(this)) {
            runCatching {
                requestRebind(ComponentName(this, NotificationReaderService::class.java))
            }
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        // When user swipes the app away from Recents, ask Android to keep/rebind the listener.
        if (hasActiveListenerFeature(settings) && hasNotificationAccess(this)) {
            syncKeepAliveState()
            runCatching {
                requestRebind(ComponentName(this, NotificationReaderService::class.java))
            }
        }
    }

    override fun onDestroy() {
        if (activeInstance === this) activeInstance = null
        setConnected(false)
        cancelPendingTasks()
        cancelAutoDismissTasks()
        mainHandler.removeCallbacks(delayedWidgetRefresh)
        stopRealtimeWidgetTicker()
        MediaSessionBridge.removeListener(mediaWidgetListener)
        MediaSessionBridge.stopObserving(this)
        IslandOverlayManager.detachFallbackHost(this)
        unregisterWidgetSyncReceiver()
        stopKeepAliveForeground()
        speaker.shutdown()
        super.onDestroy()
    }

    private fun registerWidgetSyncReceiver() {
        if (widgetReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(AudioManager.ACTION_HEADSET_PLUG)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(HomeInfoWidgetProvider.ACTION_BT_BATTERY_LEVEL_CHANGED)
            addAction(HomeInfoWidgetProvider.ACTION_BT_METADATA_CHANGED)
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        runCatching {
            ContextCompat.registerReceiver(
                this,
                widgetSyncReceiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED
            )
            widgetReceiverRegistered = true
        }
    }

    private fun unregisterWidgetSyncReceiver() {
        if (!widgetReceiverRegistered) return
        runCatching { unregisterReceiver(widgetSyncReceiver) }
        widgetReceiverRegistered = false
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        val key = sbn?.key ?: return
        autoDismissTasksByKey.remove(key)?.let { mainHandler.removeCallbacks(it) }
        val wasAutoDismissed = autoDismissedKeys.remove(key)

        DeliveryTrackerStore.onNotificationRemoved(key)
        UnreadNotifStore.onRemoved(key)
        if (sbn.packageName != packageName) {
            HyperIslandBridge.syncNow(this)
        }
        // Only cancel pending/active TTS when the user or source app cleared the notification,
        // NOT when our own Auto-Dismiss timer cleared it from the status bar.
        if (!wasAutoDismissed) {
            val pending = pendingTasksByKey.remove(key)
            if (pending != null) {
                pendingTasks.remove(pending)
                mainHandler.removeCallbacks(pending)
            }
            speaker.stopIfTagMatches(key)
        }
    }

    private fun seedActiveNotificationsForIsland() {
        runCatching {
            val active = activeNotifications ?: return
            val unread = ArrayList<UnreadNotifEntry>()
            for (sbn in active) {
                feedDeliveryTracker(sbn)
                toUnreadEntryIfEligible(sbn)?.let { unread.add(it) }
            }
            UnreadNotifStore.replaceAll(unread)
        }
    }

    private fun toUnreadEntryIfEligible(sbn: StatusBarNotification): UnreadNotifEntry? {
        val pkg = sbn.packageName ?: return null
        val n = sbn.notification ?: return null
        val ok = UnreadNotifFilter.shouldInclude(
            packageName = pkg,
            ownPackageName = packageName,
            isClearable = sbn.isClearable,
            isOngoing = sbn.isOngoing || (n.flags and Notification.FLAG_ONGOING_EVENT) != 0,
            isForegroundService = (n.flags and Notification.FLAG_FOREGROUND_SERVICE) != 0,
            isGroupSummary = (n.flags and Notification.FLAG_GROUP_SUMMARY) != 0,
            category = n.category
        )
        if (!ok) return null
        val title = extractTitle(n).orEmpty()
        if (NotificationFilter.isNoisyStatusTitle(title)) return null
        val rawBody = extractBody(n).orEmpty()
        val body = if (rawBody.all { !it.isLetterOrDigit() }) "" else rawBody
        // Skip empty notifications (e.g. blank custom-view pings or empty FCM promo stubs)
        if (title.isBlank() && body.isBlank()) return null
        if (title.contains("FCM", ignoreCase = true) && body.isEmpty()) return null
        val msgStyleCount = runCatching {
            NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)?.messages?.size ?: 0
        }.getOrDefault(0)
        val linesCount = n.extras?.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.size ?: 0
        val count = maxOf(1, msgStyleCount, linesCount, n.number)
        return UnreadNotifEntry(
            key = sbn.key,
            packageName = pkg,
            appName = resolveAppLabel(pkg),
            title = title,
            body = body,
            postTimeMs = sbn.postTime,
            messageCount = count.coerceAtMost(99),
            contentIntent = n.contentIntent
        )
    }

    private fun feedDeliveryTracker(sbn: StatusBarNotification): Boolean {
        val pkg = sbn.packageName ?: return false
        val notification = sbn.notification ?: return false
        val extras = notification.extras
        val isOngoing = sbn.isOngoing || (notification.flags and Notification.FLAG_ONGOING_EVENT) != 0
        val progress = extras?.getInt(Notification.EXTRA_PROGRESS, 0) ?: 0
        val progressMax = extras?.getInt(Notification.EXTRA_PROGRESS_MAX, 0) ?: 0
        return DeliveryTrackerStore.onNotificationPosted(
            key = sbn.key,
            packageName = pkg,
            rawTitle = extractTitle(notification),
            rawBody = extractBody(notification),
            isOngoing = isOngoing,
            progress = progress,
            progressMax = progressMax,
            contentIntent = notification.contentIntent,
            nowMs = System.currentTimeMillis()
        )
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?, rankingMap: RankingMap?) {
        if (sbn == null) return
        // Always feed Delivery / Ride live tracker & Unread App Icons for Dynamic Island (even if TTS is muted/paused)
        val deliveryChanged = feedDeliveryTracker(sbn)
        val unreadEntry = toUnreadEntryIfEligible(sbn)
        if (unreadEntry != null) {
            UnreadNotifStore.onPosted(unreadEntry)
        } else {
            UnreadNotifStore.onRemoved(sbn.key)
        }
        if (sbn.packageName != packageName && (deliveryChanged || unreadEntry != null)) {
            HyperIslandBridge.syncNow(this)
        }
        // Auto-dismiss runs independently of TTS master toggle (so users can mute voice & still auto-clear spam)
        scheduleAutoDismissIfNeeded(sbn)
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
        if (NotificationFilter.isNoisyStatusTitle(rawTitle)) {
            return
        }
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
        val perAppOverride = settings.getAppReadModeOverride(pkg)
        val bankConfig = com.thaitrungtin.docthongbao.core.BankSpeechConfig(
            enabled = settings.bankSectionEnabled,
            style = settings.bankReadStyle,
            onlyIncoming = settings.bankOnlyIncoming,
            skipPromos = settings.bankSkipPromos
        )

        val speechText = NotificationFormatter.formatSpeech(
            payload = payload,
            priority = priority,
            importantReadMode = settings.importantReadMode,
            perAppReadOverride = perAppOverride,
            bankConfig = bankConfig,
            explicitlyMuted = false
        ) ?: return

        val isBankTx = com.thaitrungtin.docthongbao.core.BankNotificationParser.looksLikeBankTransaction(
            pkg, rawTitle, rawText
        )
        val isBankLike = priority == AppPriority.IMPORTANT && (
            (settings.bankSectionEnabled && isBankTx) ||
                perAppOverride == com.thaitrungtin.docthongbao.data.ImportantReadMode.BANK_SMART ||
                perAppOverride == com.thaitrungtin.docthongbao.data.ImportantReadMode.BANK_AMOUNT_ONLY ||
                perAppOverride == com.thaitrungtin.docthongbao.data.ImportantReadMode.BANK_AMOUNT_WITH_APP
            )

        val effectivePriorityForLog = priority

        val dedupKey = when {
            isBankLike -> "${rawTitle.orEmpty()}|${rawText.orEmpty()}"
            effectivePriorityForLog == AppPriority.IMPORTANT &&
                (perAppOverride ?: settings.importantReadMode) == com.thaitrungtin.docthongbao.data.ImportantReadMode.TITLE_AND_BODY ->
                speechText
            else -> cleanTitle
        }

        val cooldownMs = settings.cooldownSeconds * 1000L
        val nowElapsed = SystemClock.elapsedRealtime()
        if (!deduplicator.shouldAllow(pkg, dedupKey, effectivePriorityForLog, cooldownMs, nowElapsed)) {
            return
        }

        val appOverrides = settings.getAppConditionOverrides(pkg)
        val earlyBlock = checkRuntimeGuardReason(appOverrides)
        if (earlyBlock != null) {
            SpeechLogStore.add(
                SpeechLogEntry(
                    timestampMs = System.currentTimeMillis(),
                    appName = spokenAppName,
                    detail = "Bỏ qua ($earlyBlock)",
                    priority = effectivePriorityForLog,
                    spoken = false,
                    packageName = pkg,
                    rawTitle = rawTitle.orEmpty(),
                    rawBody = rawText.orEmpty()
                )
            )
            return
        }

        val sbnKey = sbn.key
        val delayMs = appOverrides.delayMsOverride ?: settings.delayAfterTingMs
        val task = object : Runnable {
            override fun run() {
                pendingTasks.remove(this)
                if (sbnKey != null) {
                    pendingTasksByKey.remove(sbnKey, this)
                }
                if (!settings.masterEnabled) return

                val lateBlock = checkRuntimeGuardReason(appOverrides)
                if (lateBlock != null) {
                    SpeechLogStore.add(
                        SpeechLogEntry(
                            timestampMs = System.currentTimeMillis(),
                            appName = spokenAppName,
                            detail = "Bỏ qua ($lateBlock)",
                            priority = effectivePriorityForLog,
                            spoken = false,
                            packageName = pkg,
                            rawTitle = rawTitle.orEmpty(),
                            rawBody = rawText.orEmpty()
                        )
                    )
                    return
                }

                SpeechLogStore.add(
                    SpeechLogEntry(
                        timestampMs = System.currentTimeMillis(),
                        appName = spokenAppName,
                        detail = speechText,
                        priority = effectivePriorityForLog,
                        spoken = true,
                        packageName = pkg,
                        rawTitle = rawTitle.orEmpty(),
                        rawBody = rawText.orEmpty()
                    )
                )

                speaker.speak(
                    text = speechText,
                    options = SpeechOptions(
                        rate = settings.speechRate,
                        pitch = settings.speechPitch,
                        channelMode = settings.audioChannelMode
                    ),
                    flush = false,
                    tag = sbnKey
                )
            }
        }

        if (sbnKey != null) {
            pendingTasksByKey.put(sbnKey, task)?.let { previous ->
                pendingTasks.remove(previous)
                mainHandler.removeCallbacks(previous)
            }
        }
        pendingTasks.add(task)
        if (delayMs <= 0L) {
            mainHandler.post(task)
        } else {
            mainHandler.postDelayed(task, delayMs)
        }
    }

    private fun scheduleAutoDismissIfNeeded(sbn: StatusBarNotification) {
        val key = sbn.key ?: return
        val pkg = sbn.packageName ?: return
        val notification = sbn.notification ?: return

        // Cancel any previous timer for this key (resets timer on notification updates)
        autoDismissTasksByKey.remove(key)?.let { mainHandler.removeCallbacks(it) }

        val extras = notification.extras
        val isOngoing = sbn.isOngoing || (notification.flags and Notification.FLAG_ONGOING_EVENT) != 0
        val isForegroundService = (notification.flags and Notification.FLAG_FOREGROUND_SERVICE) != 0
        val isGroupSummary = (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0
        val progressMax = extras?.getInt(Notification.EXTRA_PROGRESS_MAX, 0) ?: 0
        val progressIndeterminate =
            extras?.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false) ?: false

        val input = AutoDismissInput(
            packageName = pkg,
            ownPackageName = packageName,
            globalSeconds = settings.autoDismissSeconds,
            perAppOverrideSeconds = settings.getAppAutoDismissSecondsOverride(pkg),
            globalOnlyUnlocked = settings.autoDismissOnlyUnlocked,
            perAppOnlyUnlockedOverride = settings.getAppAutoDismissOnlyUnlockedOverride(pkg),
            isPhoneUnlocked = isPhoneUnlockedNow(),
            isClearable = sbn.isClearable,
            isOngoing = isOngoing,
            isForegroundService = isForegroundService,
            isGroupSummary = isGroupSummary,
            hasProgress = progressMax > 0 || progressIndeterminate,
            category = notification.category
        )
        val delayMs = AutoDismissEvaluator.resolveDelayMs(input) ?: return

        val task = object : Runnable {
            override fun run() {
                autoDismissTasksByKey.remove(key, this)
                // Re-evaluate live settings and lock state right before dismissing so locking
                // the phone or turning off the setting mid-countdown preserves the notification.
                val liveDelay = AutoDismissEvaluator.resolveDelayMs(
                    input.copy(
                        globalSeconds = settings.autoDismissSeconds,
                        perAppOverrideSeconds = settings.getAppAutoDismissSecondsOverride(pkg),
                        globalOnlyUnlocked = settings.autoDismissOnlyUnlocked,
                        perAppOnlyUnlockedOverride = settings.getAppAutoDismissOnlyUnlockedOverride(pkg),
                        isPhoneUnlocked = isPhoneUnlockedNow()
                    )
                )
                if (liveDelay == null) return

                autoDismissedKeys.add(key)
                mainHandler.postDelayed({ autoDismissedKeys.remove(key) }, 5_000L)
                runCatching { cancelNotification(key) }
            }
        }

        autoDismissTasksByKey[key] = task
        mainHandler.postDelayed(task, delayMs)
    }

    private fun cancelAutoDismissTasks() {
        val copy = autoDismissTasksByKey.values.toList()
        autoDismissTasksByKey.clear()
        autoDismissedKeys.clear()
        for (task in copy) {
            mainHandler.removeCallbacks(task)
        }
    }

    private fun isPhoneUnlockedNow(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        // Treat lit lock screen (e.g. woken by a call or notification) as LOCKED, not unlocked.
        return pm.isInteractive && !km.isKeyguardLocked
    }

    private fun syncKeepAliveState() {
        val shouldKeepAlive = hasActiveListenerFeature(settings) &&
            settings.keepAliveForeground &&
            hasNotificationAccess(this)

        if (shouldKeepAlive) {
            startKeepAliveForeground()
        } else {
            stopKeepAliveForeground()
        }
    }

    private fun startKeepAliveForeground() {
        ensureKeepAliveChannel()
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pendingIntent = PendingIntent.getActivity(this, 0, openAppIntent, piFlags)

        val notification = NotificationCompat.Builder(this, KEEP_ALIVE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_small)
            .setContentTitle(getString(R.string.keep_alive_notif_title))
            .setContentText(getString(R.string.keep_alive_notif_text))
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setContentIntent(pendingIntent)
            .build()

        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }

        runCatching {
            ServiceCompat.startForeground(this, KEEP_ALIVE_NOTIF_ID, notification, fgsType)
        }
    }

    private fun stopKeepAliveForeground() {
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
    }

    private fun ensureKeepAliveChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(KEEP_ALIVE_CHANNEL_ID) != null) return

        val channel = NotificationChannel(
            KEEP_ALIVE_CHANNEL_ID,
            getString(R.string.keep_alive_channel_name),
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            description = getString(R.string.keep_alive_channel_desc)
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
        }
        nm.createNotificationChannel(channel)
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
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim()

        // Prefer EXTRA_BIG_TEXT when longer (banking apps put full transfer details in BIG_TEXT
        // and only a truncated preview in EXTRA_TEXT).
        if (!bigText.isNullOrEmpty() && bigText.length >= (text?.length ?: 0)) {
            return bigText
        }
        if (!text.isNullOrEmpty()) return text

        val textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.mapNotNull { it?.toString()?.trim()?.takeIf { line -> line.isNotEmpty() } }
            ?.joinToString(". ")
        if (!textLines.isNullOrEmpty()) return textLines

        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim()
        if (!subText.isNullOrEmpty()) return subText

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

    private fun checkRuntimeGuardReason(appOverrides: AppConditionOverrides): String? {
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val mode = audioManager.mode
        val isInCall = mode == AudioManager.MODE_IN_CALL ||
            mode == AudioManager.MODE_IN_COMMUNICATION ||
            mode == AudioManager.MODE_RINGTONE

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val filter = runCatching { nm.currentInterruptionFilter }
            .getOrDefault(NotificationManager.INTERRUPTION_FILTER_ALL)
        val isDndActive = filter != NotificationManager.INTERRUPTION_FILTER_ALL &&
            filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN

        val isPhoneUnlocked = isPhoneUnlockedNow()

        val cal = Calendar.getInstance()
        val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val inQuiet = NotificationFilter.isWithinQuietHours(
            nowMin,
            settings.quietStartMinute,
            settings.quietEndMinute
        )

        val globalConfig = GlobalGuardConfig(
            screenCondition = settings.screenCondition,
            respectSilentVibrate = settings.respectSilentVibrate,
            respectDnd = settings.respectDnd,
            onlyWhenHeadphonesConnected = settings.onlyWhenHeadphonesConnected,
            quietHoursEnabled = settings.quietHoursEnabled
        )
        val env = RuntimeEnvironment(
            isInCall = isInCall,
            isRingerNormal = audioManager.ringerMode == AudioManager.RINGER_MODE_NORMAL,
            isDndActive = isDndActive,
            isPhoneUnlocked = isPhoneUnlocked,
            isHeadphonesConnected = isHeadphoneOrBluetoothConnected(audioManager),
            isWithinQuietHours = inQuiet
        )
        return NotificationGuardEvaluator.blockReason(globalConfig, appOverrides, env)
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
        pendingTasksByKey.clear()
        for (task in copy) {
            mainHandler.removeCallbacks(task)
        }
    }

    companion object {
        const val KEEP_ALIVE_CHANNEL_ID = "doc_thong_bao_keep_alive"
        private const val KEEP_ALIVE_NOTIF_ID = 1001
        private const val WIDGET_REALTIME_TICK_MS = 5_000L

        @Volatile
        private var activeInstance: NotificationReaderService? = null

        @Volatile
        var isConnected: Boolean = false
            private set

        fun cancelNotificationsByKeys(keys: Collection<String>) {
            val svc = activeInstance ?: return
            for (key in keys) {
                runCatching { svc.cancelNotification(key) }
            }
        }

        fun cancelAllPendingAndStop(context: Context) {
            activeInstance?.let { svc ->
                svc.cancelPendingTasks()
                svc.stopKeepAliveForeground()
            }
            VoiceSpeaker.getInstance(context).stop()
        }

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

        private fun hasActiveListenerFeature(settings: AppSettings): Boolean =
            settings.masterEnabled || settings.hasAnyActiveAutoDismissRule()

        /**
         * Called from MainActivity or QuickToggleTileService to apply keep-alive / master toggle
         * immediately and prompt Android to rebind the listener if needed.
         */
        fun syncServiceFromUi(context: Context) {
            val settings = AppSettings(context)
            val hasAccess = hasNotificationAccess(context)
            val hasFeature = hasActiveListenerFeature(settings)
            val intent = Intent(context, NotificationReaderService::class.java)

            if (hasFeature && settings.keepAliveForeground && hasAccess) {
                val live = activeInstance
                if (live != null) {
                    live.syncKeepAliveState()
                } else {
                    runCatching { ContextCompat.startForegroundService(context, intent) }
                }
            } else {
                activeInstance?.let { svc ->
                    if (!settings.masterEnabled) svc.cancelPendingTasks()
                    svc.stopKeepAliveForeground()
                }
                runCatching { context.stopService(intent) }
            }

            if (hasFeature && hasAccess && !isConnected) {
                runCatching {
                    requestRebind(ComponentName(context, NotificationReaderService::class.java))
                }
            }
        }
    }
}
