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

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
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
                    val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
                    dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
                }
                "swipe" -> {
                    val (w, h) = displaySize()
                    val x1 = (event.x.coerceIn(0.0, 1.0) * w).toFloat()
                    val y1 = (event.y.coerceIn(0.0, 1.0) * h).toFloat()
                    val x2 = (event.x2.coerceIn(0.0, 1.0) * w).toFloat()
                    val y2 = (event.y2.coerceIn(0.0, 1.0) * h).toFloat()
                    val path = Path().apply {
                        moveTo(x1, y1)
                        lineTo(x2, y2)
                    }
                    val stroke = GestureDescription.StrokeDescription(path, 0L, 220L)
                    dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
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
