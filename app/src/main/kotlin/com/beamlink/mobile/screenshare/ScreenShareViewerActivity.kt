package com.beamlink.mobile.screenshare

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.beamlink.mobile.BeamLinkApplication
import com.beamlink.mobile.ui.theme.BeamLinkTheme
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack

class ScreenShareViewerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val graph = (application as BeamLinkApplication).appGraph

        setContent {
            BeamLinkTheme {
                val track by graph.screenShare.remoteVideoTrack.collectAsState()
                val status by graph.screenShare.status.collectAsState()
                val role by graph.screenShare.role.collectAsState()
                var muted by remember { mutableStateOf(graph.screenShare.isRemoteAudioMuted) }

                DisposableEffect(role) {
                    if (role == ScreenShareRole.IDLE) {
                        finish()
                    }
                    onDispose { }
                }

                Surface(modifier = Modifier.fillMaxSize(), color = Color.Black) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        val activeTrack = track
                        if (activeTrack != null) {
                            WebRtcSurfaceView(
                                track = activeTrack,
                                eglBase = graph.screenShare.eglBase,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Text(
                                text = status,
                                color = Color.White,
                                modifier = Modifier.align(Alignment.Center)
                            )
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .align(Alignment.TopCenter)
                                .background(Color.Black.copy(alpha = 0.65f))
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = status,
                                color = Color.White,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        muted = !muted
                                        graph.screenShare.isRemoteAudioMuted = muted
                                    }
                                ) {
                                    Text(if (muted) "Unmute" else "Mute", color = Color.White)
                                }
                                Button(
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
                                    onClick = {
                                        graph.stopScreenShare()
                                        finish()
                                    }
                                ) {
                                    Text("Stop", color = Color.White)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun WebRtcSurfaceView(
    track: VideoTrack,
    eglBase: org.webrtc.EglBase,
    modifier: Modifier = Modifier
) {
    val rendererHolder = remember { mutableStateOf<SurfaceViewRenderer?>(null) }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            SurfaceViewRenderer(ctx).apply {
                init(eglBase.eglBaseContext, null)
                setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
                setEnableHardwareScaler(true)
                track.addSink(this)
                rendererHolder.value = this
            }
        },
        update = { view ->
            track.addSink(view)
        }
    )
    DisposableEffect(track) {
        onDispose {
            rendererHolder.value?.let {
                runCatching { track.removeSink(it) }
                runCatching { it.release() }
            }
            rendererHolder.value = null
        }
    }
}

