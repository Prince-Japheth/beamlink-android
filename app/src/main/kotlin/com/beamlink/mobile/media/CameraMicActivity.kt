package com.beamlink.mobile.media

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.beamlink.mobile.AppGraph
import com.beamlink.mobile.BeamLinkApplication
import com.beamlink.mobile.ui.theme.BeamLinkTheme
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer

class CameraMicActivity : ComponentActivity() {
    companion object {
        const val EXTRA_AUTO_START = "auto_start"
        const val EXTRA_MODE = "mode"
        const val EXTRA_FACING = "facing"
    }

    private val graph: AppGraph by lazy { (application as BeamLinkApplication).appGraph }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val autoStart = intent.getBooleanExtra(EXTRA_AUTO_START, false)
        val initialMode = intent.getStringExtra(EXTRA_MODE) ?: "both"
        val initialFacing = intent.getStringExtra(EXTRA_FACING) ?: "back"

        setContent {
            BeamLinkTheme {
                val role by graph.cameraMic.role.collectAsState()
                val status by graph.cameraMic.status.collectAsState()
                val mode by graph.cameraMic.mode.collectAsState()
                val facing by graph.cameraMic.facing.collectAsState()
                val isMuted by graph.cameraMic.isMuted.collectAsState()
                val localTrack by graph.cameraMic.localVideoTrack.collectAsState()
                val remoteTrack by graph.cameraMic.remoteVideoTrack.collectAsState()

                val neededPerms = remember(initialMode) {
                    buildList {
                        if (initialMode == "camera" || initialMode == "both") add(Manifest.permission.CAMERA)
                        if (initialMode == "mic" || initialMode == "both") add(Manifest.permission.RECORD_AUDIO)
                    }.toTypedArray()
                }
                var started by remember { mutableStateOf(false) }

                val permLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions()
                ) { granted ->
                    if (granted.values.all { it } && !started) {
                        started = true
                        graph.cameraMic.startStreaming(initialMode, initialFacing)
                    } else if (!granted.values.all { it }) {
                        finish()
                    }
                }

                LaunchedEffect(autoStart) {
                    if (autoStart && !started) {
                        val allGranted = neededPerms.all {
                            ContextCompat.checkSelfPermission(this@CameraMicActivity, it) == PackageManager.PERMISSION_GRANTED
                        }
                        if (allGranted) {
                            started = true
                            graph.cameraMic.startStreaming(initialMode, initialFacing)
                        } else {
                            permLauncher.launch(neededPerms)
                        }
                    }
                }

                val activeTrack = if (role == MediaStreamRole.SHARING) localTrack else remoteTrack

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                ) {
                    if (activeTrack != null) {
                        val renderer = remember {
                            SurfaceViewRenderer(this@CameraMicActivity).apply {
                                init(graph.cameraMic.eglBase.eglBaseContext, null)
                                setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
                                setEnableHardwareScaler(true)
                            }
                        }
                        DisposableEffect(activeTrack) {
                            renderer.setMirror(role == MediaStreamRole.SHARING && facing == "front")
                            activeTrack.addSink(renderer)
                            onDispose {
                                activeTrack.removeSink(renderer)
                            }
                        }
                        DisposableEffect(Unit) {
                            onDispose { renderer.release() }
                        }
                        AndroidView(
                            factory = { renderer },
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Column(
                            modifier = Modifier.align(Alignment.Center),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = if (mode == "mic") "Live Microphone" else "Camera & Mic",
                                color = Color.White,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = status,
                                color = Color.White.copy(alpha = 0.72f),
                                fontSize = 14.sp
                            )
                        }
                    }

                    // Top status bar
                    Surface(
                        color = Color.Black.copy(alpha = 0.65f),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 42.dp)
                    ) {
                        Text(
                            text = status,
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }

                    // Bottom controls
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 34.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (role == MediaStreamRole.SHARING && (mode == "camera" || mode == "both")) {
                            Button(
                                onClick = { graph.cameraMic.switchCamera() },
                                colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.2f))
                            ) {
                                Text("Flip", color = Color.White)
                            }
                        }

                        Button(
                            onClick = { graph.cameraMic.toggleMute() },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isMuted) Color(0xFFFF9500) else Color.White.copy(alpha = 0.2f)
                            )
                        ) {
                            Text(if (isMuted) "Unmute" else "Mute", color = Color.White)
                        }

                        Button(
                            onClick = {
                                graph.stopCameraMic()
                                finish()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF3B30))
                        ) {
                            Text("Stop", color = Color.White, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        if (isFinishing && graph.cameraMic.role.value != MediaStreamRole.IDLE) {
            graph.stopCameraMic()
        }
        super.onDestroy()
    }
}

