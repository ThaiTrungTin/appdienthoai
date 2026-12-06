package com.thaitrungtin.docthongbao.island

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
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
import com.thaitrungtin.docthongbao.core.DeliveryTrackerStore
import com.thaitrungtin.docthongbao.core.DeviceStatusReader
import com.thaitrungtin.docthongbao.core.IslandCycleState
import com.thaitrungtin.docthongbao.core.IslandPillGeometry
import com.thaitrungtin.docthongbao.core.MediaPlaybackSnapshot
import com.thaitrungtin.docthongbao.core.MediaSessionBridge
import com.thaitrungtin.docthongbao.core.MediaTimeFormatter
import com.thaitrungtin.docthongbao.core.RamBoostHelper
import com.thaitrungtin.docthongbao.core.TrackedOrder
import com.thaitrungtin.docthongbao.core.UnreadNotifStore
import com.thaitrungtin.docthongbao.data.WidgetPrefs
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

private sealed class IslandPage(val id: String, val tabLabel: String) {
    data class Delivery(val order: TrackedOrder) : IslandPage("del:${order.key}", order.appName)
    data class Music(val snapshot: MediaPlaybackSnapshot) : IslandPage("music", "Nhạc")
    data object Widget : IslandPage("widget", "Widget")
}

private data class AutoMeasureResult(
    val geometry: IslandPillGeometry,
    val fromSystemWindow: Boolean
)

/**
 * Central Dynamic Island ("Đảo thông minh") overlay controller.
 *
 * Dual-host rendering:
 *  1. Primary: AccessibilityService host -> TYPE_ACCESSIBILITY_OVERLAY (wraps pixel-accurately around
 *     the punch-hole camera inside the status bar on Android 14/15 HyperOS).
 *  2. Fallback: Service/App host with SYSTEM_ALERT_WINDOW -> TYPE_APPLICATION_OVERLAY.
 *
 * Features:
 *  - Interactive transparent-frame Calibrator ("Đo viên thuốc theo máy") + SystemUI/DisplayCutout auto-measure
 *    so our capsule aligns 1:1 with the phone's native HyperOS Music Island with zero double stacking.
 *  - Native HyperOS Music Island auto-yield: 1 swipe across camera flips Native Music <-> Widget/Delivery.
 *  - Widget pill displays authentic app icons of active unread notifications in the shade.
 */
@SuppressLint("StaticFieldLeak")
object IslandOverlayManager {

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

    // Live Calibration Overlay Views
    private var isCalibrating = false
    private var calibFrameView: View? = null
    private var calibFrameParams: WindowManager.LayoutParams? = null
    private var calibControlView: View? = null

    private var cachedCutoutGeometry: IslandPillGeometry? = null

    private var isExpanded = false
    private var isScreenInteractive = true
    private var isLandscape = false
    private var isDraggingMediaSeek = false

    private val cycleState = IslandCycleState()
    private var currentPages: List<IslandPage> = emptyList()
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
        mainHandler.post { if (!isCalibrating) syncOverlayState() }
    }

    private val expandedTicker: Runnable = object : Runnable {
        override fun run() {
            if (!isExpanded || expandedView == null) return
            renderExpandedContent()
            mainHandler.postDelayed(this, 1_000L)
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
                if (isCalibrating) stopCalibrationLocked()
                if (isExpanded) collapseLocked()
            }
            syncOverlayState()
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
                    cycleState.syncMusicTransition(
                        isMusicActive = false,
                        yieldNativeMusic = true,
                        hasActiveDelivery = false
                    )
                    cycleState.syncMusicTransition(
                        isMusicActive = true,
                        yieldNativeMusic = true,
                        hasActiveDelivery = false
                    )
                }
            }
            ensureListenersRegistered()
            syncOverlayState()
        }
    }

    fun refreshContent() {
        mainHandler.post {
            if (!isCalibrating && (pillView != null || expandedView != null)) {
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
     * Launches the interactive transparent-outline "Đo viên thuốc theo máy" overlay right on top
     * of the status bar so the user can align the glowing cyan frame pixel-for-pixel over their
     * phone's native HyperOS Music Island (with auto-measure support from SystemUI / DisplayCutout).
     */
    fun startCalibrationMode(context: Context, onSaved: (() -> Unit)? = null) {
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
            removePillLocked()
            isCalibrating = true
            attachCalibratorLocked(hostCtx, isAcc, onSaved)
        }
    }

    private fun attachCalibratorLocked(hostCtx: Context, isAcc: Boolean, onSaved: (() -> Unit)?) {
        val wm = hostCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val prefs = WidgetPrefs(hostCtx)

        val autoDetected = autoMeasureNativeOrCutout(hostCtx)
        var curY: Int
        var curW: Int
        var curH: Int
        if (prefs.islandHasMeasured) {
            curY = prefs.islandMeasuredYDp
            curW = prefs.islandMeasuredWDp
            curH = prefs.islandMeasuredHDp
        } else {
            curY = autoDetected.geometry.yDp
            curW = autoDetected.geometry.widthDp
            curH = autoDetected.geometry.heightDp
        }

        val windowType = if (isAcc) {
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        }

        // 1. Transparent glowing cyan outline capsule placed directly over the status bar / native Music Island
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

        // 2. Compact floating calibrator controls card positioned cleanly below the status bar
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

        val tvHint = controlView.findViewById<TextView>(R.id.tvCalibHint)
        val tvY = controlView.findViewById<TextView>(R.id.tvCalibY)
        val sbY = controlView.findViewById<SeekBar>(R.id.sbCalibY)
        val tvW = controlView.findViewById<TextView>(R.id.tvCalibW)
        val sbW = controlView.findViewById<SeekBar>(R.id.sbCalibW)
        val tvH = controlView.findViewById<TextView>(R.id.tvCalibH)
        val sbH = controlView.findViewById<SeekBar>(R.id.sbCalibH)

        val cyanTint = ColorStateList.valueOf(Color.parseColor("#38BDF8"))
        listOf(sbY, sbW, sbH).forEach { sb ->
            sb.progressTintList = cyanTint
            sb.thumbTintList = cyanTint
        }

        if (autoDetected.fromSystemWindow && !prefs.islandHasMeasured) {
            tvHint.text = "Đã tự nhận diện được viên thuốc gốc của máy! Kiểm tra khung viền xanh rồi bấm Lưu."
        }

        fun applyFramePreview() {
            curY = curY.coerceIn(0, 48)
            curW = curW.coerceIn(64, 220)
            curH = curH.coerceIn(20, 50)
            tvY.text = "$curY dp"
            tvW.text = "$curW dp"
            tvH.text = "$curH dp"
            if (sbY.progress != curY) sbY.progress = curY
            if (sbW.progress != curW - 64) sbW.progress = curW - 64
            if (sbH.progress != curH - 20) sbH.progress = curH - 20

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
            curW = 64 + p
            applyFramePreview()
        })
        sbH.setOnSeekBarChangeListener(simpleSeekListener { p ->
            curH = 20 + p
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
            curY = fresh.geometry.yDp
            curW = fresh.geometry.widthDp
            curH = fresh.geometry.heightDp
            applyFramePreview()
            val msg = if (fresh.fromSystemWindow) {
                "Đã tự bắt đúng khung viên thuốc gốc của máy!"
            } else {
                "Đã tự căn theo lỗ camera máy — bạn nhích nhẹ ± để ôm khít viên thuốc nhạc nhé"
            }
            Toast.makeText(hostCtx, msg, Toast.LENGTH_SHORT).show()
        }

        controlView.findViewById<View>(R.id.btnCalibCancel).setOnClickListener {
            stopCalibrationLocked()
            syncOverlayState()
        }

        controlView.findViewById<View>(R.id.btnCalibSave).setOnClickListener {
            prefs.saveMeasuredIsland(curY, curW, curH)
            stopCalibrationLocked()
            // If music is playing and yield is enabled, yield cleanly right after saving so user sees zero overlap!
            val musicActive = MediaSessionBridge.readSnapshot(hostCtx) != null
            val hasDelivery = prefs.islandShowDelivery && DeliveryTrackerStore.snapshot().isNotEmpty()
            if (prefs.islandYieldNativeMusic && musicActive && !hasDelivery) {
                cycleState.syncMusicTransition(false, true, false)
                cycleState.syncMusicTransition(true, true, false)
            } else {
                cycleState.forceVisible()
            }
            syncOverlayState()
            Toast.makeText(
                hostCtx,
                "Đã lưu kích thước chuẩn theo máy (${curW}×${curH} dp · Y ${curY} dp)",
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
        calibControlView = null
        calibFrameView = null
        calibFrameParams = null
    }

    /**
     * Attempts to auto-measure the phone's native Dynamic/HyperIsland bounds:
     *  1) Scans top-center SystemUI windows via AccessibilityService.windows (no screen text read).
     *  2) Falls back to the hardware DisplayCutout punch-hole camera rect so vertical alignment
     *     is ALWAYS centered on the real selfie camera instead of sticking to Y=0!
     */
    private fun autoMeasureNativeOrCutout(context: Context): AutoMeasureResult {
        val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
        val screenWidthPx = context.resources.displayMetrics.widthPixels
        val statusBarH = resolveStatusBarHeightPx(context)

        // 1. Check if ROM exposes the native HyperIsland pill as a narrow top-center system window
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

        // 2. Hardware DisplayCutout camera punch-hole fallback (Android 11+)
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

    private fun resolveDeviceBaselineGeometry(context: Context, prefs: WidgetPrefs): IslandPillGeometry {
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

        if (!prefs.islandEnabled || !isScreenInteractive || isLandscape) {
            detachAllViewsLocked()
            return
        }

        val mediaSnap = MediaSessionBridge.readSnapshot(hostCtx)
        val isMusicActive = mediaSnap != null
        val pages = buildPages(prefs, mediaSnap)
        currentPages = pages

        val hasActiveDelivery = pages.any { it is IslandPage.Delivery }
        cycleState.syncMusicTransition(
            isMusicActive = isMusicActive,
            yieldNativeMusic = prefs.islandYieldNativeMusic,
            hasActiveDelivery = hasActiveDelivery
        )

        val hasLiveActivity = pages.any { it !is IslandPage.Widget } ||
            UnreadNotifStore.distinctPackages(1).isNotEmpty() ||
            isMusicActive
        if (!hasLiveActivity && !prefs.islandAlwaysShowIdle) {
            detachAllViewsLocked()
            return
        }

        cycleState.ensureValidSelection(pages.map { it.id })

        if (activeHostIsAccessibility != isAcc && (pillView != null || expandedView != null)) {
            detachAllViewsLocked()
        }

        if (isExpanded) {
            if (expandedView == null) {
                attachExpandedLocked(hostCtx, isAcc)
            }
            renderExpandedContent()
        } else {
            if (pillView == null) {
                attachPillLocked(hostCtx, isAcc)
            }
            renderPillContent(hostCtx, prefs, isMusicActive)
        }
    }

    private fun buildPages(prefs: WidgetPrefs, mediaSnap: MediaPlaybackSnapshot?): List<IslandPage> {
        val pages = ArrayList<IslandPage>(4)
        if (prefs.islandShowDelivery) {
            for (o in DeliveryTrackerStore.snapshot()) {
                pages.add(IslandPage.Delivery(o))
            }
        }
        if (!prefs.islandYieldNativeMusic && mediaSnap != null) {
            pages.add(IslandPage.Music(mediaSnap))
        }
        pages.add(IslandPage.Widget)
        return pages
    }

    private fun currentPage(): IslandPage =
        currentPages.firstOrNull { it.id == cycleState.selectedPageId }
            ?: currentPages.firstOrNull()
            ?: IslandPage.Widget

    private fun cyclePillPage(delta: Int) {
        val hostCtx = resolveHost()?.first ?: return
        val prefs = WidgetPrefs(hostCtx)
        if (currentPages.isEmpty()) return

        val isMusicActive = MediaSessionBridge.readSnapshot(hostCtx) != null
        val revealed = cycleState.swipePill(
            pageIds = currentPages.map { it.id },
            delta = delta,
            isMusicActive = isMusicActive,
            yieldNativeMusic = prefs.islandYieldNativeMusic
        )
        renderPillContent(hostCtx, prefs, isMusicActive)
        if (revealed) {
            animatePillReveal()
        } else if (!cycleState.isHidden) {
            animatePillNudge(delta)
        }
    }

    private fun cycleExpandedPage(delta: Int) {
        if (currentPages.size <= 1) return
        val curIdx = currentPages.indexOfFirst { it.id == cycleState.selectedPageId }.coerceAtLeast(0)
        val nextIdx = (curIdx + delta + currentPages.size) % currentPages.size
        cycleState.selectPage(currentPages[nextIdx].id)
        animateExpandedPageSwitch(delta)
        renderExpandedContent()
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
    // Compact Pill Window (Exact Measured Geometry + Unread App Icons + Swipe-to-Hide)
    // =========================================================================

    @SuppressLint("ClickableViewAccessibility")
    private fun attachPillLocked(hostCtx: Context, isAcc: Boolean) {
        val wm = hostCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val themedCtx = ContextThemeWrapper(hostCtx, R.style.Theme_DocThongBao)
        val view = LayoutInflater.from(themedCtx).inflate(R.layout.view_island_pill, null)
        val prefs = WidgetPrefs(hostCtx)
        val baseline = resolveDeviceBaselineGeometry(hostCtx, prefs)

        val windowType = if (isAcc) {
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        }

        val lp = WindowManager.LayoutParams(
            dp(hostCtx, baseline.widthDp),
            dp(hostCtx, baseline.heightDp),
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(hostCtx, baseline.yDp)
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
                            cyclePillPage(if (dx < 0) 1 else -1)
                        } else if (dy >= swipeThreshold && dy > abs(dx) * 1.15f) {
                            handled = true
                            cycleState.forceVisible()
                            expandLocked()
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
                                expandLocked()
                            }
                        } else if (abs(dx) > abs(dy)) {
                            cyclePillPage(if (dx < 0) 1 else -1)
                        } else if (dy > 0) {
                            cycleState.forceVisible()
                            expandLocked()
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
        val baseline = resolveDeviceBaselineGeometry(context, prefs)
        val leftGroup = view.findViewById<View>(R.id.islandPillLeft)
        val rightGroup = view.findViewById<View>(R.id.islandPillRight)
        val spacer = view.findViewById<View>(R.id.islandCameraSpacer)

        val ivIcon = view.findViewById<ImageView>(R.id.islandPillIcon)
        val ivNotifL0 = view.findViewById<ImageView>(R.id.islandNotifL0)
        val ivNotifL1 = view.findViewById<ImageView>(R.id.islandNotifL1)

        val eqFlipper = view.findViewById<ViewFlipper>(R.id.islandPillEqFlipper)
        val eqPaused = view.findViewById<ImageView>(R.id.islandPillEqPaused)
        val tvRight = view.findViewById<TextView>(R.id.islandPillRightText)
        val ivNotifR0 = view.findViewById<ImageView>(R.id.islandNotifR0)
        val ivNotifR1 = view.findViewById<ImageView>(R.id.islandNotifR1)
        val tvNotifMore = view.findViewById<TextView>(R.id.islandNotifMore)

        if (cycleState.isHidden) {
            val geom = IslandCycleState.computePillGeometry(
                isHidden = true,
                contentWidthDp = 44,
                measuredYDp = baseline.yDp,
                measuredWDp = baseline.widthDp,
                measuredHDp = baseline.heightDp,
                isMusicActive = isMusicActive
            )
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

        ivIcon.visibility = View.GONE
        ivNotifL0.visibility = View.GONE
        ivNotifL1.visibility = View.GONE
        eqFlipper.visibility = View.GONE
        eqPaused.visibility = View.GONE
        tvRight.visibility = View.GONE
        ivNotifR0.visibility = View.GONE
        ivNotifR1.visibility = View.GONE
        tvNotifMore.visibility = View.GONE

        val contentWidthDp: Int

        when (val page = currentPage()) {
            is IslandPage.Delivery -> {
                val order = page.order
                ivIcon.visibility = View.VISIBLE
                val appBmp = loadRoundedAppIcon(context, order.packageName, 44)
                if (appBmp != null) {
                    ivIcon.clearColorFilter()
                    ivIcon.setImageBitmap(appBmp)
                } else {
                    ivIcon.setImageResource(R.drawable.ic_island_delivery)
                    ivIcon.setColorFilter(order.accentColor)
                }
                tvRight.visibility = View.VISIBLE
                tvRight.text = order.compactBadge
                tvRight.setTextColor(order.accentColor)
                contentWidthDp = 112
            }
            is IslandPage.Music -> {
                val snap = page.snapshot
                ivIcon.visibility = View.VISIBLE
                ivIcon.clearColorFilter()
                ivIcon.setImageBitmap(
                    WidgetGraphicRenderer.renderRoundedArtworkBitmap(
                        source = snap.artwork,
                        sizePx = 44,
                        cornerRadiusPx = 12f,
                        isDark = true
                    )
                )
                if (snap.isPlaying) {
                    eqFlipper.visibility = View.VISIBLE
                    if (!eqFlipper.isFlipping) eqFlipper.startFlipping()
                } else {
                    eqPaused.visibility = View.VISIBLE
                }
                contentWidthDp = 104
            }
            is IslandPage.Widget -> {
                val unreadPkgs = UnreadNotifStore.distinctPackages(maxCount = 8)
                val iconCount = unreadPkgs.size

                fun bindNotifIcon(target: ImageView, pkg: String?) {
                    if (pkg == null) {
                        target.visibility = View.GONE
                        return
                    }
                    val bmp = loadRoundedAppIcon(context, pkg, 42)
                    if (bmp != null) {
                        target.clearColorFilter()
                        target.setImageBitmap(bmp)
                        target.visibility = View.VISIBLE
                    } else {
                        target.visibility = View.GONE
                    }
                }

                when (iconCount) {
                    0 -> contentWidthDp = 54
                    1 -> {
                        bindNotifIcon(ivNotifL0, unreadPkgs[0])
                        contentWidthDp = 74
                    }
                    2 -> {
                        bindNotifIcon(ivNotifL0, unreadPkgs[0])
                        bindNotifIcon(ivNotifR0, unreadPkgs[1])
                        contentWidthDp = 82
                    }
                    3 -> {
                        bindNotifIcon(ivNotifL0, unreadPkgs[0])
                        bindNotifIcon(ivNotifL1, unreadPkgs[1])
                        bindNotifIcon(ivNotifR0, unreadPkgs[2])
                        contentWidthDp = 100
                    }
                    4 -> {
                        bindNotifIcon(ivNotifL0, unreadPkgs[0])
                        bindNotifIcon(ivNotifL1, unreadPkgs[1])
                        bindNotifIcon(ivNotifR0, unreadPkgs[2])
                        bindNotifIcon(ivNotifR1, unreadPkgs[3])
                        contentWidthDp = 112
                    }
                    else -> {
                        bindNotifIcon(ivNotifL0, unreadPkgs[0])
                        bindNotifIcon(ivNotifL1, unreadPkgs[1])
                        bindNotifIcon(ivNotifR0, unreadPkgs[2])
                        tvNotifMore.text = "+${iconCount - 3}"
                        tvNotifMore.visibility = View.VISIBLE
                        contentWidthDp = 114
                    }
                }
            }
        }

        val geom = IslandCycleState.computePillGeometry(
            isHidden = false,
            contentWidthDp = contentWidthDp,
            measuredYDp = baseline.yDp,
            measuredWDp = baseline.widthDp,
            measuredHDp = baseline.heightDp,
            isMusicActive = isMusicActive
        )
        updatePillLayoutParams(context, geom)
    }

    // =========================================================================
    // Expanded Floating Card Window (Swipeable Delivery <-> Music <-> Full Widget)
    // =========================================================================

    private fun expandLocked() {
        if (isExpanded || isCalibrating) return
        val hostPair = resolveHost() ?: return
        isExpanded = true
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

        val statusTop = resolveStatusBarHeightPx(hostCtx)
        (card.layoutParams as? android.widget.FrameLayout.LayoutParams)?.let { clp ->
            clp.topMargin = statusTop + dp(hostCtx, 6)
            card.layoutParams = clp
        }

        scrim.setOnClickListener { collapseLocked() }
        root.findViewById<View>(R.id.btnIslandCollapse).setOnClickListener { collapseLocked() }

        card.ignoredSwipeView = sbProgress
        card.onSwipeLeft = { cycleExpandedPage(1) }
        card.onSwipeRight = { cycleExpandedPage(-1) }
        card.onSwipeUp = { collapseLocked() }
        card.onBackRequested = { collapseLocked() }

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
                    val dur = (currentPage() as? IslandPage.Music)?.snapshot?.durationMs ?: 0L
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
                val dur = (currentPage() as? IslandPage.Music)?.snapshot?.durationMs ?: 0L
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
        card.setBackgroundResource(theme.rootBgRes)
        root.findViewById<ImageView>(R.id.btnIslandCollapse)?.setColorFilter(theme.secondaryColor)

        root.findViewById<View>(R.id.islandDragHandle)?.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(hostCtx, 4).toFloat()
            setColor(if (theme.isDark) Color.parseColor("#4DFFFFFF") else Color.parseColor("#33111827"))
        }

        val tabBar = root.findViewById<LinearLayout>(R.id.islandTabBar)
        tabBar.removeAllViews()
        val activePage = currentPage()

        for (page in currentPages) {
            val selected = page.id == activePage.id
            val chip = TextView(root.context).apply {
                text = page.tabLabel
                textSize = 11.5f
                setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (selected) theme.primaryColor else theme.secondaryColor)
                setPadding(dp(hostCtx, 11), dp(hostCtx, 5), dp(hostCtx, 11), dp(hostCtx, 5))
                if (selected) {
                    setBackgroundResource(theme.pillBgRes)
                }
                setOnClickListener {
                    if (cycleState.selectedPageId != page.id) {
                        cycleState.selectPage(page.id)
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

        val pageDelivery = root.findViewById<View>(R.id.islandPageDelivery)
        val pageMusic = root.findViewById<View>(R.id.islandPageMusic)
        val pageWidget = root.findViewById<View>(R.id.islandPageWidget)

        pageDelivery.visibility = if (activePage is IslandPage.Delivery) View.VISIBLE else View.GONE
        pageMusic.visibility = if (activePage is IslandPage.Music) View.VISIBLE else View.GONE
        pageWidget.visibility = if (activePage is IslandPage.Widget) View.VISIBLE else View.GONE

        when (activePage) {
            is IslandPage.Delivery -> bindDeliveryPage(hostCtx, root, activePage.order, theme)
            is IslandPage.Music -> bindMusicPage(hostCtx, root, activePage.snapshot, theme)
            is IslandPage.Widget -> bindEmbeddedWidgetPage(hostCtx, root)
        }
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
        root.findViewById<TextView>(R.id.tvDeliveryBadge).apply {
            val platePart = order.licensePlate?.let { " · $it" }.orEmpty()
            text = "· ${order.compactBadge}$platePart"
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

        val stepViews = listOf(
            root.findViewById<TextView>(R.id.tvStep0),
            root.findViewById<TextView>(R.id.tvStep1),
            root.findViewById<TextView>(R.id.tvStep2),
            root.findViewById<TextView>(R.id.tvStep3)
        )
        stepViews.forEachIndexed { idx, tv ->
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
                val fired = runCatching {
                    order.contentIntent?.send()
                    order.contentIntent != null
                }.getOrDefault(false)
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
            val musicPage = currentPages.firstOrNull { it is IslandPage.Music }
            if (musicPage != null) {
                cycleState.selectPage(musicPage.id)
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
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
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

    private fun detachAllViewsLocked() {
        mainHandler.removeCallbacks(expandedTicker)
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

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density + 0.5f).toInt()
}
