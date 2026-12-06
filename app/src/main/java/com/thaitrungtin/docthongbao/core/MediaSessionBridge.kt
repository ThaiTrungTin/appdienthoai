package com.thaitrungtin.docthongbao.core

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.thaitrungtin.docthongbao.service.NotificationReaderService
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

object MediaTimeFormatter {

    fun formatDuration(ms: Long): String {
        val totalSeconds = (ms.coerceAtLeast(0L) / 1000L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }
}

data class MediaPlaybackSnapshot(
    val packageName: String,
    val title: String,
    val artist: String,
    val artwork: Bitmap?,
    val isPlaying: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val playbackSpeed: Float,
    val lastUpdateElapsedMs: Long
) {
    fun currentPositionMs(nowElapsedMs: Long = SystemClock.elapsedRealtime()): Long {
        val base = positionMs.coerceAtLeast(0L)
        if (!isPlaying) return if (durationMs > 0L) base.coerceAtMost(durationMs) else base
        val elapsed = (nowElapsedMs - lastUpdateElapsedMs).coerceAtLeast(0L)
        val speed = if (playbackSpeed > 0f) playbackSpeed else 1f
        val estimated = base + (elapsed * speed).toLong()
        return if (durationMs > 0L) estimated.coerceIn(0L, durationMs) else estimated
    }
}

/**
 * Bridges Android's official MediaSessionManager (authorized via NotificationReaderService)
 * to both the Home Screen Widget and the floating MediaPopupActivity.
 *
 * Keeps music mode active as long as the music app's MediaSession remains alive (Playing OR Paused),
 * and restores the Wind Compass immediately when the user closes/kills the music app.
 */
object MediaSessionBridge {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    @Volatile
    private var observing = false

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var activeController: MediaController? = null

    private var activeCallback: MediaController.Callback? = null
    private var sessionsListener: MediaSessionManager.OnActiveSessionsChangedListener? = null

    @Volatile
    private var cachedSnapshot: MediaPlaybackSnapshot? = null

    fun addListener(listener: () -> Unit) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    fun startObserving(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        if (observing) {
            refreshFromSystem(ctx)
            return
        }
        if (!NotificationReaderService.hasNotificationAccess(ctx)) return

        val mgr = ctx.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
        val component = ComponentName(ctx, NotificationReaderService::class.java)
        val listener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            updateControllers(controllers.orEmpty())
        }
        val registered = runCatching {
            mgr.addOnActiveSessionsChangedListener(listener, component, mainHandler)
            sessionsListener = listener
            observing = true
            true
        }.getOrDefault(false)

        if (registered) {
            refreshFromSystem(ctx)
        }
    }

    fun stopObserving(context: Context) {
        val ctx = context.applicationContext
        val mgr = ctx.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
        sessionsListener?.let { l ->
            runCatching { mgr?.removeOnActiveSessionsChangedListener(l) }
        }
        sessionsListener = null
        detachActiveController()
        cachedSnapshot = null
        observing = false
    }

    fun readSnapshot(context: Context): MediaPlaybackSnapshot? {
        val ctx = context.applicationContext
        if (!NotificationReaderService.hasNotificationAccess(ctx)) {
            cachedSnapshot = null
            return null
        }
        refreshFromSystem(ctx, notifyListeners = false)
        return cachedSnapshot
    }

    fun activeMediaPackage(context: Context): String? = readSnapshot(context)?.packageName

    fun togglePlayPause(context: Context) {
        val ctrl = resolveLiveController(context) ?: return
        val state = ctrl.playbackState?.state
        if (state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING) {
            runCatching { ctrl.transportControls.pause() }
        } else {
            runCatching { ctrl.transportControls.play() }
        }
    }

    fun skipToNext(context: Context) {
        val ctrl = resolveLiveController(context) ?: return
        runCatching { ctrl.transportControls.skipToNext() }
    }

    fun skipToPrevious(context: Context) {
        val ctrl = resolveLiveController(context) ?: return
        runCatching { ctrl.transportControls.skipToPrevious() }
    }

    fun seekBy(context: Context, deltaMs: Long) {
        val ctrl = resolveLiveController(context) ?: return
        val snap = buildSnapshot(ctrl) ?: return
        val current = snap.currentPositionMs()
        val target = if (snap.durationMs > 0L) {
            (current + deltaMs).coerceIn(0L, snap.durationMs)
        } else {
            (current + deltaMs).coerceAtLeast(0L)
        }
        runCatching { ctrl.transportControls.seekTo(target) }
    }

    fun seekTo(context: Context, positionMs: Long) {
        val ctrl = resolveLiveController(context) ?: return
        runCatching { ctrl.transportControls.seekTo(positionMs.coerceAtLeast(0L)) }
    }

    fun openActivePlayerApp(context: Context) {
        val ctrl = resolveLiveController(context)
        if (ctrl != null) {
            val sent = runCatching {
                ctrl.sessionActivity?.send()
                ctrl.sessionActivity != null
            }.getOrDefault(false)
            if (sent) return
            val pkg = ctrl.packageName
            if (!pkg.isNullOrBlank()) {
                val launch = runCatching { context.packageManager.getLaunchIntentForPackage(pkg) }.getOrNull()
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(launch) }
                }
            }
        }
    }

    private fun resolveLiveController(context: Context): MediaController? {
        activeController?.let { return it }
        refreshFromSystem(context.applicationContext, notifyListeners = false)
        return activeController
    }

    private fun refreshFromSystem(ctx: Context, notifyListeners: Boolean = true) {
        val mgr = ctx.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
        val component = ComponentName(ctx, NotificationReaderService::class.java)
        val controllers = runCatching { mgr.getActiveSessions(component) }.getOrNull().orEmpty()
        updateControllers(controllers, notifyListeners)
    }

    private fun updateControllers(
        controllers: List<MediaController>,
        notifyListeners: Boolean = true
    ) {
        val chosen = pickBestController(controllers)
        val currentCtrl = activeController
        if (chosen?.sessionToken != currentCtrl?.sessionToken) {
            detachActiveController()
            if (chosen != null) {
                val cb = object : MediaController.Callback() {
                    override fun onPlaybackStateChanged(state: PlaybackState?) {
                        rebuildAndNotify(chosen)
                    }

                    override fun onMetadataChanged(metadata: MediaMetadata?) {
                        rebuildAndNotify(chosen)
                    }

                    override fun onSessionDestroyed() {
                        appContext?.let { refreshFromSystem(it, notifyListeners = true) }
                    }
                }
                activeController = chosen
                activeCallback = cb
                runCatching { chosen.registerCallback(cb, mainHandler) }
            }
        }

        val newSnap = chosen?.let { buildSnapshot(it) }
        val changed = hasMeaningfulChange(cachedSnapshot, newSnap)
        cachedSnapshot = newSnap
        if (notifyListeners && changed) {
            dispatchListeners()
        }
    }

    private fun rebuildAndNotify(controller: MediaController) {
        val newSnap = buildSnapshot(controller)
        cachedSnapshot = newSnap
        dispatchListeners()
    }

    private fun detachActiveController() {
        val ctrl = activeController
        val cb = activeCallback
        if (ctrl != null && cb != null) {
            runCatching { ctrl.unregisterCallback(cb) }
        }
        activeController = null
        activeCallback = null
    }

    private fun pickBestController(controllers: List<MediaController>): MediaController? {
        if (controllers.isEmpty()) return null

        // 1. Prefer any actively playing or buffering session
        controllers.firstOrNull { c ->
            val st = c.playbackState?.state
            st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING
        }?.let { return it }

        // 2. Otherwise keep paused/active session with media metadata alive until the user kills the music app
        return controllers.firstOrNull { c ->
            val st = c.playbackState?.state
            val hasTitle = !extractTitle(c.metadata).isNullOrBlank()
            val aliveState = st == PlaybackState.STATE_PAUSED ||
                st == PlaybackState.STATE_FAST_FORWARDING ||
                st == PlaybackState.STATE_REWINDING ||
                st == PlaybackState.STATE_CONNECTING ||
                st == PlaybackState.STATE_SKIPPING_TO_NEXT ||
                st == PlaybackState.STATE_SKIPPING_TO_PREVIOUS
            aliveState || (hasTitle && st != PlaybackState.STATE_NONE && st != PlaybackState.STATE_STOPPED)
        }
    }

    private fun buildSnapshot(controller: MediaController): MediaPlaybackSnapshot? {
        val state = controller.playbackState
        val stCode = state?.state ?: PlaybackState.STATE_NONE
        val meta = controller.metadata
        val title = extractTitle(meta).orEmpty()
        val artist = extractArtist(meta).orEmpty()

        val isPlaying = stCode == PlaybackState.STATE_PLAYING || stCode == PlaybackState.STATE_BUFFERING
        if (!isPlaying && title.isBlank() && stCode != PlaybackState.STATE_PAUSED) {
            return null
        }

        val art = extractArtwork(meta) ?: cachedSnapshot
            ?.takeIf { it.packageName == controller.packageName && it.title == title }
            ?.artwork

        val duration = (meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L).coerceAtLeast(0L)
        val pos = (state?.position ?: 0L).coerceAtLeast(0L)
        val speed = state?.playbackSpeed ?: if (isPlaying) 1f else 0f
        val updatedElapsed = state?.lastPositionUpdateTime?.takeIf { it > 0L }
            ?: SystemClock.elapsedRealtime()

        return MediaPlaybackSnapshot(
            packageName = controller.packageName.orEmpty(),
            title = title.ifBlank { "Đang phát nhạc" },
            artist = artist,
            artwork = art,
            isPlaying = isPlaying,
            positionMs = pos,
            durationMs = duration,
            playbackSpeed = speed,
            lastUpdateElapsedMs = updatedElapsed
        )
    }

    private fun extractTitle(meta: MediaMetadata?): String? {
        if (meta == null) return null
        return meta.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim()?.takeIf { it.isNotEmpty() }
            ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun extractArtist(meta: MediaMetadata?): String? {
        if (meta == null) return null
        return meta.getString(MediaMetadata.METADATA_KEY_ARTIST)?.trim()?.takeIf { it.isNotEmpty() }
            ?: meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)?.trim()?.takeIf { it.isNotEmpty() }
            ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)?.trim()?.takeIf { it.isNotEmpty() }
            ?: meta.getString(MediaMetadata.METADATA_KEY_ALBUM)?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun extractArtwork(meta: MediaMetadata?): Bitmap? {
        if (meta == null) return null
        return meta.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: meta.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: meta.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
    }

    private fun hasMeaningfulChange(old: MediaPlaybackSnapshot?, cur: MediaPlaybackSnapshot?): Boolean {
        if (old == null && cur == null) return false
        if (old == null || cur == null) return true
        return old.packageName != cur.packageName ||
            old.title != cur.title ||
            old.artist != cur.artist ||
            old.isPlaying != cur.isPlaying ||
            (old.artwork == null) != (cur.artwork == null)
    }

    private fun dispatchListeners() {
        for (l in listeners) {
            runCatching { l() }
        }
    }
}
