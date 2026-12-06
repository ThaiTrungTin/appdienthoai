package com.thaitrungtin.docthongbao.island

import android.content.Context
import android.graphics.Rect
import android.util.AttributeSet
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.abs

/**
 * Lightweight gesture-aware container for the expanded Dynamic Island card.
 * Supports horizontal swipe left/right to switch pages (Delivery <-> Music <-> Widget),
 * upward swipe to collapse, Back-key collapse, and excludes interactive SeekBars from swipe capture.
 */
class IslandSwipeLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    var onSwipeLeft: (() -> Unit)? = null
    var onSwipeRight: (() -> Unit)? = null
    var onSwipeUp: (() -> Unit)? = null
    var onBackRequested: (() -> Unit)? = null
    var ignoredSwipeView: View? = null

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val swipeTriggerPx = (36f * resources.displayMetrics.density)
    private var downX = 0f
    private var downY = 0f
    private var ignoringGesture = false
    private var gestureHandled = false
    private val tmpRect = Rect()

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
            onBackRequested?.invoke()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.rawX
                downY = ev.rawY
                gestureHandled = false
                ignoringGesture = isInsideIgnoredView(ev.rawX, ev.rawY)
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                if (ignoringGesture) return false
                val dx = ev.rawX - downX
                val dy = ev.rawY - downY
                val absDx = abs(dx)
                val absDy = abs(dy)
                if (absDx > touchSlop * 1.4f && absDx > absDy * 1.25f) {
                    return true
                }
                if (dy < -touchSlop * 1.8f && absDy > absDx * 1.35f) {
                    return true
                }
            }
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (ignoringGesture) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                gestureHandled = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!gestureHandled) {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (abs(dx) >= swipeTriggerPx && abs(dx) > abs(dy) * 1.2f) {
                        gestureHandled = true
                        if (dx < 0) onSwipeLeft?.invoke() else onSwipeRight?.invoke()
                        return true
                    }
                    if (dy <= -swipeTriggerPx && abs(dy) > abs(dx) * 1.2f) {
                        gestureHandled = true
                        onSwipeUp?.invoke()
                        return true
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!gestureHandled) {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (abs(dx) >= swipeTriggerPx * 0.7f && abs(dx) > abs(dy) * 1.2f) {
                        if (dx < 0) onSwipeLeft?.invoke() else onSwipeRight?.invoke()
                    } else if (dy <= -swipeTriggerPx * 0.7f && abs(dy) > abs(dx) * 1.2f) {
                        onSwipeUp?.invoke()
                    }
                }
                gestureHandled = false
            }
        }
        return true
    }

    private fun isInsideIgnoredView(rawX: Float, rawY: Float): Boolean {
        val target = ignoredSwipeView ?: return false
        if (!target.isShown) return false
        target.getGlobalVisibleRect(tmpRect)
        // Expand vertical tolerance slightly for comfortable thumb scrubbing
        tmpRect.inset(-16, -24)
        return tmpRect.contains(rawX.toInt(), rawY.toInt())
    }
}
