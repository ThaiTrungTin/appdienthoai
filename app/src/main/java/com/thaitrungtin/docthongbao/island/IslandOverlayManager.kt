package com.thaitrungtin.docthongbao.island

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import android.widget.ViewFlipper
import com.thaitrungtin.docthongbao.R
import com.thaitrungtin.docthongbao.core.DeliveryStage
import com.thaitrungtin.docthongbao.core.DeliveryTrackerStore
import com.thaitrungtin.docthongbao.core.DeviceStatusReader
import com.thaitrungtin.docthongbao.core.HeadsetStatus
import com.thaitrungtin.docthongbao.core.IslandCycleState
import com.thaitrungtin.docthongbao.core.IslandPillGeometry
import com.thaitrungtin.docthongbao.core.MediaPlaybackSnapshot
import com.thaitrungtin.docthongbao.core.MediaSessionBridge
import com.thaitrungtin.docthongbao.core.MediaTimeFormatter
import com.thaitrungtin.docthongbao.core.OrderKind
import com.thaitrungtin.docthongbao.core.RamBoostHelper
import com.thaitrungtin.docthongbao.core.TrackedOrder
import com.thaitrungtin.docthongbao.core.UnreadAppGroup
import com.thaitrungtin.docthongbao.core.UnreadNotifStore
import com.thaitrungtin.docthongbao.core.WidgetColorPalette
import com.thaitrungtin.docthongbao.data.WidgetPrefs
import com.thaitrungtin.docthongbao.data.WidgetThemeStyle
import com.thaitrungtin.docthongbao.service.IslandAccessibilityService
import com.thaitrungtin.docthongbao.service.NotificationReaderService
import com.thaitrungtin.docthongbao.ui.AudioOutputPopupActivity
import com.thaitrungtin.docthongbao.ui.MediaPopupActivity
import com.thaitrungtin.docthongbao.widget.HomeInfoWidgetProvider
import com.thaitrungtin.docthongbao.widget.WidgetGraphicRenderer
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.roundToInt

private sealed class PillTab(val id: String) {
    data class Delivery(val order: TrackedOrder) : PillTab("del:${order.key}")
    data class Unread(val groups: List<UnreadAppGroup>) : PillTab("unread")
    data class Headset(val status: HeadsetStatus) : PillTab("headset")
    data class Music(val snapshot: MediaPlaybackSnapshot) : PillTab("music")
    data object TempWidget : PillTab("temp_widget")
}

private sealed class ExpandedTab(val id: String, val label: String) {
    data class Delivery(val order: TrackedOrder) : ExpandedTab("del:${order.key}", order.appName)
    data class Unread(val groups: List<UnreadAppGroup>) : ExpandedTab("unread", "Thông báo")
    data class Music(val snapshot: MediaPlaybackSnapshot) : ExpandedTab("music", "Nhạc")
    data object Widget : ExpandedTab("widget", "Widget")
}

private data class AutoMeasureResult(
    val geometry: IslandPillGeometry,
    val fromSystemWindow: Boolean
)

/**
 * Central Dynamic Island ("Đảo thông minh") overlay controller.
 *
 * - Dual independent calibrated geometry profiles: (1) Music-active matching HyperOS native Music Island 1:1,
 *   and (2) No-music compact geometry customized independently via the same transparent cyan calibrator.
 * - Multi-tab horizontal swipeable compact pill with priority order:
 *     Delivery -> Unread Notifications (sliding up app icons left | per-app count right) ->
 *     Headset (headset icon left | % battery right) ->
 *     Temperature/Widget (thermometer icon left | battery temp ° right colored by temperature) -> Hidden.
 * - Tap Unread pill -> displays actual message content in Expanded Card; tap message -> opens directly in app!
 */
@SuppressLint("StaticFieldLeak")
object IslandOverlayManager {

    private const val UNREAD_SLIDE_INTERVAL_MS = 2_600L

    private val mainHandler = Handler(Looper.getMainLooper())
    private val bgExecutor = Executors.newSingleThreadExecutor()
    private val appIconCache = ConcurrentHashMap<String, Bitmap>()

    private var accessibilityHost: AccessibilityService? = null
    private var fallbackHost: Context? = null

    private var activeWindowManager: WindowManager? = null
    private var activeHostIsAccessibility = false

    private var pillView: View? = null
    private var pillLayoutParams: WindowManager.LayoutParams? = null
    private var expandedView: View? = null

    // Pass-Through Lockscreen Widget + Interactive Music Switch + Delivery/Ride Overlay
    private var lockscreenView: View? = null
    private var lockscreenParams: WindowManager.LayoutParams? = null
    private var isLockscreenMusicOpen = false
    private var lockscreenIsTouchable = false
    private var isDraggingLockMusicSeek = false
    private var lockMusicHitboxView: View? = null
    private var lockMusicHitboxParams: WindowManager.LayoutParams? = null

    // Dual-Mode Calibration Overlay Views (Pill + Lockscreen)
    private var isCalibrating = false
    private var calibFrameView: View? = null
    private var calibFrameParams: WindowManager.LayoutParams? = null
    private var calibControlView: View? = null
    private var lockCalibPreviewView: View? = null
    private var lockCalibPreviewParams: WindowManager.LayoutParams? = null
    private var lockCalibControlView: View? = null
    private var lockCalibControlParams: WindowManager.LayoutParams? = null

    private var cachedCutoutGeometry: IslandPillGeometry? = null

    private var isExpanded = false
    private var isScreenInteractive = true
    private var isLandscape = false
    private var isOnHomeLauncher = false
    private var isDraggingMediaSeek = false
    private var isDraggingNotifCard = false

    private val cycleState = IslandCycleState()
    private var pillTabs: List<PillTab> = emptyList()
    private var expandedTabs: List<ExpandedTab> = emptyList()
    private var selectedExpandedTabId: String = ExpandedTab.Widget.id

    private var unreadCarouselIndex = 0
    private var selectedUnreadPkg: String? = null
    private var activeUnreadGroup: UnreadAppGroup? = null
    private var lastUnreadLatestMs = 0L
    private var lastHeadsetConnected = false
    private var lastKnownDeliveryKeys: Set<String> = emptySet()

    private var listenersRegistered = false

    private val deliveryListener: () -> Unit = {
        mainHandler.post {
            val orders = DeliveryTrackerStore.snapshot()
            val newKeys = orders.map { it.key }.toSet()
            val newlyArrived = orders.firstOrNull { !lastKnownDeliveryKeys.contains(it.key) }
            lastKnownDeliveryKeys = newKeys
            if (newlyArrived != null) {
                cycleState.onNewDeliveryArrived("del:${newlyArrived.key}")
            }
            if (!isCalibrating) syncOverlayState()
        }
    }

    private val mediaListener: () -> Unit = {
        mainHandler.post { if (!isCalibrating) syncOverlayState() }
    }

    private val unreadNotifListener: () -> Unit = {
        mainHandler.post {
            val groups = UnreadNotifStore.groupedApps()
            val newestMs = groups.firstOrNull()?.latestTimeMs ?: 0L
            if (newestMs > lastUnreadLatestMs && groups.isNotEmpty()) {
                unreadCarouselIndex = 0
                selectedUnreadPkg = groups.first().packageName
                // Auto-focus Unread tab when a fresh notification arrives (unless showing a delivery)
                if (!cycleState.selectedPageId.startsWith("del:")) {
                    cycleState.selectPage("unread")
                }
            }
            lastUnreadLatestMs = newestMs
            if (!isCalibrating) syncOverlayState()
        }
    }

    private val unreadSlideTicker: Runnable = object : Runnable {
        override fun run() {
            if (isExpanded || isCalibrating || cycleState.isHidden || !isScreenInteractive || isLandscape) return
            val tab = currentPillTab() as? PillTab.Unread ?: return
            if (tab.groups.size <= 1) return
            unreadCarouselIndex = (unreadCarouselIndex + 1) % tab.groups.size
            val hostCtx = resolveHost()?.first ?: return
            renderUnreadPillSlot(hostCtx, tab.groups, animateSlideUp = true)
            mainHandler.postDelayed(this, UNREAD_SLIDE_INTERVAL_MS)
        }
    }

    private val expandedTicker: Runnable = object : Runnable {
        override fun run() {
            if (!isExpanded || expandedView == null) return
            renderExpandedContent()
            mainHandler.postDelayed(this, 1_000L)
        }
    }

    private val lockscreenTicker: Runnable = object : Runnable {
        override fun run() {
            val view = lockscreenView ?: return
            val hostPair = resolveHost()
            val hostCtx = hostPair?.first
            if (hostCtx == null || !isScreenInteractive || isLandscape || isExpanded || isCalibrating || !isKeyguardLocked(hostCtx)) {
                removeLockscreenLocked()
                return
            }
            val prefs = WidgetPrefs(hostCtx)
            val deliveries = if (prefs.lockscreenShowDelivery) DeliveryTrackerStore.snapshot() else emptyList()
            val mediaSnap = MediaSessionBridge.readSnapshot(hostCtx)
            if (isLockscreenMusicOpen && mediaSnap == null) {
                isLockscreenMusicOpen = false
                syncOverlayState()
                return
            }
            bindLockscreenOverlayView(
                context = hostCtx,
                root = view,
                showWidget = prefs.lockscreenWidgetEnabled,
                order = deliveries.firstOrNull(),
                bgAlphaPercent = prefs.lockscreenBgAlpha,
                mediaSnap = mediaSnap,
                musicOpen = isLockscreenMusicOpen && mediaSnap != null
            )
            syncLockscreenMusicHitboxLocked(
                hostCtx = hostCtx,
                isAcc = hostPair.second,
                lockRoot = view,
                enabled = prefs.lockscreenWidgetEnabled && !isLockscreenMusicOpen && mediaSnap != null
            )
            mainHandler.postDelayed(this, 500L)
        }
    }

    fun isAccessibilityConnected(): Boolean = accessibilityHost != null

    fun canDrawFallbackOverlay(context: Context): Boolean =
        runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)

    fun hasAnyOverlayPermission(context: Context): Boolean =
        isAccessibilityConnected() || canDrawFallbackOverlay(context)

    fun attachAccessibilityHost(service: AccessibilityService) {
        mainHandler.post {
            accessibilityHost = service
            isLandscape = service.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            isScreenInteractive = isDeviceInteractive(service)
            ensureListenersRegistered()
            MediaSessionBridge.startObserving(service)
            if (!activeHostIsAccessibility && (pillView != null || expandedView != null || isCalibrating)) {
                detachAllViewsLocked()
            }
            syncOverlayState()
        }
    }

    fun detachAccessibilityHost(service: AccessibilityService) {
        mainHandler.post {
            if (accessibilityHost === service) {
                if (activeHostIsAccessibility) {
                    detachAllViewsLocked()
                }
                accessibilityHost = null
                syncOverlayState()
            }
        }
    }

    fun attachFallbackHost(context: Context) {
        mainHandler.post {
            fallbackHost = context.applicationContext
            isLandscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            isScreenInteractive = isDeviceInteractive(context)
            ensureListenersRegistered()
            syncOverlayState()
        }
    }

    fun detachFallbackHost(context: Context) {
        mainHandler.post {
            if (fallbackHost === context.applicationContext) {
                if (!activeHostIsAccessibility) {
                    detachAllViewsLocked()
                }
                fallbackHost = null
            }
        }
    }

    fun onConfigurationChanged(newConfig: Configuration) {
        mainHandler.post {
            val nowLandscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
            if (nowLandscape != isLandscape) {
                isLandscape = nowLandscape
                if (isLandscape) {
                    if (isCalibrating) stopCalibrationLocked()
                    if (isExpanded) collapseLocked()
                }
                syncOverlayState()
            }
        }
    }

    fun setScreenInteractive(interactive: Boolean) {
        mainHandler.post {
            isScreenInteractive = interactive
            if (!interactive) {
                mainHandler.removeCallbacks(unreadSlideTicker)
                removeLockscreenLocked()
                if (isCalibrating) stopCalibrationLocked()
                if (isExpanded) collapseLocked()
            }
            syncOverlayState()
        }
    }

    fun onScreenTurnedOn(context: Context) {
        mainHandler.post {
            if (fallbackHost == null) fallbackHost = context.applicationContext
            isScreenInteractive = true
            ensureListenersRegistered()
            syncOverlayState()
        }
    }

    fun onDeviceUnlocked(context: Context) {
        mainHandler.post {
            if (fallbackHost == null) fallbackHost = context.applicationContext
            isScreenInteractive = true
            removeLockscreenLocked()
            ensureListenersRegistered()
            syncOverlayState()
        }
    }

    fun setOnHomeLauncher(onHome: Boolean) {
        mainHandler.post {
            if (isOnHomeLauncher == onHome) return@post
            isOnHomeLauncher = onHome
            if (!isCalibrating && (pillView != null || expandedView != null)) {
                syncOverlayState()
            }
        }
    }

    fun onSettingsChanged(context: Context, revealPillForPreview: Boolean = false) {
        mainHandler.post {
            if (fallbackHost == null) {
                fallbackHost = context.applicationContext
            }
            if (isCalibrating) return@post
            if (revealPillForPreview) {
                cycleState.forceVisible()
            } else {
                val prefs = WidgetPrefs(context)
                val musicActive = MediaSessionBridge.readSnapshot(context) != null
                val hasDelivery = prefs.islandShowDelivery && DeliveryTrackerStore.snapshot().isNotEmpty()
                if (prefs.islandYieldNativeMusic && musicActive && !hasDelivery) {
                    cycleState.syncMusicTransition(false, true, false)
                    cycleState.syncMusicTransition(true, true, false)
                }
            }
            ensureListenersRegistered()
            syncOverlayState()
        }
    }

    fun refreshContent() {
        mainHandler.post {
            if (!isCalibrating && (pillView != null || expandedView != null || lockscreenView != null)) {
                syncOverlayState()
            }
        }
    }

    fun expandToDeliveryDemo(context: Context) {
        DeliveryTrackerStore.postDemoOrder()
        mainHandler.post {
            if (fallbackHost == null) fallbackHost = context.applicationContext
            if (isCalibrating) stopCalibrationLocked()
            cycleState.forceVisible()
            ensureListenersRegistered()
            syncOverlayState()
        }
    }

    /**
     * Launches the transparent cyan-outline Calibrator for EITHER:
     *  - forMusic = true:  size & position when music is playing (to match HyperOS native Music Island 1:1)
     *  - forMusic = false: size & position when NO music is playing (compact user-customized pill!)
     */
    fun startCalibrationMode(
        context: Context,
        forMusic: Boolean = true,
        onSaved: (() -> Unit)? = null
    ) {
        mainHandler.post {
            if (fallbackHost == null) fallbackHost = context.applicationContext
            val hostPair = resolveHost()
            if (hostPair == null) {
                Toast.makeText(
                    context,
                    "Hãy bật quyền Trợ năng (hoặc Hiển thị trên app khác) trước khi đo viên thuốc",
                    Toast.LENGTH_LONG
                ).show()
                return@post
            }
            val (hostCtx, isAcc) = hostPair
            if (isCalibrating) stopCalibrationLocked()
            if (isExpanded) {
                isExpanded = false
                mainHandler.removeCallbacks(expandedTicker)
                removeExpandedLocked()
            }
            mainHandler.removeCallbacks(unreadSlideTicker)
            removeLockscreenLocked()
            removePillLocked()
            isCalibrating = true
            attachCalibratorLocked(hostCtx, isAcc, forMusic, onSaved)
        }
    }

    /**
     * Interactive live calibrator for Lockscreen Widget + Delivery Card vertical position (Y%) & glass opacity.
     */
    fun startLockscreenCalibrationMode(
        context: Context,
        onSaved: (() -> Unit)? = null
    ) {
        mainHandler.post {
            if (fallbackHost == null) fallbackHost = context.applicationContext
            val hostPair = resolveHost()
            if (hostPair == null) {
                Toast.makeText(
                    context,
                    "Hãy bật quyền Trợ năng (hoặc Hiển thị trên app khác) trước khi căn Màn hình khóa",
                    Toast.LENGTH_LONG
                ).show()
                return@post
            }
            val (hostCtx, isAcc) = hostPair
            if (isCalibrating) stopCalibrationLocked()
            if (isExpanded) {
                isExpanded = false
                mainHandler.removeCallbacks(expandedTicker)
                removeExpandedLocked()
            }
            mainHandler.removeCallbacks(unreadSlideTicker)
            removeLockscreenLocked()
            removePillLocked()
            isCalibrating = true
            attachLockscreenCalibratorLocked(hostCtx, isAcc, onSaved)
        }
    }

    private fun attachLockscreenCalibratorLocked(
        hostCtx: Context,
        isAcc: Boolean,
        onSaved: (() -> Unit)?
    ) {
        val wm = hostCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val prefs = WidgetPrefs(hostCtx)
        val screenH = hostCtx.resources.displayMetrics.heightPixels.coerceAtLeast(1000)
        val screenW = hostCtx.resources.displayMetrics.widthPixels.coerceAtLeast(320)

        var curYPercent = prefs.lockscreenYPercent
        var curAlpha = prefs.lockscreenBgAlpha
        var showDemoGrab = DeliveryTrackerStore.snapshot().isNotEmpty()

        val windowType = if (isAcc) {
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        }

        val themedCtx = ContextThemeWrapper(hostCtx, R.style.Theme_DocThongBao)
        val previewView = LayoutInflater.from(themedCtx).inflate(R.layout.view_lockscreen_overlay, null)
        val previewLp = WindowManager.LayoutParams(
            screenW,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = (screenH * curYPercent / 100f).roundToInt()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val controlView = LayoutInflater.from(themedCtx).inflate(R.layout.view_lockscreen_calibrator, null)
        val controlW = (screenW - dp(hostCtx, 24)).coerceAtLeast(dp(hostCtx, 260))
        val controlLp = WindowManager.LayoutParams(
            controlW,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(hostCtx, 26)
        }

        val tvY = controlView.findViewById<TextView>(R.id.tvLockCalibY)
        val sbY = controlView.findViewById<SeekBar>(R.id.sbLockCalibY)
        val tvAlpha = controlView.findViewById<TextView>(R.id.tvLockCalibAlpha)
        val sbAlpha = controlView.findViewById<SeekBar>(R.id.sbLockCalibAlpha)
        val btnDemo = controlView.findViewById<TextView>(R.id.btnLockCalibToggleDemo)

        val cyanTint = ColorStateList.valueOf(Color.parseColor("#38BDF8"))
        listOf(sbY, sbAlpha).forEach { sb ->
            sb.progressTintList = cyanTint
            sb.thumbTintList = cyanTint
        }

        sbY.max = 68 // maps 0..68 -> 4%..72%
        sbAlpha.max = 100
        sbY.progress = (curYPercent - 4).coerceIn(0, 68)
        sbAlpha.progress = curAlpha.coerceIn(0, 100)

        val sampleGrab = TrackedOrder(
            key = "preview_grab",
            packageName = "com.grabtaxi.passenger",
            appName = "Grab",
            accentColor = 0xFF22C55E.toInt(),
            title = "Tài xế Nguyễn Chí Khải đang đến",
            detail = "Honda AirBlade 125 · Đón tại 22/24 Đường Số 8",
            stage = DeliveryStage.PREPARING,
            progressPercent = 48,
            compactBadge = "4p",
            licensePlate = "50N1-817.34",
            isOngoing = false,
            updatedAtMs = System.currentTimeMillis(),
            isDemo = true,
            orderKind = OrderKind.RIDE,
            driverName = "Nguyễn Chí Khải",
            statusLabel = "Tài xế đang đến"
        )

        fun applyPreview() {
            tvY.text = "$curYPercent%"
            tvAlpha.text = "$curAlpha%"
            btnDemo.text = if (showDemoGrab) "Ẩn thẻ Grab" else "Thử thẻ Grab"

            val activeOrder = if (showDemoGrab) {
                DeliveryTrackerStore.snapshot().firstOrNull() ?: sampleGrab
            } else {
                null
            }
            bindLockscreenOverlayView(
                context = hostCtx,
                root = previewView,
                showWidget = true,
                order = activeOrder,
                bgAlphaPercent = curAlpha
            )

            previewLp.y = (screenH * curYPercent / 100f).roundToInt()
            runCatching { wm.updateViewLayout(previewView, previewLp) }

            val targetGravity = if (curYPercent >= 42) {
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            } else {
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            }
            val targetCtrlY = if (curYPercent >= 42) {
                resolveStatusBarHeightPx(hostCtx) + dp(hostCtx, 14)
            } else {
                dp(hostCtx, 26)
            }
            if (controlLp.gravity != targetGravity || controlLp.y != targetCtrlY) {
                controlLp.gravity = targetGravity
                controlLp.y = targetCtrlY
                runCatching { wm.updateViewLayout(controlView, controlLp) }
            }
        }

        sbY.setOnSeekBarChangeListener(simpleSeekListener { p ->
            curYPercent = (4 + p).coerceIn(4, 72)
            applyPreview()
        })
        sbAlpha.setOnSeekBarChangeListener(simpleSeekListener { p ->
            curAlpha = p.coerceIn(0, 100)
            applyPreview()
        })

        btnDemo.setOnClickListener {
            showDemoGrab = !showDemoGrab
            applyPreview()
        }

        controlView.findViewById<View>(R.id.btnLockCalibCancel).setOnClickListener {
            stopCalibrationLocked()
            syncOverlayState()
        }

        controlView.findViewById<View>(R.id.btnLockCalibSave).setOnClickListener {
            prefs.saveLockscreenConfig(curYPercent, curAlpha)
            prefs.lockscreenWidgetEnabled = true
            stopCalibrationLocked()
            Toast.makeText(
                hostCtx,
                "Đã lưu Màn hình khóa (Y=$curYPercent% · Kính=$curAlpha%) — khóa máy và bật sáng để xem!",
                Toast.LENGTH_LONG
            ).show()
            syncOverlayState()
            onSaved?.invoke()
        }

        val addedPreview = runCatching { wm.addView(previewView, previewLp); true }.getOrDefault(false)
        val addedCtrl = if (addedPreview) {
            runCatching { wm.addView(controlView, controlLp); true }.getOrDefault(false)
        } else {
            false
        }

        if (addedPreview && addedCtrl) {
            activeWindowManager = wm
            activeHostIsAccessibility = isAcc
            lockCalibPreviewView = previewView
            lockCalibPreviewParams = previewLp
            lockCalibControlView = controlView
            lockCalibControlParams = controlLp
            applyPreview()
        } else {
            if (addedPreview) runCatching { wm.removeViewImmediate(previewView) }
            isCalibrating = false
            syncOverlayState()
        }
    }

    private fun attachCalibratorLocked(
        hostCtx: Context,
        isAcc: Boolean,
        forMusic: Boolean,
        onSaved: (() -> Unit)?
    ) {
        val wm = hostCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val prefs = WidgetPrefs(hostCtx)

        val minW = if (forMusic) 64 else 50
        val maxW = if (forMusic) 220 else 200
        val minH = if (forMusic) 20 else 18
        val maxH = if (forMusic) 50 else 48

        val initial = if (forMusic) {
            resolveMusicProfile(hostCtx, prefs)
        } else {
            resolveIdleProfile(hostCtx, prefs)
        }
        var curY = initial.yDp
        var curW = initial.widthDp.coerceIn(minW, maxW)
        var curH = initial.heightDp.coerceIn(minH, maxH)

        val windowType = if (isAcc) {
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        }

        val frameView = View(hostCtx).apply {
            setBackgroundResource(R.drawable.bg_island_calibrate_frame)
        }
        val frameLp = WindowManager.LayoutParams(
            dp(hostCtx, curW),
            dp(hostCtx, curH),
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(hostCtx, curY)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val themedCtx = ContextThemeWrapper(hostCtx, R.style.Theme_DocThongBao)
        val controlView = LayoutInflater.from(themedCtx).inflate(R.layout.view_island_calibrator, null)
        val cardWidthPx = (hostCtx.resources.displayMetrics.widthPixels - dp(hostCtx, 28)).coerceAtLeast(dp(hostCtx, 260))
        val controlLp = WindowManager.LayoutParams(
            cardWidthPx,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = resolveStatusBarHeightPx(hostCtx) + dp(hostCtx, 28)
        }

        val tvTitle = controlView.findViewById<TextView>(R.id.tvCalibTitle)
        val tvHint = controlView.findViewById<TextView>(R.id.tvCalibHint)
        val tvY = controlView.findViewById<TextView>(R.id.tvCalibY)
        val sbY = controlView.findViewById<SeekBar>(R.id.sbCalibY)
        val tvW = controlView.findViewById<TextView>(R.id.tvCalibW)
        val sbW = controlView.findViewById<SeekBar>(R.id.sbCalibW)
        val tvH = controlView.findViewById<TextView>(R.id.tvCalibH)
        val sbH = controlView.findViewById<SeekBar>(R.id.sbCalibH)

        tvTitle.text = if (forMusic) {
            "Đo viên thuốc (khi phát nhạc)"
        } else {
            "Chỉnh viên thuốc (khi không phát nhạc)"
        }
        tvHint.text = if (forMusic) {
            "Bật nhạc để hiện viên thuốc gốc của máy, rồi căn khung viền xanh ôm khít 4 cạnh và bấm Lưu."
        } else {
            "Chỉnh khung viền xanh gọn đẹp quanh lỗ camera theo ý bạn cho lúc không phát nhạc rồi bấm Lưu."
        }

        sbY.max = 48
        sbW.max = maxW - minW
        sbH.max = maxH - minH

        val cyanTint = ColorStateList.valueOf(Color.parseColor("#38BDF8"))
        listOf(sbY, sbW, sbH).forEach { sb ->
            sb.progressTintList = cyanTint
            sb.thumbTintList = cyanTint
        }

        fun applyFramePreview() {
            curY = curY.coerceIn(0, 48)
            curW = curW.coerceIn(minW, maxW)
            curH = curH.coerceIn(minH, maxH)
            tvY.text = "$curY dp"
            tvW.text = "$curW dp"
            tvH.text = "$curH dp"
            if (sbY.progress != curY) sbY.progress = curY
            if (sbW.progress != curW - minW) sbW.progress = curW - minW
            if (sbH.progress != curH - minH) sbH.progress = curH - minH

            frameLp.y = dp(hostCtx, curY)
            frameLp.width = dp(hostCtx, curW)
            frameLp.height = dp(hostCtx, curH)
            runCatching { wm.updateViewLayout(frameView, frameLp) }
        }

        sbY.setOnSeekBarChangeListener(simpleSeekListener { p ->
            curY = p
            applyFramePreview()
        })
        sbW.setOnSeekBarChangeListener(simpleSeekListener { p ->
            curW = minW + p
            applyFramePreview()
        })
        sbH.setOnSeekBarChangeListener(simpleSeekListener { p ->
            curH = minH + p
            applyFramePreview()
        })

        controlView.findViewById<View>(R.id.btnCalibYMinus).setOnClickListener { curY -= 1; applyFramePreview() }
        controlView.findViewById<View>(R.id.btnCalibYPlus).setOnClickListener { curY += 1; applyFramePreview() }
        controlView.findViewById<View>(R.id.btnCalibWMinus).setOnClickListener { curW -= 2; applyFramePreview() }
        controlView.findViewById<View>(R.id.btnCalibWPlus).setOnClickListener { curW += 2; applyFramePreview() }
        controlView.findViewById<View>(R.id.btnCalibHMinus).setOnClickListener { curH -= 1; applyFramePreview() }
        controlView.findViewById<View>(R.id.btnCalibHPlus).setOnClickListener { curH += 1; applyFramePreview() }

        controlView.findViewById<View>(R.id.btnCalibAuto).setOnClickListener {
            val fresh = autoMeasureNativeOrCutout(hostCtx)
            if (forMusic) {
                curY = fresh.geometry.yDp
                curW = fresh.geometry.widthDp
                curH = fresh.geometry.heightDp
            } else {
                val baseH = fresh.geometry.heightDp.coerceAtMost(29)
                curY = (fresh.geometry.yDp + (fresh.geometry.heightDp - baseH) / 2).coerceAtLeast(0)
                curW = 94
                curH = baseH
            }
            applyFramePreview()
            Toast.makeText(hostCtx, "Đã tự căn theo trục lỗ camera của máy", Toast.LENGTH_SHORT).show()
        }

        controlView.findViewById<View>(R.id.btnCalibCancel).setOnClickListener {
            stopCalibrationLocked()
            syncOverlayState()
        }

        controlView.findViewById<View>(R.id.btnCalibSave).setOnClickListener {
            if (forMusic) {
                prefs.saveMeasuredIsland(curY, curW, curH)
            } else {
                prefs.saveMeasuredIdleIsland(curY, curW, curH)
            }
            stopCalibrationLocked()
            val musicActive = MediaSessionBridge.readSnapshot(hostCtx) != null
            val hasDelivery = prefs.islandShowDelivery && DeliveryTrackerStore.snapshot().isNotEmpty()
            if (forMusic && prefs.islandYieldNativeMusic && musicActive && !hasDelivery) {
                cycleState.syncMusicTransition(false, true, false)
                cycleState.syncMusicTransition(true, true, false)
            } else {
                cycleState.forceVisible()
            }
            syncOverlayState()
            val label = if (forMusic) "khi phát nhạc" else "khi không phát nhạc"
            Toast.makeText(
                hostCtx,
                "Đã lưu kích thước $label (${curW}×${curH} dp · Y ${curY} dp)",
                Toast.LENGTH_SHORT
            ).show()
            onSaved?.invoke()
        }

        val addedFrame = runCatching {
            wm.addView(frameView, frameLp)
            true
        }.getOrDefault(false)
        val addedControl = if (addedFrame) {
            runCatching {
                wm.addView(controlView, controlLp)
                true
            }.getOrDefault(false)
        } else {
            false
        }

        if (addedFrame && addedControl) {
            activeWindowManager = wm
            activeHostIsAccessibility = isAcc
            calibFrameView = frameView
            calibFrameParams = frameLp
            calibControlView = controlView
            applyFramePreview()
        } else {
            if (addedFrame) runCatching { wm.removeViewImmediate(frameView) }
            isCalibrating = false
            syncOverlayState()
        }
    }

    private fun stopCalibrationLocked() {
        isCalibrating = false
        calibControlView?.let { v -> runCatching { activeWindowManager?.removeViewImmediate(v) } }
        calibFrameView?.let { v -> runCatching { activeWindowManager?.removeViewImmediate(v) } }
        lockCalibControlView?.let { v -> runCatching { activeWindowManager?.removeViewImmediate(v) } }
        lockCalibPreviewView?.let { v -> runCatching { activeWindowManager?.removeViewImmediate(v) } }
        calibControlView = null
        calibFrameView = null
        calibFrameParams = null
        lockCalibControlView = null
        lockCalibControlParams = null
        lockCalibPreviewView = null
        lockCalibPreviewParams = null
    }

    private fun autoMeasureNativeOrCutout(context: Context): AutoMeasureResult {
        val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
        val screenWidthPx = context.resources.displayMetrics.widthPixels
        val statusBarH = resolveStatusBarHeightPx(context)

        val acc = accessibilityHost
        if (acc != null) {
            val rect = Rect()
            val windows = runCatching { acc.windows }.getOrNull().orEmpty()
            for (w in windows) {
                if (w.type != AccessibilityWindowInfo.TYPE_SYSTEM) continue
                w.getBoundsInScreen(rect)
                val wPx = rect.width()
                val hPx = rect.height()
                val centerOffsetPx = abs((rect.left + rect.right) / 2 - screenWidthPx / 2)
                val looksLikeNativeIsland =
                    rect.top in 0..(statusBarH + dp(context, 12)) &&
                        wPx in (screenWidthPx * 0.18f).toInt()..(screenWidthPx * 0.65f).toInt() &&
                        hPx in dp(context, 20)..dp(context, 54) &&
                        centerOffsetPx <= dp(context, 20)
                if (looksLikeNativeIsland) {
                    return AutoMeasureResult(
                        geometry = IslandPillGeometry(
                            yDp = (rect.top / density).roundToInt().coerceIn(0, 48),
                            widthDp = (wPx / density).roundToInt().coerceIn(64, 220),
                            heightDp = (hPx / density).roundToInt().coerceIn(20, 50)
                        ),
                        fromSystemWindow = true
                    )
                }
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            val cutoutRect = runCatching {
                wm?.currentWindowMetrics?.windowInsets?.displayCutout?.boundingRects?.firstOrNull()
            }.getOrNull()
            if (cutoutRect != null && cutoutRect.height() > 0) {
                val cutoutCenterY = (cutoutRect.top + cutoutRect.bottom) / 2f
                val targetHDp = ((cutoutRect.height() / density) + 8f).roundToInt().coerceIn(28, 38)
                val targetYDp = ((cutoutCenterY / density) - targetHDp / 2f).roundToInt().coerceIn(4, 24)
                return AutoMeasureResult(
                    geometry = IslandPillGeometry(yDp = targetYDp, widthDp = 114, heightDp = targetHDp),
                    fromSystemWindow = false
                )
            }
        }

        return AutoMeasureResult(
            geometry = IslandPillGeometry(yDp = 9, widthDp = 114, heightDp = 34),
            fromSystemWindow = false
        )
    }

    private fun resolveMusicProfile(context: Context, prefs: WidgetPrefs): IslandPillGeometry {
        if (prefs.islandHasMeasured) {
            return IslandPillGeometry(
                yDp = prefs.islandMeasuredYDp,
                widthDp = prefs.islandMeasuredWDp,
                heightDp = prefs.islandMeasuredHDp
            )
        }
        val cached = cachedCutoutGeometry
        if (cached != null) return cached
        val computed = autoMeasureNativeOrCutout(context).geometry
        cachedCutoutGeometry = computed
        return computed
    }

    private fun resolveIdleProfile(context: Context, prefs: WidgetPrefs): IslandPillGeometry {
        if (prefs.islandHasIdleMeasured) {
            return IslandPillGeometry(
                yDp = prefs.islandIdleYDp,
                widthDp = prefs.islandIdleWDp,
                heightDp = prefs.islandIdleHDp
            )
        }
        val music = resolveMusicProfile(context, prefs)
        val idleH = music.heightDp.coerceAtMost(28)
        val idleY = (music.yDp + (music.heightDp - idleH) / 2).coerceAtLeast(0)
        return IslandPillGeometry(yDp = idleY, widthDp = 94, heightDp = idleH)
    }

    private fun ensureListenersRegistered() {
        if (listenersRegistered) return
        listenersRegistered = true
        DeliveryTrackerStore.addListener(deliveryListener)
        MediaSessionBridge.addListener(mediaListener)
        UnreadNotifStore.addListener(unreadNotifListener)
    }

    private fun resolveHost(): Pair<Context, Boolean>? {
        accessibilityHost?.let { return it to true }
        val fb = fallbackHost ?: return null
        if (canDrawFallbackOverlay(fb)) {
            return fb to false
        }
        return null
    }

    private fun syncOverlayState() {
        if (isCalibrating) return
        val hostPair = resolveHost()
        if (hostPair == null) {
            detachAllViewsLocked()
            return
        }
        val (hostCtx, isAcc) = hostPair
        val prefs = WidgetPrefs(hostCtx)

        if (!isScreenInteractive || isLandscape) {
            detachAllViewsLocked()
            return
        }

        if (activeHostIsAccessibility != isAcc && (pillView != null || expandedView != null || lockscreenView != null)) {
            detachAllViewsLocked()
        }

        val deliveries = if (prefs.islandShowDelivery || prefs.lockscreenShowDelivery) {
            DeliveryTrackerStore.snapshot()
        } else {
            emptyList()
        }

        // Part 1: Dynamic Island Pill & Expanded Card (when enabled)
        if (!prefs.islandEnabled) {
            mainHandler.removeCallbacks(expandedTicker)
            mainHandler.removeCallbacks(unreadSlideTicker)
            isExpanded = false
            removeExpandedLocked()
            removePillLocked()
        } else {
            val islandDeliveries = if (prefs.islandShowDelivery) deliveries else emptyList()
            val mediaSnap = MediaSessionBridge.readSnapshot(hostCtx)
            val isMusicActive = mediaSnap != null
            val hs = DeviceStatusReader.readHeadsetStatus(hostCtx)
            val unreadGroups = UnreadNotifStore.groupedApps()

            // If headset just connected while on TempWidget (with no unread alerts), smoothly switch to Headset tab!
            if (hs.connected && !lastHeadsetConnected && unreadGroups.isEmpty() && islandDeliveries.isEmpty()) {
                cycleState.selectPage("headset")
            }
            lastHeadsetConnected = hs.connected

            val pTabs = buildPillTabs(prefs, islandDeliveries, unreadGroups, hs, mediaSnap)
            val eTabs = buildExpandedTabs(hostCtx, prefs, islandDeliveries, unreadGroups, mediaSnap)
            pillTabs = pTabs
            expandedTabs = eTabs

            cycleState.syncMusicTransition(
                isMusicActive = isMusicActive,
                yieldNativeMusic = prefs.islandYieldNativeMusic,
                hasActiveDelivery = islandDeliveries.isNotEmpty()
            )

            val hasLiveActivity = islandDeliveries.isNotEmpty() || unreadGroups.isNotEmpty() || hs.connected || isMusicActive
            if (!hasLiveActivity && !prefs.islandAlwaysShowIdle) {
                mainHandler.removeCallbacks(expandedTicker)
                mainHandler.removeCallbacks(unreadSlideTicker)
                isExpanded = false
                removeExpandedLocked()
                removePillLocked()
            } else {
                cycleState.ensureValidSelection(pTabs.map { it.id })
                if (eTabs.isEmpty()) {
                    if (isExpanded) {
                        isExpanded = false
                        mainHandler.removeCallbacks(expandedTicker)
                        removeExpandedLocked()
                    }
                } else if (eTabs.none { it.id == selectedExpandedTabId }) {
                    selectedExpandedTabId = eTabs.first().id
                }

                if (isExpanded) {
                    mainHandler.removeCallbacks(unreadSlideTicker)
                    if (expandedView == null) {
                        attachExpandedLocked(hostCtx, isAcc)
                    }
                    renderExpandedContent()
                } else {
                    if (pillView == null) {
                        attachPillLocked(hostCtx, isAcc)
                    }
                    renderPillContent(hostCtx, prefs, isMusicActive)
                    scheduleUnreadSlideTickerIfNeeded()
                }
            }
        }

        // Part 2: Pass-Through Lockscreen Widget + Live Ride/Delivery Card (auto-hides instantly on unlock!)
        val lockDeliveries = if (prefs.lockscreenShowDelivery) deliveries else emptyList()
        syncLockscreenOverlayLocked(hostCtx, isAcc, prefs, lockDeliveries)
    }

    private fun syncLockscreenOverlayLocked(
        hostCtx: Context,
        isAcc: Boolean,
        prefs: WidgetPrefs,
        deliveries: List<TrackedOrder>
    ) {
        val locked = isKeyguardLocked(hostCtx)
        val shouldShow = locked &&
            !isExpanded &&
            !isCalibrating &&
            (prefs.lockscreenWidgetEnabled || deliveries.isNotEmpty())

        if (!shouldShow) {
            removeLockscreenLocked()
            return
        }

        val mediaSnap = MediaSessionBridge.readSnapshot(hostCtx)
        if (isLockscreenMusicOpen && mediaSnap == null) {
            isLockscreenMusicOpen = false
        }
        val wantTouchable = isLockscreenMusicOpen && mediaSnap != null

        val wm = hostCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val screenW = hostCtx.resources.displayMetrics.widthPixels.coerceAtLeast(320)
        val screenH = hostCtx.resources.displayMetrics.heightPixels.coerceAtLeast(1000)
        val targetY = (screenH * prefs.lockscreenYPercent / 100f).roundToInt()

        // Recreate window when toggling between pass-through Widget and interactive Music controls
        if (lockscreenView != null && lockscreenIsTouchable != wantTouchable) {
            removeLockscreenViewOnlyLocked()
        }

        var view = lockscreenView
        if (view == null) {
            val windowType = if (isAcc) {
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            } else {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            }
            val themedCtx = ContextThemeWrapper(hostCtx, R.style.Theme_DocThongBao)
            val created = LayoutInflater.from(themedCtx).inflate(R.layout.view_lockscreen_overlay, null)
            val windowFlags = if (wantTouchable) {
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
            } else {
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
            }
            val lp = WindowManager.LayoutParams(
                screenW,
                WindowManager.LayoutParams.WRAP_CONTENT,
                windowType,
                windowFlags,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = targetY
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            if (wantTouchable) {
                wireLockscreenMusicControls(hostCtx, created)
            }
            val added = runCatching {
                wm.addView(created, lp)
                true
            }.getOrDefault(false)
            if (!added) return
            activeWindowManager = wm
            activeHostIsAccessibility = isAcc
            lockscreenView = created
            lockscreenParams = lp
            lockscreenIsTouchable = wantTouchable
            view = created

            if (wantTouchable) {
                val musicCard = created.findViewById<View>(R.id.lockMusicCard)
                musicCard.alpha = 0f
                musicCard.scaleX = 0.94f
                musicCard.scaleY = 0.90f
                musicCard.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(170L).start()
            }
        } else {
            val lp = lockscreenParams
            if (lp != null && lp.y != targetY) {
                lp.y = targetY
                runCatching { wm.updateViewLayout(view, lp) }
            }
        }

        bindLockscreenOverlayView(
            context = hostCtx,
            root = view,
            showWidget = prefs.lockscreenWidgetEnabled,
            order = deliveries.firstOrNull(),
            bgAlphaPercent = prefs.lockscreenBgAlpha,
            mediaSnap = mediaSnap,
            musicOpen = wantTouchable
        )
        syncLockscreenMusicHitboxLocked(
            hostCtx = hostCtx,
            isAcc = isAcc,
            lockRoot = view,
            enabled = prefs.lockscreenWidgetEnabled && !wantTouchable && mediaSnap != null
        )
        mainHandler.removeCallbacks(lockscreenTicker)
        mainHandler.postDelayed(lockscreenTicker, 500L)
    }

    private fun wireLockscreenMusicControls(hostCtx: Context, root: View) {
        val musicCard = root.findViewById<IslandSwipeLayout>(R.id.lockMusicCard)
        val sb = root.findViewById<SeekBar>(R.id.sbLockMusicProgress)

        fun closeMusicBackToWidget() {
            isLockscreenMusicOpen = false
            isDraggingLockMusicSeek = false
            syncOverlayState()
        }

        musicCard.ignoredSwipeViews = listOf(sb)
        musicCard.onSwipeUp = { closeMusicBackToWidget() }

        root.findViewById<View>(R.id.btnLockMusicBackWidget).setOnClickListener {
            closeMusicBackToWidget()
        }
        root.findViewById<View>(R.id.btnLockMusicPrev).setOnClickListener {
            MediaSessionBridge.skipToPrevious(hostCtx)
            scheduleQuickLockscreenSync()
        }
        root.findViewById<View>(R.id.btnLockMusicRew10).setOnClickListener {
            MediaSessionBridge.seekBy(hostCtx, -10_000L)
            scheduleQuickLockscreenSync()
        }
        root.findViewById<View>(R.id.btnLockMusicPlayPause).setOnClickListener {
            MediaSessionBridge.togglePlayPause(hostCtx)
            scheduleQuickLockscreenSync()
        }
        root.findViewById<View>(R.id.btnLockMusicFwd10).setOnClickListener {
            MediaSessionBridge.seekBy(hostCtx, 10_000L)
            scheduleQuickLockscreenSync()
        }
        root.findViewById<View>(R.id.btnLockMusicNext).setOnClickListener {
            MediaSessionBridge.skipToNext(hostCtx)
            scheduleQuickLockscreenSync()
        }

        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val dur = MediaSessionBridge.readSnapshot(hostCtx)?.durationMs ?: 0L
                    if (dur > 0L) {
                        val previewPos = (dur * progress) / 1000L
                        root.findViewById<TextView>(R.id.tvLockMusicPos)?.text =
                            MediaTimeFormatter.formatDuration(previewPos)
                    }
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                isDraggingLockMusicSeek = true
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                isDraggingLockMusicSeek = false
                val dur = MediaSessionBridge.readSnapshot(hostCtx)?.durationMs ?: 0L
                val p = seekBar?.progress ?: 0
                if (dur > 0L) {
                    MediaSessionBridge.seekTo(hostCtx, (dur * p) / 1000L)
                    scheduleQuickLockscreenSync()
                }
            }
        })
    }

    private fun scheduleQuickLockscreenSync() {
        mainHandler.postDelayed({
            if (lockscreenView != null && isLockscreenMusicOpen) {
                syncOverlayState()
            }
        }, 200L)
    }

    /**
     * Attaches a tiny invisible click hitbox strictly over the top-right Music square (wMusicPill)
     * on the Lockscreen Widget so 90%+ of the Widget remains 100% pass-through for unlocking,
     * while tapping directly on the playing Music tile seamlessly swaps the Widget into Music controls!
     */
    private fun syncLockscreenMusicHitboxLocked(
        hostCtx: Context,
        isAcc: Boolean,
        lockRoot: View,
        enabled: Boolean
    ) {
        if (!enabled) {
            removeLockMusicHitboxLocked()
            return
        }
        val musicTile = lockRoot.findViewById<View>(R.id.wMusicPill)
        if (musicTile == null) {
            removeLockMusicHitboxLocked()
            return
        }
        musicTile.post {
            if (lockscreenView !== lockRoot || isLockscreenMusicOpen || !isScreenInteractive || isExpanded || isCalibrating || !isKeyguardLocked(hostCtx)) {
                removeLockMusicHitboxLocked()
                return@post
            }
            if (musicTile.visibility != View.VISIBLE || musicTile.width <= 0 || musicTile.height <= 0) {
                removeLockMusicHitboxLocked()
                return@post
            }
            val loc = IntArray(2)
            musicTile.getLocationOnScreen(loc)
            val pad = dp(hostCtx, 4)
            val targetX = (loc[0] - pad).coerceAtLeast(0)
            val targetY = (loc[1] - pad).coerceAtLeast(0)
            val targetW = musicTile.width + pad * 2
            val targetH = musicTile.height + pad * 2

            val wm = hostCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val existing = lockMusicHitboxView
            if (existing == null) {
                val windowType = if (isAcc) {
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                } else {
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                }
                val hitView = View(hostCtx).apply {
                    isClickable = true
                    setOnClickListener {
                        if (MediaSessionBridge.readSnapshot(hostCtx) != null) {
                            isLockscreenMusicOpen = true
                            removeLockMusicHitboxLocked()
                            syncOverlayState()
                        }
                    }
                }
                val lp = WindowManager.LayoutParams(
                    targetW,
                    targetH,
                    windowType,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = targetX
                    y = targetY
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                }
                val added = runCatching { wm.addView(hitView, lp); true }.getOrDefault(false)
                if (added) {
                    lockMusicHitboxView = hitView
                    lockMusicHitboxParams = lp
                }
            } else {
                val lp = lockMusicHitboxParams
                if (lp != null && (lp.x != targetX || lp.y != targetY || lp.width != targetW || lp.height != targetH)) {
                    lp.x = targetX
                    lp.y = targetY
                    lp.width = targetW
                    lp.height = targetH
                    runCatching { wm.updateViewLayout(existing, lp) }
                }
            }
        }
    }

    private fun bindLockscreenOverlayView(
        context: Context,
        root: View,
        showWidget: Boolean,
        order: TrackedOrder?,
        bgAlphaPercent: Int,
        mediaSnap: MediaPlaybackSnapshot? = null,
        musicOpen: Boolean = false
    ) {
        val prefs = WidgetPrefs(context)
        val now = Calendar.getInstance()
        val theme = HomeInfoWidgetProvider.resolveLockscreenTheme(context, prefs.themeStyle, now)

        val glassDrawable = createLockscreenGlassDrawable(
            context = context,
            isDark = theme.isDark,
            alphaPercent = bgAlphaPercent,
            pureBlack = prefs.themeStyle == WidgetThemeStyle.DARK
        )

        // 1. Live Delivery / Ride Card (Grab, Xanh SM, Be, ShopeeFood, Shopee...)
        val deliveryCard = root.findViewById<View>(R.id.lockDeliveryCard)
        if (order != null) {
            deliveryCard.visibility = View.VISIBLE
            deliveryCard.background = createLockscreenGlassDrawable(
                context = context,
                isDark = theme.isDark,
                alphaPercent = bgAlphaPercent.coerceAtLeast(52),
                pureBlack = prefs.themeStyle == WidgetThemeStyle.DARK
            )

            val ivIcon = root.findViewById<ImageView>(R.id.ivLockDeliveryIcon)
            val appBmp = loadRoundedAppIcon(context, order.packageName, 72)
            if (appBmp != null) {
                ivIcon.clearColorFilter()
                ivIcon.setImageBitmap(appBmp)
            } else {
                ivIcon.setImageResource(R.drawable.ic_island_delivery)
                ivIcon.setColorFilter(order.accentColor)
            }

            root.findViewById<TextView>(R.id.tvLockDeliveryApp).apply {
                text = order.appName
                setTextColor(order.accentColor)
            }

            val tvPlate = root.findViewById<TextView>(R.id.tvLockDeliveryPlate)
            if (!order.licensePlate.isNullOrBlank()) {
                tvPlate.visibility = View.VISIBLE
                tvPlate.text = order.licensePlate
                tvPlate.setTextColor(theme.primaryColor)
                tvPlate.background = createPlatePillDrawable(context, order.accentColor, theme.isDark)
            } else {
                tvPlate.visibility = View.GONE
            }

            root.findViewById<TextView>(R.id.tvLockDeliveryBadge).apply {
                text = order.compactBadge
                setTextColor(order.accentColor)
                background = createPlatePillDrawable(context, order.accentColor, theme.isDark)
            }

            root.findViewById<TextView>(R.id.tvLockDeliveryTitle).apply {
                text = order.title
                setTextColor(theme.primaryColor)
            }

            root.findViewById<TextView>(R.id.tvLockDeliveryDetail).apply {
                text = order.detail
                setTextColor(theme.secondaryColor)
            }

            root.findViewById<ImageView>(R.id.ivLockDeliveryProgress).setImageBitmap(
                WidgetGraphicRenderer.renderProgressBarBitmap(
                    percent = order.progressPercent,
                    fillColor = order.accentColor,
                    trackColor = theme.trackColor,
                    widthPx = 420,
                    heightPx = 12
                )
            )

            val stepLabels = order.orderKind.stepLabelsVi()
            val stepIds = listOf(R.id.tvLockStep0, R.id.tvLockStep1, R.id.tvLockStep2, R.id.tvLockStep3)
            stepIds.forEachIndexed { idx, id ->
                root.findViewById<TextView>(id)?.apply {
                    text = stepLabels.getOrElse(idx) { "" }
                    val reached = idx <= order.stage.stepIndex
                    setTextColor(if (reached) order.accentColor else theme.secondaryColor)
                    setTypeface(null, if (idx == order.stage.stepIndex) Typeface.BOLD else Typeface.NORMAL)
                }
            }
        } else {
            deliveryCard.visibility = View.GONE
        }

        // 2. Live Widget vs Interactive Lockscreen Music Controls (mutually exclusive: opening Music hides Widget to make room!)
        val widgetCard = root.findViewById<View>(R.id.lockWidgetCard)
        val musicCard = root.findViewById<View>(R.id.lockMusicCard)
        if (musicOpen && mediaSnap != null) {
            widgetCard.visibility = View.GONE
            musicCard.visibility = View.VISIBLE
            musicCard.background = createLockscreenGlassDrawable(
                context = context,
                isDark = theme.isDark,
                alphaPercent = bgAlphaPercent.coerceAtLeast(62),
                pureBlack = prefs.themeStyle == WidgetThemeStyle.DARK
            )
            bindLockscreenMusicCard(context, root, mediaSnap, theme)
        } else {
            musicCard.visibility = View.GONE
            if (showWidget) {
                widgetCard.visibility = View.VISIBLE
                widgetCard.background = glassDrawable
                val widgetView = root.findViewById<View>(R.id.lockWidgetInclude)
                if (widgetView != null) {
                    HomeInfoWidgetProvider.bindViewPreview(context, widgetView, overrideTheme = theme)
                    widgetView.background = null
                }
            } else {
                widgetCard.visibility = View.GONE
            }
        }
    }

    private fun bindLockscreenMusicCard(
        context: Context,
        root: View,
        snap: MediaPlaybackSnapshot,
        theme: com.thaitrungtin.docthongbao.widget.ResolvedWidgetTheme
    ) {
        root.findViewById<TextView>(R.id.tvLockMusicTitle).apply {
            text = snap.title
            setTextColor(theme.primaryColor)
        }
        root.findViewById<TextView>(R.id.tvLockMusicArtist).apply {
            text = snap.artist.ifBlank { "Đang phát trên máy" }
            setTextColor(theme.secondaryColor)
        }
        root.findViewById<ImageView>(R.id.ivLockMusicArt).setImageBitmap(
            WidgetGraphicRenderer.renderRoundedArtworkBitmap(
                source = snap.artwork,
                sizePx = 128,
                cornerRadiusPx = 24f,
                isDark = theme.isDark
            )
        )
        root.findViewById<TextView>(R.id.btnLockMusicBackWidget).apply {
            setBackgroundResource(theme.pillBgRes)
            setTextColor(theme.primaryColor)
        }
        root.findViewById<View>(R.id.lockMusicDragHandle)?.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(context, 4).toFloat()
            setColor(if (theme.isDark) Color.parseColor("#4DFFFFFF") else Color.parseColor("#33111827"))
        }

        val btnPlayPause = root.findViewById<ImageView>(R.id.btnLockMusicPlayPause)
        btnPlayPause.setImageResource(if (snap.isPlaying) R.drawable.ic_media_pause else R.drawable.ic_media_play)

        listOf(
            R.id.btnLockMusicPrev,
            R.id.btnLockMusicRew10,
            R.id.btnLockMusicPlayPause,
            R.id.btnLockMusicFwd10,
            R.id.btnLockMusicNext
        ).forEach { id ->
            root.findViewById<ImageView>(id)?.setColorFilter(theme.primaryColor)
        }

        val tvPos = root.findViewById<TextView>(R.id.tvLockMusicPos).apply { setTextColor(theme.secondaryColor) }
        val tvDur = root.findViewById<TextView>(R.id.tvLockMusicDur).apply { setTextColor(theme.secondaryColor) }
        val sb = root.findViewById<SeekBar>(R.id.sbLockMusicProgress).apply {
            progressTintList = ColorStateList.valueOf(theme.primaryColor)
            thumbTintList = ColorStateList.valueOf(theme.primaryColor)
            progressBackgroundTintList = ColorStateList.valueOf(theme.trackColor)
        }

        if (!isDraggingLockMusicSeek) {
            val dur = snap.durationMs
            val pos = snap.currentPositionMs()
            tvPos.text = MediaTimeFormatter.formatDuration(pos)
            if (dur > 0L) {
                tvDur.text = MediaTimeFormatter.formatDuration(dur)
                sb.isEnabled = true
                sb.progress = ((pos * 1000L) / dur).toInt().coerceIn(0, 1000)
            } else {
                tvDur.text = "--:--"
                sb.isEnabled = false
                sb.progress = 0
            }
        }
    }

    private fun createLockscreenGlassDrawable(
        context: Context,
        isDark: Boolean,
        alphaPercent: Int,
        pureBlack: Boolean = false
    ): GradientDrawable {
        val effectivePercent = if (pureBlack) 100 else alphaPercent.coerceIn(0, 100)
        val alpha = ((effectivePercent * 255) / 100).coerceIn(0, 255)
        val fill = when {
            pureBlack -> Color.argb(255, 0, 0, 0)
            isDark -> Color.argb(alpha, 0, 0, 0)
            else -> Color.argb(alpha, 248, 250, 252)
        }
        val strokeAlpha = if (effectivePercent <= 10) 45 else 68
        val stroke = if (isDark) Color.argb(strokeAlpha, 255, 255, 255) else Color.argb(strokeAlpha, 15, 23, 42)
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(context, 22).toFloat()
            setColor(fill)
            setStroke(dp(context, 1), stroke)
        }
    }

    private fun createPlatePillDrawable(context: Context, accentColor: Int, isDark: Boolean): GradientDrawable {
        val bgAlpha = if (isDark) 42 else 30
        val strokeAlpha = if (isDark) 130 else 110
        val r = Color.red(accentColor)
        val g = Color.green(accentColor)
        val b = Color.blue(accentColor)
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(context, 8).toFloat()
            setColor(Color.argb(bgAlpha, r, g, b))
            setStroke(dp(context, 1), Color.argb(strokeAlpha, r, g, b))
        }
    }

    private fun buildPillTabs(
        prefs: WidgetPrefs,
        deliveries: List<TrackedOrder>,
        unreadGroups: List<UnreadAppGroup>,
        hs: HeadsetStatus,
        mediaSnap: MediaPlaybackSnapshot?
    ): List<PillTab> {
        val tabs = ArrayList<PillTab>(5)
        for (o in deliveries) {
            tabs.add(PillTab.Delivery(o))
        }
        if (unreadGroups.isNotEmpty()) {
            tabs.add(PillTab.Unread(unreadGroups))
        }
        if (hs.connected) {
            tabs.add(PillTab.Headset(hs))
        }
        if (!prefs.islandYieldNativeMusic && mediaSnap != null) {
            tabs.add(PillTab.Music(mediaSnap))
        }
        tabs.add(PillTab.TempWidget)
        return tabs
    }

    private fun shouldSuppressWidgetFromPill(context: Context, prefs: WidgetPrefs): Boolean {
        if (isKeyguardLocked(context)) {
            return prefs.lockscreenWidgetEnabled
        }
        val liveOnHome = (accessibilityHost as? IslandAccessibilityService)?.isCurrentlyOnHomeScreen()
            ?: isOnHomeLauncher
        isOnHomeLauncher = liveOnHome
        if (liveOnHome && HomeInfoWidgetProvider.hasActiveWidgets(context)) {
            return true
        }
        return false
    }

    private fun buildExpandedTabs(
        context: Context,
        prefs: WidgetPrefs,
        deliveries: List<TrackedOrder>,
        unreadGroups: List<UnreadAppGroup>,
        mediaSnap: MediaPlaybackSnapshot?
    ): List<ExpandedTab> {
        val tabs = ArrayList<ExpandedTab>(4)
        for (o in deliveries) {
            tabs.add(ExpandedTab.Delivery(o))
        }
        if (unreadGroups.isNotEmpty()) {
            tabs.add(ExpandedTab.Unread(unreadGroups))
        }
        if (!prefs.islandYieldNativeMusic && mediaSnap != null) {
            tabs.add(ExpandedTab.Music(mediaSnap))
        }
        if (!shouldSuppressWidgetFromPill(context, prefs)) {
            tabs.add(ExpandedTab.Widget)
        }
        return tabs
    }

    private fun currentPillTab(): PillTab =
        pillTabs.firstOrNull { it.id == cycleState.selectedPageId }
            ?: pillTabs.firstOrNull()
            ?: PillTab.TempWidget

    private fun currentExpandedTab(): ExpandedTab? =
        expandedTabs.firstOrNull { it.id == selectedExpandedTabId }
            ?: expandedTabs.firstOrNull()

    private fun cyclePillTab(delta: Int) {
        val hostCtx = resolveHost()?.first ?: return
        val prefs = WidgetPrefs(hostCtx)
        if (pillTabs.isEmpty()) return

        val isMusicActive = MediaSessionBridge.readSnapshot(hostCtx) != null
        val revealed = cycleState.swipePill(
            pageIds = pillTabs.map { it.id },
            delta = delta,
            isMusicActive = isMusicActive,
            yieldNativeMusic = prefs.islandYieldNativeMusic
        )
        renderPillContent(hostCtx, prefs, isMusicActive)
        scheduleUnreadSlideTickerIfNeeded()
        if (revealed) {
            animatePillReveal()
        } else if (!cycleState.isHidden) {
            animatePillNudge(delta)
        }
    }

    private fun cycleExpandedTab(delta: Int) {
        if (expandedTabs.size <= 1) return
        val curIdx = expandedTabs.indexOfFirst { it.id == selectedExpandedTabId }.coerceAtLeast(0)
        val nextIdx = (curIdx + delta + expandedTabs.size) % expandedTabs.size
        selectedExpandedTabId = expandedTabs[nextIdx].id
        animateExpandedPageSwitch(delta)
        renderExpandedContent()
    }

    private fun scheduleUnreadSlideTickerIfNeeded() {
        mainHandler.removeCallbacks(unreadSlideTicker)
        if (isExpanded || isCalibrating || cycleState.isHidden || !isScreenInteractive || isLandscape) return
        val tab = currentPillTab() as? PillTab.Unread ?: return
        if (tab.groups.size > 1) {
            mainHandler.postDelayed(unreadSlideTicker, UNREAD_SLIDE_INTERVAL_MS)
        }
    }

    private fun animatePillNudge(direction: Int) {
        val view = pillView ?: return
        val shift = dp(view.context, if (direction > 0) -8 else 8).toFloat()
        view.animate().cancel()
        view.scaleX = 1f
        view.translationX = shift
        view.alpha = 0.8f
        view.animate()
            .translationX(0f)
            .alpha(1f)
            .setDuration(160L)
            .start()
    }

    private fun animatePillReveal() {
        val view = pillView ?: return
        view.animate().cancel()
        view.scaleX = 0.55f
        view.alpha = 0.2f
        view.animate()
            .scaleX(1f)
            .alpha(1f)
            .setDuration(170L)
            .start()
    }

    private fun animateExpandedPageSwitch(direction: Int) {
        val host = expandedView?.findViewById<View>(R.id.islandPageHost) ?: return
        val shift = dp(host.context, if (direction > 0) 24 else -24).toFloat()
        host.animate().cancel()
        host.translationX = shift
        host.alpha = 0.65f
        host.animate()
            .translationX(0f)
            .alpha(1f)
            .setDuration(170L)
            .start()
    }

    // =========================================================================
    // Compact Pill Window (Dual Measured Profiles + Sliding Unread Icons + Headset + Temp)
    // =========================================================================

    @SuppressLint("ClickableViewAccessibility")
    private fun attachPillLocked(hostCtx: Context, isAcc: Boolean) {
        val wm = hostCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val themedCtx = ContextThemeWrapper(hostCtx, R.style.Theme_DocThongBao)
        val view = LayoutInflater.from(themedCtx).inflate(R.layout.view_island_pill, null)
        val prefs = WidgetPrefs(hostCtx)
        val idle = resolveIdleProfile(hostCtx, prefs)

        val windowType = if (isAcc) {
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        }

        val lp = WindowManager.LayoutParams(
            dp(hostCtx, idle.widthDp),
            dp(hostCtx, idle.heightDp),
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(hostCtx, idle.yDp)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val swipeThreshold = dp(hostCtx, 18).toFloat()
        val tapSlop = dp(hostCtx, 12).toFloat()
        var downX = 0f
        var downY = 0f
        var handled = false

        view.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX
                    downY = ev.rawY
                    handled = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!handled) {
                        val dx = ev.rawX - downX
                        val dy = ev.rawY - downY
                        if (abs(dx) >= swipeThreshold && abs(dx) > abs(dy) * 1.15f) {
                            handled = true
                            cyclePillTab(if (dx < 0) 1 else -1)
                        } else if (dy >= swipeThreshold && dy > abs(dx) * 1.15f) {
                            handled = true
                            if (canExpandCurrentPillTab()) {
                                cycleState.forceVisible()
                                expandForCurrentPillTabLocked()
                            }
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!handled) {
                        val dx = ev.rawX - downX
                        val dy = ev.rawY - downY
                        if (abs(dx) <= tapSlop && abs(dy) <= tapSlop) {
                            if (!cycleState.isHidden) {
                                expandForCurrentPillTabLocked()
                            }
                        } else if (abs(dx) > abs(dy)) {
                            cyclePillTab(if (dx < 0) 1 else -1)
                        } else if (dy > 0) {
                            if (canExpandCurrentPillTab()) {
                                cycleState.forceVisible()
                                expandForCurrentPillTabLocked()
                            }
                        }
                    }
                    true
                }
                else -> false
            }
        }

        val added = runCatching {
            wm.addView(view, lp)
            true
        }.getOrDefault(false)

        if (added) {
            activeWindowManager = wm
            activeHostIsAccessibility = isAcc
            pillView = view
            pillLayoutParams = lp
        }
    }

    private fun updatePillLayoutParams(hostCtx: Context, geom: IslandPillGeometry) {
        val wm = activeWindowManager ?: return
        val view = pillView ?: return
        val lp = pillLayoutParams ?: return
        val targetW = dp(hostCtx, geom.widthDp)
        val targetH = dp(hostCtx, geom.heightDp)
        val targetY = dp(hostCtx, geom.yDp)
        if (lp.width != targetW || lp.height != targetH || lp.y != targetY) {
            lp.width = targetW
            lp.height = targetH
            lp.y = targetY
            runCatching { wm.updateViewLayout(view, lp) }
        }
    }

    private fun renderPillContent(context: Context, prefs: WidgetPrefs, isMusicActive: Boolean) {
        val view = pillView ?: return
        val musicProfile = resolveMusicProfile(context, prefs)
        val idleProfile = resolveIdleProfile(context, prefs)
        val geom = IslandCycleState.computePillGeometry(
            isHidden = cycleState.isHidden,
            musicProfile = musicProfile,
            idleProfile = idleProfile,
            isMusicActive = isMusicActive
        )

        val leftGroup = view.findViewById<View>(R.id.islandPillLeft)
        val rightGroup = view.findViewById<View>(R.id.islandPillRight)
        val spacer = view.findViewById<View>(R.id.islandCameraSpacer)
        val ivIcon = view.findViewById<ImageView>(R.id.islandPillIcon)
        val eqFlipper = view.findViewById<ViewFlipper>(R.id.islandPillEqFlipper)
        val eqPaused = view.findViewById<ImageView>(R.id.islandPillEqPaused)
        val tvRight = view.findViewById<TextView>(R.id.islandPillRightText)

        if (cycleState.isHidden) {
            view.background = null
            leftGroup.visibility = View.GONE
            rightGroup.visibility = View.GONE
            spacer.visibility = View.GONE
            updatePillLayoutParams(context, geom)
            return
        }

        view.setBackgroundResource(R.drawable.bg_island_pill)
        leftGroup.visibility = View.VISIBLE
        rightGroup.visibility = View.VISIBLE
        spacer.visibility = View.VISIBLE

        eqFlipper.visibility = View.GONE
        eqPaused.visibility = View.GONE
        tvRight.visibility = View.VISIBLE
        ivIcon.visibility = View.VISIBLE

        when (val tab = currentPillTab()) {
            is PillTab.Delivery -> {
                val order = tab.order
                val appBmp = loadRoundedAppIcon(context, order.packageName, 44)
                if (appBmp != null) {
                    ivIcon.clearColorFilter()
                    ivIcon.setImageBitmap(appBmp)
                } else {
                    ivIcon.setImageResource(R.drawable.ic_island_delivery)
                    ivIcon.setColorFilter(order.accentColor)
                }
                tvRight.text = order.compactBadge
                tvRight.setTextColor(order.accentColor)
            }
            is PillTab.Unread -> {
                renderUnreadPillSlot(context, tab.groups, animateSlideUp = false)
            }
            is PillTab.Headset -> {
                val hs = tab.status
                val pct = hs.effectivePercent()
                val color = WidgetColorPalette.headsetColor(hs.connected, pct, isDark = true)
                ivIcon.setImageResource(R.drawable.ic_w_headset)
                ivIcon.setColorFilter(color)
                tvRight.text = when {
                    pct != null -> "$pct%"
                    hs.isWired -> "Dây"
                    else -> "Bật"
                }
                tvRight.setTextColor(color)
            }
            is PillTab.Music -> {
                val snap = tab.snapshot
                ivIcon.clearColorFilter()
                ivIcon.setImageBitmap(
                    WidgetGraphicRenderer.renderRoundedArtworkBitmap(
                        source = snap.artwork,
                        sizePx = 44,
                        cornerRadiusPx = 12f,
                        isDark = true
                    )
                )
                tvRight.visibility = View.GONE
                if (snap.isPlaying) {
                    eqFlipper.visibility = View.VISIBLE
                    if (!eqFlipper.isFlipping) eqFlipper.startFlipping()
                } else {
                    eqPaused.visibility = View.VISIBLE
                }
            }
            is PillTab.TempWidget -> {
                val bat = DeviceStatusReader.readPhoneBattery(context)
                val tempColor = WidgetColorPalette.temperatureColor(bat.tempCelsius, isDark = true)
                ivIcon.setImageResource(R.drawable.ic_w_temp)
                ivIcon.setColorFilter(tempColor)
                tvRight.text = String.format(Locale.US, "%.1f°", bat.tempCelsius)
                tvRight.setTextColor(tempColor)
            }
        }

        updatePillLayoutParams(context, geom)
    }

    private fun renderUnreadPillSlot(
        context: Context,
        groups: List<UnreadAppGroup>,
        animateSlideUp: Boolean
    ) {
        val view = pillView ?: return
        if (groups.isEmpty()) return
        val idx = unreadCarouselIndex.coerceIn(0, groups.lastIndex)
        unreadCarouselIndex = idx
        val group = groups[idx]
        selectedUnreadPkg = group.packageName

        val ivIcon = view.findViewById<ImageView>(R.id.islandPillIcon)
        val tvRight = view.findViewById<TextView>(R.id.islandPillRightText)

        val appBmp = loadRoundedAppIcon(context, group.packageName, 44)
        if (appBmp != null) {
            ivIcon.clearColorFilter()
            ivIcon.setImageBitmap(appBmp)
        } else {
            ivIcon.setImageResource(R.drawable.ic_notif_small)
            ivIcon.setColorFilter(WidgetColorPalette.SKY_DARK)
        }

        tvRight.visibility = View.VISIBLE
        tvRight.text = group.count.toString()
        tvRight.setTextColor(WidgetColorPalette.SKY_DARK)

        if (animateSlideUp) {
            val slidePx = dp(context, 12).toFloat()
            listOf<View>(ivIcon, tvRight).forEach { target ->
                target.animate().cancel()
                target.translationY = slidePx
                target.alpha = 0f
                target.animate()
                    .translationY(0f)
                    .alpha(1f)
                    .setDuration(240L)
                    .start()
            }
        }
    }

    // =========================================================================
    // Expanded Floating Card Window (Delivery <-> Unread Message Viewer <-> Music <-> Widget)
    // =========================================================================

    private fun canExpandCurrentPillTab(): Boolean {
        val hostCtx = resolveHost()?.first ?: return false
        val prefs = WidgetPrefs(hostCtx)
        return when (currentPillTab()) {
            is PillTab.Delivery, is PillTab.Unread, is PillTab.Music -> true
            is PillTab.Headset, is PillTab.TempWidget -> !shouldSuppressWidgetFromPill(hostCtx, prefs)
        }
    }

    private fun expandForCurrentPillTabLocked() {
        val hostCtx = resolveHost()?.first ?: return
        val prefs = WidgetPrefs(hostCtx)
        when (val pill = currentPillTab()) {
            is PillTab.Delivery -> {
                selectedExpandedTabId = pill.id
                expandLocked()
            }
            is PillTab.Unread -> {
                val idx = unreadCarouselIndex.coerceIn(0, pill.groups.lastIndex.coerceAtLeast(0))
                selectedUnreadPkg = pill.groups.getOrNull(idx)?.packageName
                selectedExpandedTabId = "unread"
                expandLocked()
            }
            is PillTab.Music -> {
                selectedExpandedTabId = "music"
                expandLocked()
            }
            is PillTab.Headset, is PillTab.TempWidget -> {
                // Suppress Widget popup on Lockscreen (Lockscreen Widget already shown) & Home Screen (Home Widget pinned);
                // Allow opening full interactive Widget immediately when inside Facebook, YouTube, TikTok, or any other app!
                if (shouldSuppressWidgetFromPill(hostCtx, prefs)) return
                selectedExpandedTabId = ExpandedTab.Widget.id
                expandLocked()
            }
        }
    }

    private fun expandLocked() {
        if (isExpanded || isCalibrating) return
        val hostPair = resolveHost() ?: return
        isExpanded = true
        mainHandler.removeCallbacks(unreadSlideTicker)
        removeLockscreenLocked()
        removePillLocked()
        attachExpandedLocked(hostPair.first, hostPair.second)
        renderExpandedContent()
        mainHandler.removeCallbacks(expandedTicker)
        mainHandler.postDelayed(expandedTicker, 1_000L)
    }

    private fun collapseLocked() {
        if (!isExpanded) return
        isExpanded = false
        mainHandler.removeCallbacks(expandedTicker)
        removeExpandedLocked()
        syncOverlayState()
    }

    private fun attachExpandedLocked(hostCtx: Context, isAcc: Boolean) {
        val wm = hostCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val themedCtx = ContextThemeWrapper(hostCtx, R.style.Theme_DocThongBao)
        val root = LayoutInflater.from(themedCtx).inflate(R.layout.view_island_expanded, null)

        val windowType = if (isAcc) {
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        }

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            windowType,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val scrim = root.findViewById<View>(R.id.islandExpandedScrim)
        val card = root.findViewById<IslandSwipeLayout>(R.id.islandExpandedCard)
        val sbProgress = root.findViewById<SeekBar>(R.id.sbIslandMediaProgress)
        val notifMsgBox = root.findViewById<View>(R.id.islandNotifMessageTap)

        val statusTop = resolveStatusBarHeightPx(hostCtx)
        (card.layoutParams as? android.widget.FrameLayout.LayoutParams)?.let { clp ->
            clp.topMargin = statusTop + dp(hostCtx, 6)
            card.layoutParams = clp
        }

        scrim.setOnClickListener { collapseLocked() }
        root.findViewById<View>(R.id.btnIslandCollapse).setOnClickListener { collapseLocked() }

        // Exclude SeekBar and Message Box from tab-switch swipe:
        // - Swiping horizontally on Message Box dismisses/hides that message (left OR right!)
        // - Swiping horizontally on top header / bar above Message Box switches between Thông báo <-> Widget!
        card.ignoredSwipeViews = listOf(sbProgress, notifMsgBox)
        card.onSwipeLeft = { cycleExpandedTab(1) }
        card.onSwipeRight = { cycleExpandedTab(-1) }
        card.onSwipeUp = { collapseLocked() }
        card.onBackRequested = { collapseLocked() }

        attachNotifMessageTouchHandler(hostCtx, notifMsgBox)

        root.findViewById<View>(R.id.islandMediaHeaderTap).setOnClickListener {
            MediaSessionBridge.openActivePlayerApp(hostCtx)
            collapseLocked()
        }
        root.findViewById<View>(R.id.btnIslandMediaOutput).setOnClickListener {
            launchActivityFromOverlay(hostCtx, Intent(hostCtx, AudioOutputPopupActivity::class.java))
            collapseLocked()
        }
        root.findViewById<View>(R.id.btnIslandMediaPrev).setOnClickListener {
            MediaSessionBridge.skipToPrevious(hostCtx)
            scheduleQuickExpandedSync()
        }
        root.findViewById<View>(R.id.btnIslandMediaRew10).setOnClickListener {
            MediaSessionBridge.seekBy(hostCtx, -10_000L)
            scheduleQuickExpandedSync()
        }
        root.findViewById<View>(R.id.btnIslandMediaPlayPause).setOnClickListener {
            MediaSessionBridge.togglePlayPause(hostCtx)
            scheduleQuickExpandedSync()
        }
        root.findViewById<View>(R.id.btnIslandMediaFwd10).setOnClickListener {
            MediaSessionBridge.seekBy(hostCtx, 10_000L)
            scheduleQuickExpandedSync()
        }
        root.findViewById<View>(R.id.btnIslandMediaNext).setOnClickListener {
            MediaSessionBridge.skipToNext(hostCtx)
            scheduleQuickExpandedSync()
        }

        sbProgress.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val dur = (currentExpandedTab() as? ExpandedTab.Music)?.snapshot?.durationMs ?: 0L
                    if (dur > 0L) {
                        val previewPos = (dur * progress) / 1000L
                        root.findViewById<TextView>(R.id.tvIslandMediaPos)?.text =
                            MediaTimeFormatter.formatDuration(previewPos)
                    }
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                isDraggingMediaSeek = true
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                isDraggingMediaSeek = false
                val dur = (currentExpandedTab() as? ExpandedTab.Music)?.snapshot?.durationMs ?: 0L
                val p = seekBar?.progress ?: 0
                if (dur > 0L) {
                    MediaSessionBridge.seekTo(hostCtx, (dur * p) / 1000L)
                    scheduleQuickExpandedSync()
                }
            }
        })

        wireEmbeddedWidgetClicks(hostCtx, root.findViewById(R.id.islandWidgetInclude))

        val added = runCatching {
            wm.addView(root, lp)
            true
        }.getOrDefault(false)

        if (added) {
            activeWindowManager = wm
            activeHostIsAccessibility = isAcc
            expandedView = root

            card.alpha = 0f
            card.scaleX = 0.92f
            card.scaleY = 0.85f
            card.pivotY = 0f
            card.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(190L)
                .start()
        }
    }

    private fun renderExpandedContent() {
        val root = expandedView ?: return
        val hostCtx = resolveHost()?.first ?: return
        val prefs = WidgetPrefs(hostCtx)
        val now = Calendar.getInstance()
        val theme = HomeInfoWidgetProvider.resolveTheme(hostCtx, prefs.themeStyle, now)

        val card = root.findViewById<View>(R.id.islandExpandedCard)
        card.setBackgroundResource(theme.expandedCardBgRes)
        root.findViewById<ImageView>(R.id.btnIslandCollapse)?.setColorFilter(theme.secondaryColor)

        root.findViewById<View>(R.id.islandDragHandle)?.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(hostCtx, 4).toFloat()
            setColor(if (theme.isDark) Color.parseColor("#4DFFFFFF") else Color.parseColor("#33111827"))
        }

        val activeTab = currentExpandedTab()
        if (activeTab == null) {
            collapseLocked()
            return
        }

        val headerRow = root.findViewById<View>(R.id.islandHeaderRow)
        val pageHost = root.findViewById<View>(R.id.islandPageHost)
        val suppressHeader = shouldSuppressWidgetFromPill(hostCtx, prefs)
        val showHeaderTabs = expandedTabs.size > 1 && !suppressHeader
        headerRow?.visibility = if (showHeaderTabs) View.VISIBLE else View.GONE
        (pageHost?.layoutParams as? LinearLayout.LayoutParams)?.let { hlp ->
            val topM = if (showHeaderTabs) dp(hostCtx, 8) else 0
            if (hlp.topMargin != topM) {
                hlp.topMargin = topM
                pageHost.layoutParams = hlp
            }
        }

        val tabBar = root.findViewById<LinearLayout>(R.id.islandTabBar)
        tabBar.removeAllViews()

        if (showHeaderTabs) {
            for (tab in expandedTabs) {
                val selected = tab.id == activeTab.id
                val chip = TextView(root.context).apply {
                    text = tab.label
                    textSize = 11.5f
                    setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
                    setTextColor(if (selected) theme.primaryColor else theme.secondaryColor)
                    setPadding(dp(hostCtx, 11), dp(hostCtx, 5), dp(hostCtx, 11), dp(hostCtx, 5))
                    if (selected) {
                        setBackgroundResource(theme.pillBgRes)
                    }
                    setOnClickListener {
                        if (selectedExpandedTabId != tab.id) {
                            selectedExpandedTabId = tab.id
                            renderExpandedContent()
                        }
                    }
                }
                val clp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = dp(hostCtx, 5)
                }
                tabBar.addView(chip, clp)
            }
        }

        val pageDelivery = root.findViewById<View>(R.id.islandPageDelivery)
        val pageNotif = root.findViewById<View>(R.id.islandPageNotif)
        val pageMusic = root.findViewById<View>(R.id.islandPageMusic)
        val pageWidget = root.findViewById<View>(R.id.islandPageWidget)

        pageDelivery.visibility = if (activeTab is ExpandedTab.Delivery) View.VISIBLE else View.GONE
        pageNotif.visibility = if (activeTab is ExpandedTab.Unread) View.VISIBLE else View.GONE
        pageMusic.visibility = if (activeTab is ExpandedTab.Music) View.VISIBLE else View.GONE
        pageWidget.visibility = if (activeTab is ExpandedTab.Widget) View.VISIBLE else View.GONE

        when (activeTab) {
            is ExpandedTab.Delivery -> bindDeliveryPage(hostCtx, root, activeTab.order, theme)
            is ExpandedTab.Unread -> bindUnreadNotifPage(hostCtx, root, activeTab.groups, theme)
            is ExpandedTab.Music -> bindMusicPage(hostCtx, root, activeTab.snapshot, theme)
            is ExpandedTab.Widget -> bindEmbeddedWidgetPage(hostCtx, root)
        }
    }

    private fun bindUnreadNotifPage(
        context: Context,
        root: View,
        groups: List<UnreadAppGroup>,
        theme: com.thaitrungtin.docthongbao.widget.ResolvedWidgetTheme
    ) {
        if (groups.isEmpty()) return
        val activeGroup = groups.firstOrNull { it.packageName == selectedUnreadPkg } ?: groups.first()
        selectedUnreadPkg = activeGroup.packageName
        activeUnreadGroup = activeGroup

        // App icon switcher strip when 2+ apps have unread messages
        val appsScroll = root.findViewById<View>(R.id.islandNotifAppsScroll)
        val appsRow = root.findViewById<LinearLayout>(R.id.islandNotifAppChips)
        appsRow.removeAllViews()
        if (groups.size > 1) {
            appsScroll.visibility = View.VISIBLE
            for (g in groups) {
                val isSel = g.packageName == activeGroup.packageName
                val item = LinearLayout(root.context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(context, 8), dp(context, 4), dp(context, 9), dp(context, 4))
                    if (isSel) setBackgroundResource(theme.pillBgRes)
                    setOnClickListener {
                        selectedUnreadPkg = g.packageName
                        renderExpandedContent()
                    }
                }
                val iconView = ImageView(root.context).apply {
                    val bmp = loadRoundedAppIcon(context, g.packageName, 44)
                    if (bmp != null) setImageBitmap(bmp) else setImageResource(R.drawable.ic_notif_small)
                }
                val countView = TextView(root.context).apply {
                    text = "${g.count}"
                    textSize = 11.5f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(if (isSel) theme.primaryColor else theme.secondaryColor)
                    setPadding(dp(context, 5), 0, 0, 0)
                }
                item.addView(iconView, LinearLayout.LayoutParams(dp(context, 18), dp(context, 18)))
                item.addView(countView)
                val ilp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(context, 6) }
                appsRow.addView(item, ilp)
            }
        } else {
            appsScroll.visibility = View.GONE
        }

        val msgBox = root.findViewById<View>(R.id.islandNotifMessageTap)
        if (!isDraggingNotifCard) {
            msgBox.translationX = 0f
            msgBox.alpha = 1f
        }
        msgBox.setBackgroundResource(theme.pillBgRes)

        val ivIcon = root.findViewById<ImageView>(R.id.ivNotifAppIcon)
        val appBmp = loadRoundedAppIcon(context, activeGroup.packageName, 72)
        if (appBmp != null) {
            ivIcon.clearColorFilter()
            ivIcon.setImageBitmap(appBmp)
        } else {
            ivIcon.setImageResource(R.drawable.ic_notif_small)
            ivIcon.setColorFilter(if (theme.isDark) WidgetColorPalette.SKY_DARK else WidgetColorPalette.SKY_LIGHT)
        }

        val accentColor = if (theme.isDark) WidgetColorPalette.SKY_DARK else WidgetColorPalette.SKY_LIGHT
        root.findViewById<TextView>(R.id.tvNotifAppName).apply {
            text = activeGroup.appName
            setTextColor(accentColor)
        }
        root.findViewById<TextView>(R.id.tvNotifCountBadge).apply {
            text = "· ${activeGroup.count} chưa đọc"
            setTextColor(theme.secondaryColor)
        }
        val ageSec = ((System.currentTimeMillis() - activeGroup.latestTimeMs) / 1000L).coerceAtLeast(0L)
        root.findViewById<TextView>(R.id.tvNotifTime).apply {
            text = when {
                ageSec < 60L -> "Vừa xong"
                ageSec < 3600L -> "${ageSec / 60} phút trước"
                else -> "${ageSec / 3600} giờ trước"
            }
            setTextColor(theme.secondaryColor)
        }
        root.findViewById<TextView>(R.id.tvNotifTitle).apply {
            text = activeGroup.latestTitle
            setTextColor(theme.primaryColor)
        }
        root.findViewById<TextView>(R.id.tvNotifBody).apply {
            text = activeGroup.latestBody.ifBlank { "Có thông báo mới từ ${activeGroup.appName}" }
            setTextColor(theme.secondaryColor)
        }

        val extraView = root.findViewById<TextView>(R.id.tvNotifExtra)
        val otherEntries = activeGroup.entries.drop(1).take(2)
        if (otherEntries.isNotEmpty()) {
            extraView.visibility = View.VISIBLE
            extraView.text = otherEntries.joinToString("\n") { e ->
                val snippet = e.body.ifBlank { e.title }
                "• ${e.title}: $snippet"
            }
            extraView.setTextColor(theme.secondaryColor)
        } else {
            extraView.visibility = View.GONE
        }

        root.findViewById<TextView>(R.id.btnNotifDismiss).apply {
            setTextColor(theme.secondaryColor)
            setOnClickListener {
                dismissUnreadGroupAndClearShade(activeGroup)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachNotifMessageTouchHandler(hostCtx: Context, msgBox: View) {
        val touchSlop = dp(hostCtx, 12).toFloat()
        val dismissThreshold = dp(hostCtx, 56).toFloat()
        val swipeUpThreshold = dp(hostCtx, 36).toFloat()
        var downX = 0f
        var downY = 0f
        var draggingHorizontal = false

        msgBox.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX
                    downY = ev.rawY
                    draggingHorizontal = false
                    isDraggingNotifCard = false
                    v.animate().cancel()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downX
                    val dy = ev.rawY - downY
                    if (!draggingHorizontal && abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.15f) {
                        draggingHorizontal = true
                        isDraggingNotifCard = true
                    }
                    if (draggingHorizontal) {
                        v.translationX = dx
                        val progress = (abs(dx) / (dismissThreshold * 1.8f)).coerceIn(0f, 1f)
                        v.alpha = 1f - progress * 0.75f
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val dx = ev.rawX - downX
                    val dy = ev.rawY - downY
                    if (draggingHorizontal) {
                        if (abs(dx) >= dismissThreshold) {
                            val group = activeUnreadGroup
                            val flyX = if (dx >= 0f) dp(hostCtx, 240).toFloat() else -dp(hostCtx, 240).toFloat()
                            v.animate()
                                .translationX(flyX)
                                .alpha(0f)
                                .setDuration(150L)
                                .withEndAction {
                                    isDraggingNotifCard = false
                                    v.translationX = 0f
                                    v.alpha = 1f
                                    if (group != null) {
                                        dismissUnreadGroupAndClearShade(group)
                                    }
                                }
                                .start()
                        } else {
                            isDraggingNotifCard = false
                            v.animate()
                                .translationX(0f)
                                .alpha(1f)
                                .setDuration(150L)
                                .start()
                        }
                    } else if (dy <= -swipeUpThreshold && abs(dy) > abs(dx) * 1.2f) {
                        collapseLocked()
                    } else if (abs(dx) <= touchSlop && abs(dy) <= touchSlop) {
                        // Clean tap on message box -> launch Messenger / Zalo / App IMMEDIATELY!
                        activeUnreadGroup?.let { group ->
                            openUnreadGroupMessage(hostCtx, group)
                        }
                    }
                    draggingHorizontal = false
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    isDraggingNotifCard = false
                    draggingHorizontal = false
                    v.animate().translationX(0f).alpha(1f).setDuration(120L).start()
                    true
                }
                else -> false
            }
        }
    }

    private fun dismissUnreadGroupAndClearShade(group: UnreadAppGroup) {
        val dismissedKeys = UnreadNotifStore.dismissApp(group.packageName)
        NotificationReaderService.cancelNotificationsByKeys(dismissedKeys)
        val remaining = UnreadNotifStore.groupedApps()
        if (remaining.isEmpty()) {
            collapseLocked()
        } else {
            selectedUnreadPkg = remaining.first().packageName
            renderExpandedContent()
        }
    }

    private fun openUnreadGroupMessage(context: Context, group: UnreadAppGroup) {
        val pi = group.latestContentIntent ?: group.entries.firstNotNullOfOrNull { it.contentIntent }
        val sent = if (pi != null) sendPendingIntentWithBalOptIn(context, pi) else false
        if (!sent) {
            val launch = runCatching {
                context.packageManager.getLaunchIntentForPackage(group.packageName)
            }.getOrNull()
            if (launch != null) {
                launchActivityFromOverlay(context, launch)
            }
        }
        collapseLocked()
    }

    private fun sendPendingIntentWithBalOptIn(context: Context, pendingIntent: PendingIntent): Boolean {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val opts = ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                    )
                pendingIntent.send(context, 0, null, null, null, null, opts.toBundle())
            } else {
                pendingIntent.send()
            }
            true
        }.getOrDefault(false)
    }

    private fun bindDeliveryPage(
        context: Context,
        root: View,
        order: TrackedOrder,
        theme: com.thaitrungtin.docthongbao.widget.ResolvedWidgetTheme
    ) {
        val ivIcon = root.findViewById<ImageView>(R.id.ivDeliveryAppIcon)
        val appBmp = loadRoundedAppIcon(context, order.packageName, 84)
        if (appBmp != null) {
            ivIcon.clearColorFilter()
            ivIcon.setImageBitmap(appBmp)
        } else {
            ivIcon.setImageResource(R.drawable.ic_island_delivery)
            ivIcon.setColorFilter(order.accentColor)
        }

        root.findViewById<TextView>(R.id.tvDeliveryAppName).apply {
            text = order.appName
            setTextColor(order.accentColor)
        }
        val tvPlate = root.findViewById<TextView>(R.id.tvDeliveryPlate)
        if (!order.licensePlate.isNullOrBlank()) {
            tvPlate.visibility = View.VISIBLE
            tvPlate.text = order.licensePlate
            tvPlate.setTextColor(theme.primaryColor)
            tvPlate.background = createPlatePillDrawable(context, order.accentColor, theme.isDark)
        } else {
            tvPlate.visibility = View.GONE
        }
        root.findViewById<TextView>(R.id.tvDeliveryBadge).apply {
            text = "· ${order.compactBadge}"
            setTextColor(theme.secondaryColor)
        }
        root.findViewById<TextView>(R.id.tvDeliveryTitle).apply {
            text = order.title
            setTextColor(theme.primaryColor)
        }
        root.findViewById<TextView>(R.id.tvDeliveryDetail).apply {
            text = order.detail
            setTextColor(theme.secondaryColor)
        }

        root.findViewById<ImageView>(R.id.ivDeliveryProgressBar).setImageBitmap(
            WidgetGraphicRenderer.renderProgressBarBitmap(
                percent = order.progressPercent,
                fillColor = order.accentColor,
                trackColor = theme.trackColor,
                widthPx = 420,
                heightPx = 14
            )
        )

        val stepLabels = order.orderKind.stepLabelsVi()
        val stepViews = listOf(
            root.findViewById<TextView>(R.id.tvStep0),
            root.findViewById<TextView>(R.id.tvStep1),
            root.findViewById<TextView>(R.id.tvStep2),
            root.findViewById<TextView>(R.id.tvStep3)
        )
        stepViews.forEachIndexed { idx, tv ->
            tv.text = stepLabels.getOrElse(idx) { tv.text }
            val reached = idx <= order.stage.stepIndex
            tv.setTextColor(if (reached) order.accentColor else theme.secondaryColor)
            tv.setTypeface(null, if (idx == order.stage.stepIndex) Typeface.BOLD else Typeface.NORMAL)
        }

        val ageSec = ((System.currentTimeMillis() - order.updatedAtMs) / 1000L).coerceAtLeast(0L)
        root.findViewById<TextView>(R.id.tvDeliveryTime).apply {
            text = when {
                order.isDemo -> "Đơn mẫu thử nghiệm"
                ageSec < 60L -> "Vừa cập nhật"
                else -> "Cập nhật ${ageSec / 60} phút trước"
            }
            setTextColor(theme.secondaryColor)
        }

        root.findViewById<TextView>(R.id.btnDeliveryDismiss).apply {
            setTextColor(theme.secondaryColor)
            setOnClickListener {
                DeliveryTrackerStore.dismissOrder(order.key)
            }
        }

        root.findViewById<TextView>(R.id.btnDeliveryOpenApp).apply {
            text = "Mở ${order.appName}"
            setBackgroundResource(theme.pillBgRes)
            setTextColor(theme.primaryColor)
            setOnClickListener {
                val pi = order.contentIntent
                val fired = if (pi != null) sendPendingIntentWithBalOptIn(context, pi) else false
                if (!fired) {
                    val launch = runCatching {
                        context.packageManager.getLaunchIntentForPackage(order.packageName)
                    }.getOrNull()
                    if (launch != null) {
                        launchActivityFromOverlay(context, launch)
                    } else if (order.isDemo) {
                        Toast.makeText(context, "Đây là thẻ mẫu thử nghiệm — đơn thật sẽ mở thẳng app!", Toast.LENGTH_SHORT).show()
                    }
                }
                collapseLocked()
            }
        }
    }

    private fun bindMusicPage(
        context: Context,
        root: View,
        snap: MediaPlaybackSnapshot,
        theme: com.thaitrungtin.docthongbao.widget.ResolvedWidgetTheme
    ) {
        root.findViewById<TextView>(R.id.tvIslandMediaTitle).apply {
            text = snap.title
            setTextColor(theme.primaryColor)
        }
        root.findViewById<TextView>(R.id.tvIslandMediaArtist).apply {
            text = snap.artist.ifBlank { "Đang phát trên máy" }
            setTextColor(theme.secondaryColor)
        }
        root.findViewById<ImageView>(R.id.ivIslandMediaArt).setImageBitmap(
            WidgetGraphicRenderer.renderRoundedArtworkBitmap(
                source = snap.artwork,
                sizePx = 128,
                cornerRadiusPx = 24f,
                isDark = theme.isDark
            )
        )

        val hsConnected = DeviceStatusReader.readHeadsetStatus(context).connected
        root.findViewById<View>(R.id.btnIslandMediaOutput).setBackgroundResource(theme.pillBgRes)
        root.findViewById<ImageView>(R.id.ivIslandMediaOutput).apply {
            setImageResource(if (hsConnected) R.drawable.ic_w_headset else R.drawable.ic_w_bt_off)
            setColorFilter(if (hsConnected) theme.primaryColor else theme.secondaryColor)
        }

        val btnPlayPause = root.findViewById<ImageView>(R.id.btnIslandMediaPlayPause)
        btnPlayPause.setImageResource(if (snap.isPlaying) R.drawable.ic_media_pause else R.drawable.ic_media_play)

        listOf(
            R.id.btnIslandMediaPrev,
            R.id.btnIslandMediaRew10,
            R.id.btnIslandMediaPlayPause,
            R.id.btnIslandMediaFwd10,
            R.id.btnIslandMediaNext
        ).forEach { id ->
            root.findViewById<ImageView>(id)?.setColorFilter(theme.primaryColor)
        }

        val tvPos = root.findViewById<TextView>(R.id.tvIslandMediaPos).apply { setTextColor(theme.secondaryColor) }
        val tvDur = root.findViewById<TextView>(R.id.tvIslandMediaDur).apply { setTextColor(theme.secondaryColor) }
        val sb = root.findViewById<SeekBar>(R.id.sbIslandMediaProgress).apply {
            progressTintList = ColorStateList.valueOf(theme.primaryColor)
            thumbTintList = ColorStateList.valueOf(theme.primaryColor)
            progressBackgroundTintList = ColorStateList.valueOf(theme.trackColor)
        }

        if (!isDraggingMediaSeek) {
            val dur = snap.durationMs
            val pos = snap.currentPositionMs()
            tvPos.text = MediaTimeFormatter.formatDuration(pos)
            if (dur > 0L) {
                tvDur.text = MediaTimeFormatter.formatDuration(dur)
                sb.isEnabled = true
                sb.progress = ((pos * 1000L) / dur).toInt().coerceIn(0, 1000)
            } else {
                tvDur.text = "--:--"
                sb.isEnabled = false
                sb.progress = 0
            }
        }
    }

    private fun bindEmbeddedWidgetPage(context: Context, root: View) {
        val widgetView = root.findViewById<View>(R.id.islandWidgetInclude) ?: return
        HomeInfoWidgetProvider.bindViewPreview(context, widgetView)
        widgetView.background = null
        widgetView.setPadding(0, dp(context, 2), 0, dp(context, 2))
    }

    private fun wireEmbeddedWidgetClicks(hostCtx: Context, widgetView: View?) {
        if (widgetView == null) return

        widgetView.findViewById<View>(R.id.wClockArea)?.setOnClickListener {
            launchActivityFromOverlay(hostCtx, HomeInfoWidgetProvider.resolveClockAppIntent(hostCtx))
            collapseLocked()
        }
        widgetView.findViewById<View>(R.id.wDateArea)?.setOnClickListener {
            launchActivityFromOverlay(hostCtx, HomeInfoWidgetProvider.resolveCalendarAppIntent(hostCtx))
            collapseLocked()
        }
        widgetView.findViewById<View>(R.id.wWeatherArea)?.setOnClickListener {
            Toast.makeText(hostCtx, "Đang làm mới thời tiết…", Toast.LENGTH_SHORT).show()
            HomeInfoWidgetProvider.refreshWeatherInBackground(hostCtx, forceNetwork = true) {
                mainHandler.post { if (isExpanded) renderExpandedContent() }
            }
        }
        widgetView.findViewById<View>(R.id.wCompassPill)?.setOnClickListener {
            val intent = HomeInfoWidgetProvider.resolveWeatherAppIntent(hostCtx)
            if (intent != null) {
                launchActivityFromOverlay(hostCtx, intent)
                collapseLocked()
            } else {
                HomeInfoWidgetProvider.refreshWeatherInBackground(hostCtx, forceNetwork = true) {
                    mainHandler.post { if (isExpanded) renderExpandedContent() }
                }
            }
        }
        widgetView.findViewById<View>(R.id.wMusicPill)?.setOnClickListener {
            val musicTab = expandedTabs.firstOrNull { it is ExpandedTab.Music }
            if (musicTab != null) {
                selectedExpandedTabId = musicTab.id
                renderExpandedContent()
            } else {
                launchActivityFromOverlay(hostCtx, Intent(hostCtx, MediaPopupActivity::class.java))
                collapseLocked()
            }
        }

        val openBat = View.OnClickListener {
            launchActivityFromOverlay(hostCtx, HomeInfoWidgetProvider.resolveBatterySettingsIntent(hostCtx))
            collapseLocked()
        }
        val openAudio = View.OnClickListener {
            launchActivityFromOverlay(hostCtx, Intent(hostCtx, AudioOutputPopupActivity::class.java))
            collapseLocked()
        }
        val openStorage = View.OnClickListener {
            launchActivityFromOverlay(hostCtx, HomeInfoWidgetProvider.resolveStorageCleanIntent(hostCtx))
            collapseLocked()
        }
        val boostRam = View.OnClickListener {
            bgExecutor.execute {
                val activeMusic = MediaSessionBridge.activeMediaPackage(hostCtx)
                val result = RamBoostHelper.boostNow(hostCtx, protectedPackages = setOfNotNull(activeMusic))
                val freed = RamBoostHelper.formatFreedMemory(result.freedBytes)
                val msg = if (freed.isNotEmpty()) {
                    "Đã tăng tốc · Giải phóng $freed RAM"
                } else {
                    String.format(Locale.US, "RAM đã tối ưu · Còn trống %.1f GB", result.availAfterGb)
                }
                mainHandler.post {
                    Toast.makeText(hostCtx, msg, Toast.LENGTH_SHORT).show()
                    HomeInfoWidgetProvider.updateNow(hostCtx)
                    if (isExpanded) renderExpandedContent()
                }
            }
        }

        listOf(R.id.wHybBatArea, R.id.wRingBatArea, R.id.wBatteryPill).forEach {
            widgetView.findViewById<View>(it)?.setOnClickListener(openBat)
        }
        listOf(R.id.wHybHsArea, R.id.wRingHsArea, R.id.wHeadsetPill).forEach {
            widgetView.findViewById<View>(it)?.setOnClickListener(openAudio)
        }
        listOf(R.id.wHybStoragePill, R.id.wRingStorageArea, R.id.wStoragePill).forEach {
            widgetView.findViewById<View>(it)?.setOnClickListener(openStorage)
        }
        listOf(R.id.wHybRamPill, R.id.wRingRamArea, R.id.wRamPill).forEach {
            widgetView.findViewById<View>(it)?.setOnClickListener(boostRam)
        }
    }

    private fun simpleSeekListener(onChanged: (Int) -> Unit): SeekBar.OnSeekBarChangeListener {
        return object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) onChanged(progress)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        }
    }

    private fun scheduleQuickExpandedSync() {
        mainHandler.postDelayed({
            if (isExpanded) renderExpandedContent()
        }, 220L)
    }

    private fun launchActivityFromOverlay(context: Context, intent: Intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        runCatching { context.startActivity(intent) }
    }

    private fun removePillLocked() {
        val view = pillView ?: return
        runCatching { activeWindowManager?.removeViewImmediate(view) }
        pillView = null
        pillLayoutParams = null
    }

    private fun removeExpandedLocked() {
        val view = expandedView ?: return
        runCatching { activeWindowManager?.removeViewImmediate(view) }
        expandedView = null
    }

    private fun removeLockMusicHitboxLocked() {
        val hit = lockMusicHitboxView ?: return
        runCatching { activeWindowManager?.removeViewImmediate(hit) }
        lockMusicHitboxView = null
        lockMusicHitboxParams = null
    }

    private fun removeLockscreenViewOnlyLocked() {
        val view = lockscreenView ?: return
        runCatching { activeWindowManager?.removeViewImmediate(view) }
        lockscreenView = null
        lockscreenParams = null
        lockscreenIsTouchable = false
    }

    private fun removeLockscreenLocked() {
        mainHandler.removeCallbacks(lockscreenTicker)
        removeLockMusicHitboxLocked()
        removeLockscreenViewOnlyLocked()
        isLockscreenMusicOpen = false
        isDraggingLockMusicSeek = false
    }

    private fun detachAllViewsLocked() {
        mainHandler.removeCallbacks(expandedTicker)
        mainHandler.removeCallbacks(unreadSlideTicker)
        removeLockscreenLocked()
        stopCalibrationLocked()
        isExpanded = false
        removeExpandedLocked()
        removePillLocked()
        activeWindowManager = null
    }

    private fun loadRoundedAppIcon(context: Context, pkg: String, sizePx: Int): Bitmap? {
        val cacheKey = "$pkg:$sizePx"
        appIconCache[cacheKey]?.let { return it }
        val drawable = runCatching { context.packageManager.getApplicationIcon(pkg) }.getOrNull() ?: return null
        val raw = drawableToBitmap(drawable, sizePx)
        val rounded = WidgetGraphicRenderer.renderRoundedArtworkBitmap(
            source = raw,
            sizePx = sizePx,
            cornerRadiusPx = sizePx * 0.28f,
            isDark = true
        )
        appIconCache[cacheKey] = rounded
        return rounded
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

    private fun resolveStatusBarHeightPx(context: Context): Int {
        val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (resId > 0) context.resources.getDimensionPixelSize(resId) else dp(context, 32)
    }

    private fun isDeviceInteractive(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return pm.isInteractive
    }

    private fun isKeyguardLocked(context: Context): Boolean {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return false
        return km.isKeyguardLocked
    }

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density + 0.5f).toInt()
}
