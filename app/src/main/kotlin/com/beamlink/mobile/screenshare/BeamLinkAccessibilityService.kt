package com.beamlink.mobile.screenshare

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.beamlink.protocol.model.RemoteControlEvent

/**
 * Opt-in Accessibility service enabling remote touch/swipe/nav control of Android from Mac during screen share.
 * Dispatches all gestures & global actions on the main thread (WebRTC DataChannel callbacks run off-main).
 */
class BeamLinkAccessibilityService : AccessibilityService() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var isSwipeInFlight = false
    private var swipeUnlockRunnable: Runnable? = null
    private var cursorView: View? = null
    private var cursorParams: WindowManager.LayoutParams? = null
    private var cursorX: Float = -1f
    private var cursorY: Float = -1f
    private val hideCursorRunnable = Runnable {
        cursorView?.visibility = View.GONE
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        swipeUnlockRunnable?.let { mainHandler.removeCallbacks(it) }
        swipeUnlockRunnable = null
        mainHandler.removeCallbacks(hideCursorRunnable)
        removeCursorOverlay()
        isSwipeInFlight = false
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun showCursorAt(x: Float, y: Float) {
        val (w, h) = displaySize()
        cursorX = x.coerceIn(0f, w.toFloat())
        cursorY = y.coerceIn(0f, h.toFloat())
        val wm = getSystemService(WINDOW_SERVICE) as? WindowManager ?: return
        val sizePx = (24 * resources.displayMetrics.density).toInt().coerceAtLeast(24)
        if (cursorView == null) {
            val dot = object : View(this) {
                private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(180, 0, 122, 255)
                    style = Paint.Style.STROKE
                    strokeWidth = 2.5f * resources.displayMetrics.density
                }
                private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    style = Paint.Style.FILL
                }
                override fun onDraw(canvas: Canvas) {
                    val cx = width / 2f
                    val cy = height / 2f
                    val r = (width / 2f) * 0.55f
                    canvas.drawCircle(cx, cy, r, fillPaint)
                    canvas.drawCircle(cx, cy, r, ringPaint)
                }
            }
            val lp = WindowManager.LayoutParams(
                sizePx,
                sizePx,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                this.x = (cursorX - sizePx / 2f).toInt()
                this.y = (cursorY - sizePx / 2f).toInt()
            }
            runCatching {
                wm.addView(dot, lp)
                cursorView = dot
                cursorParams = lp
            }
        } else {
            val lp = cursorParams ?: return
            lp.x = (cursorX - sizePx / 2f).toInt()
            lp.y = (cursorY - sizePx / 2f).toInt()
            cursorView?.visibility = View.VISIBLE
            runCatching { wm.updateViewLayout(cursorView, lp) }
        }
        mainHandler.removeCallbacks(hideCursorRunnable)
        mainHandler.postDelayed(hideCursorRunnable, 2600L)
    }

    private fun removeCursorOverlay() {
        val v = cursorView ?: return
        cursorView = null
        cursorParams = null
        val wm = getSystemService(WINDOW_SERVICE) as? WindowManager ?: return
        runCatching { wm.removeView(v) }
    }

    fun executeControlEvent(event: RemoteControlEvent) {
        val runnable = Runnable {
            when (event.kind) {
                "nav" -> when (event.key?.lowercase()) {
                    "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
                    "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
                    "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
                    "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
                }
                "text" -> {
                    val text = event.text ?: return@Runnable
                    val root = rootInActiveWindow ?: return@Runnable
                    val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                        ?: findFirstEditable(root)
                        ?: return@Runnable
                    val existing = if (focused.text != null && !focused.isShowingHintText) {
                        focused.text.toString()
                    } else {
                        ""
                    }
                    val args = Bundle().apply {
                        putCharSequence(
                            AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                            existing + text
                        )
                    }
                    focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                }
                "key" -> {
                    val key = event.key?.lowercase() ?: return@Runnable
                    when (key) {
                        "backspace", "delete" -> {
                            val root = rootInActiveWindow ?: return@Runnable
                            val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return@Runnable
                            val current = focused.text?.toString().orEmpty()
                            if (current.isNotEmpty() && !focused.isShowingHintText) {
                                val args = Bundle().apply {
                                    putCharSequence(
                                        AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                                        current.dropLast(1)
                                    )
                                }
                                focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                            }
                        }
                        "return", "enter" -> {
                            val root = rootInActiveWindow ?: return@Runnable
                            val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return@Runnable
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                            }
                        }
                        "space" -> {
                            executeControlEvent(RemoteControlEvent(kind = "text", text = " "))
                        }
                        "escape", "esc" -> performGlobalAction(GLOBAL_ACTION_BACK)
                    }
                }
                "scroll" -> {
                    // Translate scroll deltas into snappy vertical swipe gestures on Android
                    val (w, h) = displaySize()
                    val cx = w * 0.5f
                    val cy = h * 0.5f
                    val dist = (event.dy * 12.0).toFloat().coerceIn(-h * 0.35f, h * 0.35f)
                    if (kotlin.math.abs(dist) < 4f) return@Runnable
                    val path = Path().apply {
                        moveTo(cx, cy)
                        lineTo(cx, (cy + dist).coerceIn(20f, h - 20f))
                    }
                    dispatchGesture(
                        GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0L, 65L)).build(),
                        null,
                        null
                    )
                }
                "cursor_delta" -> {
                    val (w, h) = displaySize()
                    if (cursorX < 0f || cursorY < 0f) {
                        cursorX = w * 0.5f
                        cursorY = h * 0.5f
                    }
                    val nx = (cursorX + (event.dx * 2.2).toFloat()).coerceIn(0f, w.toFloat())
                    val ny = (cursorY + (event.dy * 2.2).toFloat()).coerceIn(0f, h.toFloat())
                    showCursorAt(nx, ny)
                    // Also allow relative swipe if requested as drag
                    if (isSwipeInFlight) return@Runnable
                }
                "left_click" -> {
                    val (w, h) = displaySize()
                    val tx = if (cursorX >= 0f) cursorX else w * 0.5f
                    val ty = if (cursorY >= 0f) cursorY else h * 0.5f
                    showCursorAt(tx, ty)
                    val path = Path().apply { moveTo(tx, ty) }
                    dispatchGesture(
                        GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0L, 5L)).build(),
                        null,
                        null
                    )
                }
                "tap" -> {
                    val (w, h) = displaySize()
                    val x1 = (event.x.coerceIn(0.0, 1.0) * w).toFloat()
                    val y1 = (event.y.coerceIn(0.0, 1.0) * h).toFloat()
                    showCursorAt(x1, y1)
                    val path = Path().apply { moveTo(x1, y1) }
                    val stroke = GestureDescription.StrokeDescription(path, 0L, 5L)
                    dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
                }
                "swipe" -> {
                    // Drop overlapping swipes so rapid scroll events never queue a multi-second backlog.
                    if (isSwipeInFlight) return@Runnable
                    val (w, h) = displaySize()
                    val x1 = (event.x.coerceIn(0.0, 1.0) * w).toFloat()
                    val y1 = (event.y.coerceIn(0.0, 1.0) * h).toFloat()
                    val x2 = (event.x2.coerceIn(0.0, 1.0) * w).toFloat()
                    val y2 = (event.y2.coerceIn(0.0, 1.0) * h).toFloat()
                    val durationMs = if (event.dx in 30.0..180.0) event.dx.toLong() else 55L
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
        if (event.kind == "tap" || event.kind == "nav") {
            mainHandler.postAtFrontOfQueue(runnable)
        } else {
            mainHandler.post(runnable)
        }
    }

    private fun findFirstEditable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isEditable && node.isFocusable) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findFirstEditable(child)
            if (found != null) return found
        }
        return null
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
