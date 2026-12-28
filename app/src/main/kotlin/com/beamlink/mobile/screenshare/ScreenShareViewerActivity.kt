package com.beamlink.mobile.screenshare

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.beamlink.mobile.BeamLinkApplication
import com.beamlink.mobile.ui.theme.BeamLinkTheme
import com.beamlink.protocol.model.RemoteControlEvent
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

private const val MIN_ZOOM = 1f
private const val MAX_ZOOM = 4f
private const val LONG_PRESS_MS = 450L

class ScreenShareViewerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Full-screen immersive landscape view for Mac desktop streaming
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        val graph = (application as BeamLinkApplication).appGraph

        setContent {
            BeamLinkTheme {
                val track by graph.screenShare.remoteVideoTrack.collectAsState()
                val status by graph.screenShare.status.collectAsState()
                val role by graph.screenShare.role.collectAsState()
                var muted by remember { mutableStateOf(graph.screenShare.isRemoteAudioMuted) }
                var showControls by remember { mutableStateOf(true) }
                var showKeyboard by remember { mutableStateOf(false) }
                var showGhostTour by remember { mutableStateOf(true) }
                var panMode by remember { mutableStateOf(false) }
                var textDraft by remember { mutableStateOf("") }
                var viewSize by remember { mutableStateOf(IntSize(1, 1)) }
                var videoSize by remember { mutableStateOf(IntSize(16, 10)) }
                var zoomScale by remember { mutableFloatStateOf(1f) }
                var panX by remember { mutableFloatStateOf(0f) }
                var panY by remember { mutableFloatStateOf(0f) }
                var sawViewing by remember { mutableStateOf(role == ScreenShareRole.VIEWING) }

                val currentViewSize by rememberUpdatedState(viewSize)
                val currentVideoSize by rememberUpdatedState(videoSize)
                val currentPanMode by rememberUpdatedState(panMode)
                val currentScale by rememberUpdatedState(zoomScale)
                val currentPanX by rememberUpdatedState(panX)
                val currentPanY by rememberUpdatedState(panY)

                fun applyZoomAndPan(newScale: Float, newPanX: Float, newPanY: Float) {
                    val clampedScale = newScale.coerceIn(MIN_ZOOM, MAX_ZOOM)
                    val (maxX, maxY) = computeMaxPan(currentViewSize, currentVideoSize, clampedScale)
                    zoomScale = clampedScale
                    panX = newPanX.coerceIn(-maxX, maxX)
                    panY = newPanY.coerceIn(-maxY, maxY)
                }

                fun resetFit() {
                    zoomScale = 1f
                    panX = 0f
                    panY = 0f
                }

                fun applyFillWidth() {
                    val fill = computeFillWidthScale(currentViewSize, currentVideoSize)
                    if (fill <= 1.04f) {
                        resetFit()
                    } else {
                        // Anchor near top so the macOS menu bar is immediately visible
                        val (_, maxY) = computeMaxPan(currentViewSize, currentVideoSize, fill)
                        zoomScale = fill
                        panX = 0f
                        panY = maxY
                    }
                }

                LaunchedEffect(role, track) {
                    if (role == ScreenShareRole.VIEWING) {
                        sawViewing = true
                    } else if (role == ScreenShareRole.IDLE && (sawViewing || track == null)) {
                        finish()
                    }
                }

                // Re-clamp pan whenever view or video resolution changes
                LaunchedEffect(viewSize, videoSize) {
                    applyZoomAndPan(zoomScale, panX, panY)
                }

                val isFillActive = remember(zoomScale, viewSize, videoSize) {
                    val fill = computeFillWidthScale(viewSize, videoSize)
                    fill > 1.04f && abs(zoomScale - fill) < 0.08f
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                        .clipToBounds()
                        .onSizeChanged { viewSize = it }
                        .pointerInput(Unit) {
                            val touchSlop = viewConfiguration.touchSlop
                            awaitEachGesture {
                                val firstDown = awaitFirstDown(requireUnconsumed = false)
                                val downTime = firstDown.uptimeMillis
                                val startPos = firstDown.position
                                var multiTouchActive = false
                                var isDraggingMouse = false
                                var isPanningSingle = false
                                var longPressSent = false
                                var lastPos = startPos

                                while (true) {
                                    val event = awaitPointerEvent()
                                    val pressed = event.changes.filter { it.pressed }
                                    if (pressed.isEmpty()) break

                                    if (pressed.size >= 2) {
                                        if (isDraggingMouse) {
                                            graph.screenShare.sendControlEvent(RemoteControlEvent(kind = "up"))
                                            isDraggingMouse = false
                                        }
                                        multiTouchActive = true
                                        val zoomDelta = event.calculateZoom()
                                        val panDelta = event.calculatePan()
                                        val centroid = event.calculateCentroid(useCurrent = true)
                                        val oldScale = currentScale
                                        val newScale = (oldScale * zoomDelta).coerceIn(MIN_ZOOM, MAX_ZOOM)
                                        val ratio = if (oldScale > 0f) newScale / oldScale else 1f
                                        val cx = currentViewSize.width * 0.5f
                                        val cy = currentViewSize.height * 0.5f
                                        val adjustedPanX =
                                            (currentPanX - (centroid.x - cx)) * ratio + (centroid.x - cx) + panDelta.x
                                        val adjustedPanY =
                                            (currentPanY - (centroid.y - cy)) * ratio + (centroid.y - cy) + panDelta.y
                                        applyZoomAndPan(newScale, adjustedPanX, adjustedPanY)
                                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                                        continue
                                    }

                                    // Single finger remaining after pinch lifts: ignore until lifted
                                    if (multiTouchActive) {
                                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                                        continue
                                    }

                                    val change = pressed.first()
                                    val pos = change.position
                                    val dist = hypot(pos.x - startPos.x, pos.y - startPos.y)
                                    val elapsed = change.uptimeMillis - downTime

                                    if (currentPanMode) {
                                        if (dist > touchSlop || isPanningSingle) {
                                            isPanningSingle = true
                                            val dx = pos.x - lastPos.x
                                            val dy = pos.y - lastPos.y
                                            applyZoomAndPan(currentScale, currentPanX + dx, currentPanY + dy)
                                            change.consume()
                                        }
                                    } else {
                                        if (!longPressSent && !isDraggingMouse && dist > touchSlop) {
                                            val startNorm = mapToVideoNormalized(
                                                startPos, currentViewSize, currentVideoSize,
                                                currentScale, currentPanX, currentPanY
                                            )
                                            if (startNorm != null) {
                                                isDraggingMouse = true
                                                graph.screenShare.sendControlEvent(
                                                    RemoteControlEvent(kind = "down", x = startNorm.first, y = startNorm.second)
                                                )
                                            }
                                        }
                                        if (isDraggingMouse) {
                                            val norm = mapToVideoNormalized(
                                                pos, currentViewSize, currentVideoSize,
                                                currentScale, currentPanX, currentPanY
                                            )
                                            if (norm != null) {
                                                graph.screenShare.sendControlEvent(
                                                    RemoteControlEvent(kind = "move", x = norm.first, y = norm.second)
                                                )
                                            }
                                            change.consume()
                                        } else if (!longPressSent && elapsed >= LONG_PRESS_MS && dist <= touchSlop) {
                                            val norm = mapToVideoNormalized(
                                                startPos, currentViewSize, currentVideoSize,
                                                currentScale, currentPanX, currentPanY
                                            )
                                            if (norm != null) {
                                                longPressSent = true
                                                graph.screenShare.sendControlEvent(
                                                    RemoteControlEvent(kind = "right_click", x = norm.first, y = norm.second)
                                                )
                                            }
                                        }
                                    }
                                    lastPos = pos
                                }

                                if (isDraggingMouse) {
                                    graph.screenShare.sendControlEvent(RemoteControlEvent(kind = "up"))
                                } else if (!multiTouchActive && !isPanningSingle && !longPressSent) {
                                    val dist = hypot(lastPos.x - startPos.x, lastPos.y - startPos.y)
                                    if (dist <= touchSlop) {
                                        val norm = mapToVideoNormalized(
                                            startPos, currentViewSize, currentVideoSize,
                                            currentScale, currentPanX, currentPanY
                                        )
                                        if (norm != null) {
                                            graph.screenShare.sendControlEvent(
                                                RemoteControlEvent(kind = "tap", x = norm.first, y = norm.second)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                ) {
                    val activeTrack = track
                    if (activeTrack != null) {
                        WebRtcSurfaceView(
                            track = activeTrack,
                            eglBase = graph.screenShare.eglBase,
                            scale = zoomScale,
                            translationX = panX,
                            translationY = panY,
                            onFrameSize = { w, h ->
                                if (w > 10 && h > 10) {
                                    videoSize = IntSize(w, h)
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Text(
                            text = status,
                            color = Color.White,
                            fontSize = 15.sp,
                            modifier = Modifier.align(Alignment.Center)
                        )
                    }

                    // Compact flat top HUD bar
                    if (showControls) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .align(Alignment.TopCenter)
                                .background(Color.Black.copy(alpha = 0.72f))
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = if (panMode) "Pan Mode • Drag to move" else status,
                                color = Color.White.copy(alpha = 0.85f),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                PillAction(
                                    label = if (panMode) "Pan" else "Mouse",
                                    bg = if (panMode) Color(0xFF0A84FF) else Color(0xFF2C2C2E)
                                ) {
                                    panMode = !panMode
                                }
                                PillAction(
                                    label = if (isFillActive) "Fit" else "Fill",
                                    bg = Color(0xFF2C2C2E)
                                ) {
                                    if (isFillActive) resetFit() else applyFillWidth()
                                }
                                if (zoomScale > 1.04f) {
                                    PillAction(
                                        label = String.format(java.util.Locale.US, "%.1f×", zoomScale),
                                        bg = Color(0xFF3A3A3C)
                                    ) {
                                        resetFit()
                                    }
                                }
                                PillAction(label = if (showKeyboard) "Hide Keys" else "Keys", bg = Color(0xFF2C2C2E)) {
                                    showKeyboard = !showKeyboard
                                }
                                PillAction(label = if (muted) "Unmute" else "Mute", bg = Color(0xFF2C2C2E)) {
                                    muted = !muted
                                    graph.screenShare.isRemoteAudioMuted = muted
                                }
                                PillAction(label = "Hide", bg = Color(0xFF2C2C2E)) {
                                    showControls = false
                                }
                                PillAction(label = "Stop", bg = Color(0xFFFF3B30)) {
                                    graph.stopScreenShare()
                                    finish()
                                }
                            }
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(10.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color.Black.copy(alpha = 0.55f))
                                .pointerInput(Unit) {
                                    detectTapGestures { showControls = true }
                                }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text("Controls", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                        }
                    }

                    // Compact flat keyboard bar for typing & special keys on Mac
                    if (showKeyboard && showControls) {
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .background(Color.Black.copy(alpha = 0.82f))
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color(0xFF1C1C1E))
                                        .padding(horizontal = 10.dp, vertical = 8.dp)
                                ) {
                                    if (textDraft.isEmpty()) {
                                        Text("Type text to send to Mac...", color = Color(0xFF8E8E93), fontSize = 13.sp)
                                    }
                                    BasicTextField(
                                        value = textDraft,
                                        onValueChange = { textDraft = it },
                                        singleLine = true,
                                        cursorBrush = SolidColor(Color(0xFF0A84FF)),
                                        textStyle = TextStyle(color = Color.White, fontSize = 13.sp),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                PillAction(label = "Send", bg = Color(0xFF0A84FF)) {
                                    if (textDraft.isNotEmpty()) {
                                        graph.screenShare.sendControlEvent(RemoteControlEvent(kind = "text", text = textDraft))
                                        textDraft = ""
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("Esc" to "escape", "Tab" to "tab", "Space" to "space", "⌫" to "backspace", "↵" to "return").forEach { (label, key) ->
                                    PillAction(label = label, bg = Color(0xFF2C2C2E)) {
                                        graph.screenShare.sendControlEvent(RemoteControlEvent(kind = "key", key = key))
                                    }
                                }
                                Spacer(Modifier.width(4.dp))
                            }
                        }
                    }

                    // Gesture ghost tour shown each time the Mac screen viewer opens
                    if (showGhostTour) {
                        ScreenShareGhostTour(onDismiss = { showGhostTour = false })
                    }
                }
            }
        }
    }
}

@Composable
private fun PillAction(label: String, bg: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .pointerInput(Unit) { detectTapGestures { onClick() } }
            .padding(horizontal = 9.dp, vertical = 6.dp)
    ) {
        Text(text = label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

private fun baseVideoRect(viewSize: IntSize, videoSize: IntSize): Pair<Float, Float> {
    if (viewSize.width <= 1 || viewSize.height <= 1) return 1f to 1f
    val vw = viewSize.width.toFloat()
    val vh = viewSize.height.toFloat()
    val videoAspect = if (videoSize.width > 10 && videoSize.height > 10) {
        videoSize.width.toFloat() / videoSize.height.toFloat()
    } else {
        vw / vh
    }
    val viewAspect = vw / vh
    return if (viewAspect > videoAspect) {
        (vh * videoAspect) to vh
    } else {
        vw to (vw / videoAspect)
    }
}

private fun computeFillWidthScale(viewSize: IntSize, videoSize: IntSize): Float {
    val (baseW, _) = baseVideoRect(viewSize, videoSize)
    if (baseW <= 1f || viewSize.width <= 1) return 1f
    return max(1f, viewSize.width.toFloat() / baseW).coerceAtMost(MAX_ZOOM)
}

private fun computeMaxPan(viewSize: IntSize, videoSize: IntSize, scale: Float): Pair<Float, Float> {
    val (baseW, baseH) = baseVideoRect(viewSize, videoSize)
    val maxX = max(0f, (baseW * scale - viewSize.width.toFloat()) * 0.5f)
    val maxY = max(0f, (baseH * scale - viewSize.height.toFloat()) * 0.5f)
    return maxX to maxY
}

private fun mapToVideoNormalized(
    offset: Offset,
    viewSize: IntSize,
    videoSize: IntSize,
    scale: Float,
    panX: Float,
    panY: Float
): Pair<Double, Double>? {
    if (viewSize.width <= 1 || viewSize.height <= 1 || scale <= 0f) return null
    val vw = viewSize.width.toFloat()
    val vh = viewSize.height.toFloat()
    val (baseW, baseH) = baseVideoRect(viewSize, videoSize)

    // Invert view-centered scale + translation back to unscaled local coordinates
    val lx = (offset.x - vw * 0.5f - panX) / scale + vw * 0.5f
    val ly = (offset.y - vh * 0.5f - panY) / scale + vh * 0.5f

    val rectLeft = (vw - baseW) * 0.5f
    val rectTop = (vh - baseH) * 0.5f
    if (lx < rectLeft || lx > rectLeft + baseW || ly < rectTop || ly > rectTop + baseH) {
        return null
    }
    val nx = ((lx - rectLeft) / baseW).toDouble().coerceIn(0.0, 1.0)
    val ny = ((ly - rectTop) / baseH).toDouble().coerceIn(0.0, 1.0)
    return nx to ny
}

@Composable
private fun WebRtcSurfaceView(
    track: VideoTrack,
    eglBase: org.webrtc.EglBase,
    scale: Float,
    translationX: Float,
    translationY: Float,
    onFrameSize: (Int, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val rendererRef = remember { mutableStateOf<SurfaceViewRenderer?>(null) }
    var attachedTrack by remember { mutableStateOf<VideoTrack?>(null) }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            SurfaceViewRenderer(ctx).apply {
                val events = object : RendererCommon.RendererEvents {
                    override fun onFirstFrameRendered() {}
                    override fun onFrameResolutionChanged(videoWidth: Int, videoHeight: Int, rotation: Int) {
                        val (w, h) = if (rotation == 90 || rotation == 270) {
                            videoHeight to videoWidth
                        } else {
                            videoWidth to videoHeight
                        }
                        post { onFrameSize(w, h) }
                    }
                }
                init(eglBase.eglBaseContext, events)
                setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
                setEnableHardwareScaler(true)
                rendererRef.value = this
                track.addSink(this)
                attachedTrack = track
            }
        },
        update = { view ->
            if (attachedTrack !== track) {
                attachedTrack?.let { old -> runCatching { old.removeSink(view) } }
                track.addSink(view)
                attachedTrack = track
            }
            view.scaleX = scale
            view.scaleY = scale
            view.translationX = translationX
            view.translationY = translationY
        }
    )

    DisposableEffect(Unit) {
        onDispose {
            val view = rendererRef.value
            val current = attachedTrack
            if (view != null && current != null) {
                runCatching { current.removeSink(view) }
            }
            view?.let { runCatching { it.release() } }
            attachedTrack = null
            rendererRef.value = null
        }
    }
}
