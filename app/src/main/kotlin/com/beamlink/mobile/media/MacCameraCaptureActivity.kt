package com.beamlink.mobile.media

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import com.beamlink.mobile.AppGraph
import com.beamlink.mobile.BeamLinkApplication
import com.beamlink.mobile.ui.theme.BeamLinkTheme
import org.webrtc.EglRenderer
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import java.io.ByteArrayOutputStream

/**
 * Handles `android.media.action.IMAGE_CAPTURE` so Android apps using the system camera chooser
 * can pick "BeamLink Mac Camera" and shoot a photo straight from the paired Mac's webcam.
 */
class MacCameraCaptureActivity : ComponentActivity() {
    private val graph: AppGraph by lazy { (application as BeamLinkApplication).appGraph }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val outputUri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(MediaStore.EXTRA_OUTPUT, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(MediaStore.EXTRA_OUTPUT)
        }

        setContent {
            BeamLinkTheme {
                val status by graph.cameraMic.status.collectAsState()
                val remoteTrack by graph.cameraMic.remoteVideoTrack.collectAsState()
                var capturing by remember { mutableStateOf(false) }

                LaunchedEffect(Unit) {
                    graph.withMac(onOffline = { finish() }) {
                        graph.engine.sendMediaStreamRequest(mode = "camera", facing = "front")
                    }
                }

                val renderer = remember {
                    SurfaceViewRenderer(this@MacCameraCaptureActivity).apply {
                        init(graph.cameraMic.eglBase.eglBaseContext, null)
                        setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
                        setEnableHardwareScaler(true)
                    }
                }
                DisposableEffect(remoteTrack) {
                    remoteTrack?.addSink(renderer)
                    onDispose { remoteTrack?.removeSink(renderer) }
                }
                DisposableEffect(Unit) {
                    onDispose { renderer.release() }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                ) {
                    if (remoteTrack != null) {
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
                                text = "BeamLink Mac Camera",
                                color = Color.White,
                                fontSize = 20.sp,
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

                    Surface(
                        color = Color.Black.copy(alpha = 0.65f),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 42.dp)
                    ) {
                        Text(
                            text = if (remoteTrack != null) "Mac Camera Ready" else "Connecting to Mac Camera…",
                            color = Color.White,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }

                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 34.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = {
                                graph.stopCameraMic()
                                setResult(Activity.RESULT_CANCELED)
                                finish()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.2f))
                        ) {
                            Text("Cancel", color = Color.White)
                        }

                        Button(
                            enabled = remoteTrack != null && !capturing,
                            onClick = {
                                capturing = true
                                val listener = object : EglRenderer.FrameListener {
                                    override fun onFrame(bitmap: Bitmap?) {
                                        renderer.removeFrameListener(this)
                                        if (bitmap == null) {
                                            runOnUiThread { capturing = false }
                                            return
                                        }
                                        val resultIntent = Intent()
                                        if (outputUri != null) {
                                            runCatching {
                                                contentResolver.openOutputStream(outputUri)?.use { out ->
                                                    bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
                                                }
                                            }
                                        } else {
                                            val maxSide = 512
                                            val scale = minOf(
                                                1f,
                                                maxSide.toFloat() / maxOf(bitmap.width, bitmap.height).toFloat()
                                            )
                                            val w = (bitmap.width * scale).toInt().coerceAtLeast(1)
                                            val h = (bitmap.height * scale).toInt().coerceAtLeast(1)
                                            val thumb = Bitmap.createScaledBitmap(bitmap, w, h, true)
                                            val bos = ByteArrayOutputStream()
                                            thumb.compress(Bitmap.CompressFormat.JPEG, 88, bos)
                                            resultIntent.putExtra("data", thumb)
                                        }
                                        runOnUiThread {
                                            graph.stopCameraMic()
                                            setResult(Activity.RESULT_OK, resultIntent)
                                            finish()
                                        }
                                    }
                                }
                                renderer.addFrameListener(listener, 1.0f)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0A84FF))
                        ) {
                            Text(if (capturing) "Capturing…" else "Capture", color = Color.White, fontWeight = FontWeight.SemiBold)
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

