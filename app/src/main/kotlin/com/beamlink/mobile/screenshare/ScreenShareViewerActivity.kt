package com.beamlink.mobile.screenshare

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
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
                var textDraft by remember { mutableStateOf("") }
                var viewSize by remember { mutableStateOf(IntSize(1, 1)) }
                var videoSize by remember { mutableStateOf(IntSize(16, 9)) }
                var sawViewing by remember { mutableStateOf(role == ScreenShareRole.VIEWING) }

                LaunchedEffect(role, track) {
                    if (role == ScreenShareRole.VIEWING) {
                        sawViewing = true
                    } else if (role == ScreenShareRole.IDLE && (sawViewing || track == null)) {
                        finish()
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                        .onSizeChanged { viewSize = it }
                        .pointerInput(viewSize, videoSize) {
                            detectTapGestures(
                                onTap = { offset ->
                                    val (nx, ny) = mapToVideoNormalized(offset, viewSize, videoSize) ?: return@detectTapGestures
                                    graph.screenShare.sendControlEvent(RemoteControlEvent(kind = "tap", x = nx, y = ny))
                                },
                                onLongPress = { offset ->
                                    val (nx, ny) = mapToVideoNormalized(offset, viewSize, videoSize) ?: return@detectTapGestures
                                    graph.screenShare.sendControlEvent(RemoteControlEvent(kind = "right_click", x = nx, y = ny))
                                }
                            )
                        }
                        .pointerInput(viewSize, videoSize) {
                            detectDragGestures(
                                onDragStart = { offset ->
                                    val (nx, ny) = mapToVideoNormalized(offset, viewSize, videoSize) ?: return@detectDragGestures
                                    graph.screenShare.sendControlEvent(RemoteControlEvent(kind = "down", x = nx, y = ny))
                                },
                                onDragEnd = {
                                    graph.screenShare.sendControlEvent(RemoteControlEvent(kind = "up"))
                                },
                                onDragCancel = {
                                    graph.screenShare.sendControlEvent(RemoteControlEvent(kind = "up"))
                                },
                                onDrag = { change, _ ->
                                    val (nx, ny) = mapToVideoNormalized(change.position, viewSize, videoSize) ?: return@detectDragGestures
                                    graph.screenShare.sendControlEvent(RemoteControlEvent(kind = "move", x = nx, y = ny))
                                }
                            )
                        }
                ) {
                    val activeTrack = track
                    if (activeTrack != null) {
                        WebRtcSurfaceView(
                            track = activeTrack,
                            eglBase = graph.screenShare.eglBase,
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
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "$status • Tap=Click • Hold=Right-Click",
                                color = Color.White.copy(alpha = 0.85f),
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f)
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                PillAction(label = if (showKeyboard) "Hide Keys" else "Keys", bg = Color(0xFF2C2C2E)) {
                                    showKeyboard = !showKeyboard
                                }
                                PillAction(label = if (muted) "Unmute" else "Mute", bg = Color(0xFF2C2C2E)) {
                                    muted = !muted
                                    graph.screenShare.isRemoteAudioMuted = muted
                                }
                                PillAction(label = "Hide HUD", bg = Color(0xFF2C2C2E)) {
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
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(text = label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

private fun mapToVideoNormalized(offset: Offset, viewSize: IntSize, videoSize: IntSize): Pair<Double, Double>? {
    if (viewSize.width <= 1 || viewSize.height <= 1) return null
    val vw = viewSize.width.toFloat()
    val vh = viewSize.height.toFloat()
    val videoAspect = if (videoSize.width > 10 && videoSize.height > 10) {
        videoSize.width.toFloat() / videoSize.height.toFloat()
    } else {
        vw / vh
    }
    val viewAspect = vw / vh
    val rectLeft: Float
    val rectTop: Float
    val rectW: Float
    val rectH: Float
    if (viewAspect > videoAspect) {
        rectH = vh
        rectW = vh * videoAspect
        rectLeft = (vw - rectW) * 0.5f
        rectTop = 0f
    } else {
        rectW = vw
        rectH = vw / videoAspect
        rectLeft = 0f
        rectTop = (vh - rectH) * 0.5f
    }
    if (offset.x < rectLeft || offset.x > rectLeft + rectW ||
        offset.y < rectTop || offset.y > rectTop + rectH
    ) {
        return null
    }
    val nx = ((offset.x - rectLeft) / rectW).toDouble().coerceIn(0.0, 1.0)
    val ny = ((offset.y - rectTop) / rectH).toDouble().coerceIn(0.0, 1.0)
    return nx to ny
}

@Composable
private fun WebRtcSurfaceView(
    track: VideoTrack,
    eglBase: org.webrtc.EglBase,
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
