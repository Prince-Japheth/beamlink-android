package com.beamlink.mobile.screenshare

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import com.beamlink.protocol.model.RemoteControlEvent

/**
 * Opt-in Accessibility service enabling remote touch/swipe/nav control of Android from Mac during screen share.
 * Dispatches all gestures & global actions on the main thread (WebRTC DataChannel callbacks run off-main).
 */
class BeamLinkAccessibilityService : AccessibilityService() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var isSwipeInFlight = false
    private var swipeUnlockRunnable: Runnable? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        swipeUnlockRunnable?.let { mainHandler.removeCallbacks(it) }
        swipeUnlockRunnable = null
        isSwipeInFlight = false
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun executeControlEvent(event: RemoteControlEvent) {
        mainHandler.post {
            when (event.kind) {
                "nav" -> when (event.key?.lowercase()) {
                    "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
                    "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
                    "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
                }
                "tap" -> {
                    val (w, h) = displaySize()
                    val x1 = (event.x.coerceIn(0.0, 1.0) * w).toFloat()
                    val y1 = (event.y.coerceIn(0.0, 1.0) * h).toFloat()
                    val path = Path().apply { moveTo(x1, y1) }
                    val stroke = GestureDescription.StrokeDescription(path, 0L, 12L)
                    dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
                }
                "swipe" -> {
                    // Drop overlapping swipes so rapid scroll events never queue a multi-second backlog.
                    if (isSwipeInFlight) return@post
                    val (w, h) = displaySize()
                    val x1 = (event.x.coerceIn(0.0, 1.0) * w).toFloat()
                    val y1 = (event.y.coerceIn(0.0, 1.0) * h).toFloat()
                    val x2 = (event.x2.coerceIn(0.0, 1.0) * w).toFloat()
                    val y2 = (event.y2.coerceIn(0.0, 1.0) * h).toFloat()
                    val durationMs = if (event.dx in 40.0..300.0) event.dx.toLong() else 90L
                    val path = Path().apply {
                        moveTo(x1, y1)
                        lineTo(x2, y2)
                    }
                    val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
                    val unlock = Runnable {
                        isSwipeInFlight = false
                        swipeUnlockRunnable = null
                    }
                    isSwipeInFlight = true
                    swipeUnlockRunnable?.let { mainHandler.removeCallbacks(it) }
                    swipeUnlockRunnable = unlock
                    mainHandler.postDelayed(unlock, 250L)

                    val dispatched = dispatchGesture(
                        GestureDescription.Builder().addStroke(stroke).build(),
                        object : GestureResultCallback() {
                            override fun onCompleted(gestureDescription: GestureDescription?) {
                                swipeUnlockRunnable?.let { mainHandler.removeCallbacks(it) }
                                swipeUnlockRunnable = null
                                isSwipeInFlight = false
                            }

                            override fun onCancelled(gestureDescription: GestureDescription?) {
                                swipeUnlockRunnable?.let { mainHandler.removeCallbacks(it) }
                                swipeUnlockRunnable = null
                                isSwipeInFlight = false
                            }
                        },
                        null
                    )
                    if (!dispatched) {
                        swipeUnlockRunnable?.let { mainHandler.removeCallbacks(it) }
                        swipeUnlockRunnable = null
                        isSwipeInFlight = false
                    }
                }
            }
        }
    }

    private fun displaySize(): Pair<Float, Float> {
        val wm = getSystemService(WINDOW_SERVICE) as? WindowManager ?: return 1080f to 2400f
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            bounds.width().toFloat().coerceAtLeast(1f) to bounds.height().toFloat().coerceAtLeast(1f)
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(metrics)
            metrics.widthPixels.toFloat().coerceAtLeast(1f) to metrics.heightPixels.toFloat().coerceAtLeast(1f)
        }
    }

    companion object {
        @Volatile
        var instance: BeamLinkAccessibilityService? = null
            private set

        val isEnabled: Boolean get() = instance != null
    }
}
