package com.beamlink.mobile.screenshare

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import com.beamlink.protocol.model.RemoteControlEvent

/**
 * Opt-in Accessibility service enabling remote touch/swipe control of Android from Mac during screen share.
 */
class BeamLinkAccessibilityService : AccessibilityService() {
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
        val wm = getSystemService(WINDOW_SERVICE) as? WindowManager ?: return
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        val w = metrics.widthPixels.toFloat().coerceAtLeast(1f)
        val h = metrics.heightPixels.toFloat().coerceAtLeast(1f)

        val x1 = (event.x.coerceIn(0.0, 1.0) * w).toFloat()
        val y1 = (event.y.coerceIn(0.0, 1.0) * h).toFloat()

        when (event.kind) {
            "tap" -> {
                val path = Path().apply { moveTo(x1, y1) }
                val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
                dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
            }
            "swipe" -> {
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

    companion object {
        @Volatile
        var instance: BeamLinkAccessibilityService? = null
            private set

        val isEnabled: Boolean get() = instance != null
    }
}

