package com.beamlink.mobile.screenshare

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.SurfaceTexture
import android.os.Build
import android.os.Bundle
import android.view.TextureView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.roundToInt
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.beamlink.mobile.BeamLinkApplication
import com.beamlink.mobile.remote.TravelScaler
import com.beamlink.mobile.ui.theme.BeamLinkTheme
import com.beamlink.protocol.model.RemoteControlEvent
import kotlinx.coroutines.delay
import org.webrtc.EglBase
import org.webrtc.EglRenderer
import org.webrtc.GlRectDrawer
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import org.webrtc.VideoTrack
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

private const val MIN_ZOOM = 1f
private const val MAX_ZOOM = 5f
private const val LONG_PRESS_MS = 450L

class ScreenShareViewerActivity : ComponentActivity() {
    override fun onDestroy() {
        if (isFinishing) {
            val graph = (application as BeamLinkApplication).appGraph
            if (graph.screenShare.role.value == ScreenShareRole.VIEWING) {
                graph.stopScreenShare()
            }
        }
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Default to landscape when opening; user can rotate freely to portrait or tap the Rotate button.
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE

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
                val config = LocalConfiguration.current
                val isPortrait = config.orientation == Configuration.ORIENTATION_PORTRAIT
                val keyboardController = LocalSoftwareKeyboardController.current
                val inputFocusRequester = remember { FocusRequester() }

                var muted by remember { mutableStateOf(graph.screenShare.isRemoteAudioMuted) }
                var showControls by remember { mutableStateOf(true) }
                var showKeyboard by remember { mutableStateOf(false) }
                var showGhostTour by remember { mutableStateOf(true) }
                var panMode by remember { mutableStateOf(false) }
                var dragMode by remember { mutableStateOf(false) }
                var showTrackpad by remember { mutableStateOf(false) }
                var trackpadPosition by remember { mutableStateOf<Offset?>(null) }
                var textDraft by remember { mutableStateOf("") }
                var viewSize by remember { mutableStateOf(IntSize(1, 1)) }
                var videoSize by remember { mutableStateOf(IntSize(16, 10)) }
                var zoomScale by remember { mutableFloatStateOf(1f) }
                var panX by remember { mutableFloatStateOf(0f) }
                var panY by remember { mutableFloatStateOf(0f) }
                var sawViewing by remember { mutableStateOf(role == ScreenShareRole.VIEWING) }
                var fabOffsetX by remember { mutableFloatStateOf(Float.NaN) }
                var fabOffsetY by remember { mutableFloatStateOf(Float.NaN) }

                val currentViewSize by rememberUpdatedState(viewSize)
                val currentVideoSize by rememberUpdatedState(videoSize)
                val currentPanMode by rememberUpdatedState(panMode)
                val currentDragMode by rememberUpdatedState(dragMode)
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
                    panMode = false
                }

                fun applyFill() {
                    val fill = computeFillScale(currentViewSize, currentVideoSize)
                    if (fill <= 1.04f) {
                        resetFit()
                    } else {
                        val (maxX, maxY) = computeMaxPan(currentViewSize, currentVideoSize, fill)
                        zoomScale = fill
                        // Anchor near top-left so macOS menu bar is immediately visible
                        panX = maxX
                        panY = maxY
                        // Switch to Pan mode so the very next 1-finger drag moves around smoothly
                        panMode = true
                    }
                }

                // Keys and the phone keyboard open and close as one.
                val imeVisible by rememberUpdatedState(WindowInsets.ime.getBottom(LocalDensity.current) > 0)
                val hasHardwareKeyboard = config.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO
                var keyboardRequest by remember { mutableIntStateOf(0) }
                var keyboardWasUp by remember { mutableStateOf(false) }

                fun openKeyboard() {
                    showControls = true
                    showKeyboard = true
                    keyboardWasUp = false
                    keyboardRequest++
                }

                // Auto-open keyboard when Mac reports a focused text field/textarea after a tap
                LaunchedEffect(Unit) {
                    graph.screenShare.imeShowRequests.collect { openKeyboard() }
                }

                // Closing the keyboard with Back or its own hide button closes Keys too.
                LaunchedEffect(imeVisible, showKeyboard, keyboardRequest) {
                    if (imeVisible) {
                        keyboardWasUp = true
                    } else if (showKeyboard && keyboardWasUp) {
                        delay(200) // rotating the phone can hide the keyboard for a moment
                        showKeyboard = false
                    }
                }

                LaunchedEffect(showKeyboard, keyboardRequest) {
                    if (showKeyboard) {
                        // The text box may not be laid out yet, so ask again until the keyboard is up.
                        repeat(4) {
                            delay(60)
                            runCatching { inputFocusRequester.requestFocus() }
                            keyboardController?.show()
                            delay(300)
                            if (imeVisible) return@LaunchedEffect
                        }
                    } else {
                        keyboardController?.hide()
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

                // In portrait, request Mac to resize via virtual display matching the phone aspect ratio (zero black bars).
                // Retry while the video is still landscape in case the DataChannel opens slightly after layout.
                LaunchedEffect(isPortrait, viewSize) {
                    if (isPortrait && viewSize.width > 0 && viewSize.height > 0) {
                        val event = RemoteControlEvent(
                            kind = "portrait_display",
                            dx = viewSize.width.toDouble(),
                            dy = viewSize.height.toDouble()
                        )
                        for (waitMs in listOf(200L, 900L, 1800L)) {
                            delay(waitMs)
                            if (currentVideoSize.width >= currentVideoSize.height) {
                                graph.screenShare.sendControlEvent(event)
                            } else {
                                break
                            }
                        }
                    } else if (!isPortrait) {
                        graph.screenShare.sendControlEvent(RemoteControlEvent(kind = "landscape_display"))
                        resetFit()
                    }
                }

                LaunchedEffect(isPortrait, videoSize) {
                    if (isPortrait && videoSize.height > videoSize.width && videoSize.width > 0) {
                        // Virtual portrait display matches phone screen — 1:1 edge-to-edge with zero black bars!
                        resetFit()
                        dragMode = false
                    } else if (isPortrait && videoSize.width > videoSize.height && videoSize.height > 0) {
                        // Temporary fill while Mac creates the virtual portrait display
                        delay(150)
                        if (currentVideoSize.width > currentVideoSize.height) {
                            val fill = computeFillScale(currentViewSize, currentVideoSize)
                            val (maxX, maxY) = computeMaxPan(currentViewSize, currentVideoSize, fill)
                            zoomScale = fill
                            panX = maxX
                            panY = maxY
                            panMode = fill > 1.04f
                        }
                    }
                }

                val isFillActive = remember(zoomScale, viewSize, videoSize) {
                    val fill = computeFillScale(viewSize, videoSize)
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
                                val firstDown = awaitFirstDown(requireUnconsumed = true)
                                val downTime = firstDown.uptimeMillis
                                val startPos = firstDown.position
                                var multiTouchActive = false
                                var isDraggingMouse = false
                                var isPanningSingle = false
                                var longPressSent = false
                                var threeFingerStartCentroid: Offset? = null
                                var threeFingerSwipeSent = false
                                var lastPos = startPos

                                while (true) {
                                    val event = awaitPointerEvent()
                                    val pressed = event.changes.filter { it.pressed }
                                    if (pressed.isEmpty()) break

                                    if (pressed.size >= 3) {
                                        if (isDraggingMouse) {
                                            graph.screenShare.sendControlEvent(RemoteControlEvent(kind = "up"))
                                            isDraggingMouse = false
                                        }
                                        multiTouchActive = true
                                        val centroid = event.calculateCentroid(useCurrent = true)
                                        if (threeFingerStartCentroid == null) {
                                            threeFingerStartCentroid = centroid
                                        } else if (!threeFingerSwipeSent) {
                                            val startC = threeFingerStartCentroid!!
                                            val dx = centroid.x - startC.x
                                            val dy = centroid.y - startC.y
                                            if (hypot(dx, dy) > 65f) {
                                                val dir = if (abs(dx) > abs(dy)) {
                                                    if (dx > 0f) "right" else "left"
                                                } else {
                                                    if (dy > 0f) "down" else "up"
                                                }
                                                graph.screenShare.sendControlEvent(
                                                    RemoteControlEvent(kind = "three_finger_swipe", key = dir)
                                                )
                                                threeFingerSwipeSent = true
                                            }
                                        }
                                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                                        continue
                                    }

                                    if (pressed.size >= 2) {
                                        if (threeFingerSwipeSent) {
                                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                                            continue
                                        }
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

                                    // Ignore lone finger lifting right after a pinch/2-finger pan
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
                                    } else if (currentDragMode) {
                                        // Select / Drag mode: 1-finger swipe selects text directly on Mac
                                        if (dist > touchSlop && !isDraggingMouse) {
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
                                        }
                                    } else {
                                        // Mouse mode:
                                        // - 1-finger tap = left click
                                        // - 1-finger drag = move cursor cleanly (no accidental selection)
                                        // - long-press + hold & drag = left-button select / drag
                                        // - long-press + release without dragging = right click
                                        if (longPressSent) {
                                            if (dist > touchSlop && !isDraggingMouse) {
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
                                            }
                                        } else if (dist > touchSlop) {
                                            isPanningSingle = false
                                            val norm = mapToVideoNormalized(
                                                pos, currentViewSize, currentVideoSize,
                                                currentScale, currentPanX, currentPanY
                                            )
                                            if (norm != null) {
                                                graph.screenShare.sendControlEvent(
                                                    RemoteControlEvent(kind = "cursor", x = norm.first, y = norm.second)
                                                )
                                            }
                                            change.consume()
                                        } else if (elapsed >= LONG_PRESS_MS) {
                                            longPressSent = true
                                        }
                                    }
                                    lastPos = pos
                                }

                                if (longPressSent) {
                                    if (isDraggingMouse) {
                                        graph.screenShare.sendControlEvent(RemoteControlEvent(kind = "up"))
                                    } else {
                                        val norm = mapToVideoNormalized(
                                            startPos, currentViewSize, currentVideoSize,
                                            currentScale, currentPanX, currentPanY
                                        )
                                        if (norm != null) {
                                            graph.screenShare.sendControlEvent(
                                                RemoteControlEvent(kind = "right_click", x = norm.first, y = norm.second)
                                            )
                                        }
                                    }
                                } else if (!multiTouchActive && !isPanningSingle) {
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
                        val (baseW, baseH) = baseVideoRect(viewSize, videoSize)
                        val (fillW, fillH) = coverVideoRect(viewSize, videoSize)
                        WebRtcBlurredBackdrop(
                            track = activeTrack,
                            eglBase = graph.screenShare.eglBase,
                            widthPx = fillW.toInt().coerceAtLeast(1),
                            heightPx = fillH.toInt().coerceAtLeast(1),
                            modifier = Modifier.fillMaxSize()
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.24f))
                        )
                        // Keep TextureView bounds at exact baseVideoRect (always <= viewport so Compose
                        // NEVER clamps one axis and stretches the screen). All zoom/pan runs uniformly
                        // on graphicsLayer while the underlying SurfaceTexture stays at native videoSize.
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    scaleX = zoomScale
                                    scaleY = zoomScale
                                    translationX = panX
                                    translationY = panY
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            WebRtcTextureView(
                                track = activeTrack,
                                eglBase = graph.screenShare.eglBase,
                                widthPx = baseW.toInt().coerceAtLeast(1),
                                heightPx = baseH.toInt().coerceAtLeast(1),
                                bufferWidthPx = videoSize.width.coerceAtLeast(1),
                                bufferHeightPx = videoSize.height.coerceAtLeast(1),
                                onFrameSize = { w, h ->
                                    if (w > 10 && h > 10 && (w != videoSize.width || h != videoSize.height)) {
                                        videoSize = IntSize(w, h)
                                    }
                                }
                            )
                        }
                    } else {
                        Text(
                            text = status,
                            color = Color.White,
                            fontSize = 15.sp,
                            modifier = Modifier.align(Alignment.Center)
                        )
                    }

                    // Centered floating frosted iOS-style capsule toolbar (not stretched edge-to-edge)
                    if (showControls) {
                        Row(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 10.dp, start = 8.dp, end = 8.dp)
                                .clip(RoundedCornerShape(20.dp))
                                .background(Color(0xFF1C1C1E).copy(alpha = 0.80f))
                                .border(0.5.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(20.dp))
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f, fill = false)
                                    .horizontalScroll(rememberScrollState()),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                            ToolbarSegment(label = if (isFillActive) "Fit" else "Fill") {
                                if (isFillActive) resetFit() else applyFill()
                            }
                            ToolbarDivider()
                            ToolbarSegment(label = if (isPortrait) "Land" else "Port") {
                                requestedOrientation = if (isPortrait) {
                                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                } else {
                                    ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                                }
                            }
                            if (zoomScale > 1.04f) {
                                ToolbarDivider()
                                ToolbarSegment(
                                    label = String.format(java.util.Locale.US, "%.1f×", zoomScale),
                                    tint = Color(0xFF64D2FF)
                                ) {
                                    resetFit()
                                }
                            }
                            ToolbarDivider()
                            ToolbarSegment(
                                label = "Select",
                                tint = if (dragMode) Color(0xFF0A84FF) else Color.White
                            ) {
                                dragMode = !dragMode
                                if (dragMode) panMode = false
                            }
                            ToolbarDivider()
                            ToolbarSegment(
                                label = "Trackpad",
                                tint = if (showTrackpad) Color(0xFF0A84FF) else Color.White
                            ) {
                                showTrackpad = !showTrackpad
                            }
                            ToolbarDivider()
                            ToolbarSegment(
                                label = "Keys",
                                tint = if (showKeyboard) Color(0xFF0A84FF) else Color.White
                            ) {
                                // Close only if the keyboard is really up; otherwise bring it back.
                                if (showKeyboard && (imeVisible || hasHardwareKeyboard)) {
                                    showKeyboard = false
                                } else {
                                    openKeyboard()
                                }
                            }
                            ToolbarDivider()
                            ToolbarSegment(
                                label = if (muted) "Unmute" else "Mute",
                                tint = if (muted) Color(0xFFFF9F0A) else Color.White
                            ) {
                                muted = !muted
                                graph.screenShare.isRemoteAudioMuted = muted
                            }
                            ToolbarDivider()
                            ToolbarSegment(label = "Hide") {
                                showControls = false
                            }
                            }
                            Spacer(Modifier.width(4.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(15.dp))
                                    .background(Color(0xFFFF3B30))
                                    .clickable {
                                        graph.stopScreenShare()
                                        finish()
                                    }
                                    .padding(horizontal = 11.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("End", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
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

                    // Compact flat keyboard bar for typing & special keys on Mac (lifts above IME)
                    if (showKeyboard && showControls) {
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .imePadding()
                                .background(Color.Black.copy(alpha = 0.84f))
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
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .focusRequester(inputFocusRequester)
                                    )
                                }
                                PillAction(label = "Send", bg = Color(0xFF0A84FF)) {
                                    if (textDraft.isNotEmpty()) {
                                        graph.screenShare.sendControlEvent(RemoteControlEvent(kind = "text", text = textDraft))
                                        textDraft = ""
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                listOf("Esc" to "escape", "Tab" to "tab", "Space" to "space", "⌫" to "backspace", "↵" to "return").forEach { (label, key) ->
                                    PillAction(label = label, bg = Color(0xFF2C2C2E)) {
                                        graph.screenShare.sendControlEvent(RemoteControlEvent(kind = "key", key = key))
                                    }
                                }
                                Spacer(Modifier.width(4.dp))
                            }
                        }
                    }

                    // Vertical mouse scroll wheel strip on the right edge (hidden while Keys is open)
                    if (!showGhostTour && !(showKeyboard && showControls)) {
                        MacScrollWheelStrip(
                            onScrollDelta = { dy ->
                                graph.screenShare.sendControlEvent(
                                    RemoteControlEvent(kind = "scroll", dy = dy)
                                )
                            },
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .padding(end = 10.dp)
                        )
                    }

                    // Virtual trackpad (makes room while Keys is open, then comes back)
                    if (showTrackpad && !showGhostTour && !(showKeyboard && showControls) &&
                        viewSize.width > 1 && viewSize.height > 1
                    ) {
                        val density = LocalDensity.current
                        val padWidth = with(density) { MacTrackpadSize.width.toPx() }
                        val padHeight = with(density) { MacTrackpadSize.height.toPx() }
                        val margin = with(density) { 12.dp.toPx() }
                        // Starts beside the scroll wheel and the Mouse button, under the right thumb
                        val besideControls = with(density) { 84.dp.toPx() }
                        fun inside(p: Offset) = Offset(
                            p.x.coerceIn(0f, max(0f, viewSize.width - padWidth)),
                            p.y.coerceIn(0f, max(0f, viewSize.height - padHeight))
                        )
                        // Reads the live position: several moves can arrive before the next redraw.
                        fun position() = inside(
                            trackpadPosition ?: Offset(
                                viewSize.width - padWidth - besideControls,
                                viewSize.height - padHeight - margin
                            )
                        )
                        MacTrackpad(
                            onSend = { graph.screenShare.sendControlEvent(it) },
                            onMove = { trackpadPosition = inside(position() + it) },
                            modifier = Modifier.offset {
                                position().let { IntOffset(it.x.roundToInt(), it.y.roundToInt()) }
                            }
                        )
                    }

                    // Floating draggable Pan / Mouse FAB (hidden while Keys is open)
                    if (!showGhostTour && !(showKeyboard && showControls) && viewSize.width > 1 && viewSize.height > 1) {
                        val density = androidx.compose.ui.platform.LocalDensity.current
                        val fabSizePx = with(density) { 54.dp.toPx() }
                        val marginPx = with(density) { 18.dp.toPx() }
                        val bottomReservePx = with(density) { if (showKeyboard && showControls) 118.dp.toPx() else 24.dp.toPx() }
                        val topReservePx = with(density) { 54.dp.toPx() }
                        val maxFabX = max(marginPx, viewSize.width - fabSizePx - marginPx)
                        val maxFabY = max(topReservePx, viewSize.height - fabSizePx - bottomReservePx)

                        val resolvedX = (if (fabOffsetX.isNaN()) maxFabX else fabOffsetX).coerceIn(marginPx, maxFabX)
                        val resolvedY = (if (fabOffsetY.isNaN()) maxFabY else fabOffsetY).coerceIn(topReservePx, maxFabY)

                        Box(
                            modifier = Modifier
                                .offset { IntOffset(resolvedX.roundToInt(), resolvedY.roundToInt()) }
                                .size(54.dp)
                                .clip(CircleShape)
                                .background(if (panMode) Color(0xFF0A84FF) else Color(0xFF1C1C1E).copy(alpha = 0.92f))
                                .border(
                                    width = 1.dp,
                                    color = if (panMode) Color(0xFF64D2FF) else Color(0xFF48484A),
                                    shape = CircleShape
                                )
                                .pointerInput(Unit) {
                                    detectTapGestures {
                                        panMode = !panMode
                                    }
                                }
                                .pointerInput(viewSize, showKeyboard, showControls) {
                                    detectDragGestures { change, dragAmount ->
                                        change.consume()
                                        val curX = if (fabOffsetX.isNaN()) maxFabX else fabOffsetX
                                        val curY = if (fabOffsetY.isNaN()) maxFabY else fabOffsetY
                                        fabOffsetX = (curX + dragAmount.x).coerceIn(marginPx, maxFabX)
                                        fabOffsetY = (curY + dragAmount.y).coerceIn(topReservePx, maxFabY)
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (panMode) "Pan" else "Mouse",
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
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
private fun ToolbarSegment(
    label: String,
    tint: Color = Color.White,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = tint,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}

@Composable
private fun ToolbarDivider() {
    Box(
        modifier = Modifier
            .width(0.5.dp)
            .height(14.dp)
            .background(Color.White.copy(alpha = 0.16f))
    )
}

@Composable
private fun MacScrollWheelStrip(
    onScrollDelta: (Double) -> Unit,
    modifier: Modifier = Modifier
) {
    var scrollOffsetPx by remember { mutableFloatStateOf(0f) }
    val latestOnScroll by rememberUpdatedState(onScrollDelta)
    val scaler = remember { TravelScaler.forScroll() }

    Box(
        modifier = modifier
            .width(34.dp)
            .height(192.dp)
            .clip(RoundedCornerShape(17.dp))
            .background(Color(0xFF1C1C1E).copy(alpha = 0.72f))
            .border(0.5.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(17.dp))
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    var lastY = down.position.y
                    var lastTime = down.uptimeMillis
                    scaler.reset()
                    while (true) {
                        val event = awaitPointerEvent()
                        val active = event.changes.firstOrNull { it.pressed } ?: break
                        val deltaY = active.position.y - lastY
                        lastY = active.position.y
                        val elapsed = active.uptimeMillis - lastTime
                        lastTime = active.uptimeMillis
                        active.consume()
                        scrollOffsetPx = (scrollOffsetPx + deltaY) % 14f
                        // Natural scroll direction: drag down scrolls up (+), drag up scrolls down (-)
                        val points = scaler.step(0f, deltaY / density, elapsed).second
                        if (points != 0) latestOnScroll(TravelScaler.scrollDelta(points))
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(vertical = 14.dp)
                .clipToBounds(),
            verticalArrangement = Arrangement.spacedBy(11.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            repeat(11) { idx ->
                val center = idx == 5
                Box(
                    modifier = Modifier
                        .offset { IntOffset(0, scrollOffsetPx.roundToInt()) }
                        .width(if (center) 16.dp else 10.dp)
                        .height(1.5.dp)
                        .clip(RoundedCornerShape(1.dp))
                        .background(Color.White.copy(alpha = if (center) 0.55f else 0.24f))
                )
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

private fun coverVideoRect(viewSize: IntSize, videoSize: IntSize): Pair<Float, Float> {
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
        vw to (vw / videoAspect)
    } else {
        (vh * videoAspect) to vh
    }
}

private fun computeFillScale(viewSize: IntSize, videoSize: IntSize): Float {
    val (baseW, baseH) = baseVideoRect(viewSize, videoSize)
    if (baseW <= 1f || baseH <= 1f || viewSize.width <= 1 || viewSize.height <= 1) return 1f
    val scaleW = viewSize.width.toFloat() / baseW
    val scaleH = viewSize.height.toFloat() / baseH
    return max(scaleW, scaleH).coerceIn(1f, MAX_ZOOM)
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

    // Invert Compose centered graphicsLayer scale + translation back to unscaled local coordinates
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

/**
 * Ambient blurred backdrop rendering the same decoded WebRTC frame across the full viewport
 * (replacing flat black letterbox bars). Uses hardware RenderEffect blur on Android 12+.
 */
@Composable
private fun WebRtcBlurredBackdrop(
    track: VideoTrack,
    eglBase: EglBase,
    widthPx: Int,
    heightPx: Int,
    modifier: Modifier = Modifier
) {
    val bgRenderer = remember {
        EglRenderer("BeamLinkBlurBg").apply {
            init(eglBase.eglBaseContext, EglBase.CONFIG_PLAIN, GlRectDrawer())
            // Cap backdrop redraw rate so it stays ultra-lightweight while matching live colors
            setFpsReduction(12f)
        }
    }
    var attachedTrack by remember { mutableStateOf<VideoTrack?>(null) }

    Box(modifier = modifier.clipToBounds(), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { ctx ->
                TextureView(ctx).apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        setRenderEffect(
                            RenderEffect.createBlurEffect(56f, 56f, Shader.TileMode.CLAMP)
                        )
                    } else {
                        alpha = 0.25f
                    }
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                            bgRenderer.createEglSurface(surface)
                        }
                        override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {}
                        override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                            bgRenderer.releaseEglSurface {}
                            return true
                        }
                        override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
                    }
                }
            },
            update = { view ->
                val lp = view.layoutParams
                if (lp == null || lp.width != widthPx || lp.height != heightPx) {
                    view.layoutParams = android.view.ViewGroup.LayoutParams(widthPx, heightPx)
                }
                if (attachedTrack !== track) {
                    attachedTrack?.let { old -> runCatching { old.removeSink(bgRenderer) } }
                    track.addSink(bgRenderer)
                    attachedTrack = track
                }
            }
        )
    }

    DisposableEffect(Unit) {
        onDispose {
            attachedTrack?.let { old -> runCatching { old.removeSink(bgRenderer) } }
            attachedTrack = null
            runCatching { bgRenderer.release() }
        }
    }
}

/**
 * TextureView-backed WebRTC renderer so Compose graphicsLayer zoom, pan, and clipToBounds
 * work seamlessly on every GPU/SoC (including MediaTek/Samsung where SurfaceView clips or lags).
 */
@Composable
private fun WebRtcTextureView(
    track: VideoTrack,
    eglBase: EglBase,
    widthPx: Int,
    heightPx: Int,
    bufferWidthPx: Int,
    bufferHeightPx: Int,
    onFrameSize: (Int, Int) -> Unit
) {
    val eglRenderer = remember {
        EglRenderer("BeamLinkMacView").apply {
            init(eglBase.eglBaseContext, EglBase.CONFIG_PLAIN, GlRectDrawer())
        }
    }
    var attachedTrack by remember { mutableStateOf<VideoTrack?>(null) }
    var surfaceTextureRef by remember { mutableStateOf<SurfaceTexture?>(null) }
    val sizeCallback by rememberUpdatedState(onFrameSize)

    val sink = remember(eglRenderer) {
        object : VideoSink {
            @Volatile private var lastW = 0
            @Volatile private var lastH = 0
            override fun onFrame(frame: VideoFrame) {
                val w = frame.rotatedWidth
                val h = frame.rotatedHeight
                if (w != lastW || h != lastH) {
                    lastW = w
                    lastH = h
                    sizeCallback(w, h)
                }
                eglRenderer.onFrame(frame)
            }
        }
    }

    AndroidView(
        factory = { ctx ->
            TextureView(ctx).apply {
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                        surfaceTextureRef = surface
                        if (bufferWidthPx > 10 && bufferHeightPx > 10) {
                            surface.setDefaultBufferSize(bufferWidthPx, bufferHeightPx)
                            eglRenderer.setLayoutAspectRatio(bufferWidthPx.toFloat() / bufferHeightPx.toFloat())
                        }
                        eglRenderer.createEglSurface(surface)
                    }
                    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {}
                    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                        surfaceTextureRef = null
                        eglRenderer.releaseEglSurface {}
                        return true
                    }
                    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
                }
            }
        },
        update = { view ->
            val lp = view.layoutParams
            if (lp == null || lp.width != widthPx || lp.height != heightPx) {
                view.layoutParams = android.view.ViewGroup.LayoutParams(widthPx, heightPx)
            }
            if (bufferWidthPx > 10 && bufferHeightPx > 10) {
                surfaceTextureRef?.setDefaultBufferSize(bufferWidthPx, bufferHeightPx)
                eglRenderer.setLayoutAspectRatio(bufferWidthPx.toFloat() / bufferHeightPx.toFloat())
            }
            if (attachedTrack !== track) {
                attachedTrack?.let { old -> runCatching { old.removeSink(sink) } }
                track.addSink(sink)
                attachedTrack = track
            }
        }
    )

    DisposableEffect(Unit) {
        onDispose {
            surfaceTextureRef = null
            attachedTrack?.let { old -> runCatching { old.removeSink(sink) } }
            attachedTrack = null
            runCatching { eglRenderer.release() }
        }
    }
}
