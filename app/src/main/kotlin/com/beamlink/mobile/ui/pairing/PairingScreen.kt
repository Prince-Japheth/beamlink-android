package com.beamlink.mobile.ui.pairing

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.beamlink.mobile.AppGraph
import com.beamlink.mobile.R
import com.beamlink.mobile.ui.components.AppleChevron
import com.beamlink.mobile.ui.components.AppleGroupedSection
import com.beamlink.mobile.ui.components.AppleIconBadge
import com.beamlink.mobile.ui.components.AppleLargeTitleHeader
import com.beamlink.mobile.ui.components.AppleListDivider
import com.beamlink.mobile.ui.components.AppleListRow
import com.beamlink.mobile.ui.components.ApplePrimaryButton
import com.beamlink.mobile.ui.components.AppleSectionFooter
import com.beamlink.mobile.ui.components.AppleSectionHeader
import com.beamlink.mobile.ui.components.AppleTextFieldRow
import com.beamlink.mobile.ui.theme.AppleTheme
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import java.util.concurrent.Executors

@Composable
fun PairingScreen(graph: AppGraph) {
    val context = LocalContext.current
    val c = AppleTheme.colors
    var codeInput by remember { mutableStateOf("") }
    var currentCode by remember { mutableStateOf(graph.pairingCode) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var scanning by remember { mutableStateOf(false) }

    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        scanning = granted
        if (!granted) feedback = "Camera permission denied — paste the code instead."
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.background)
            .verticalScroll(rememberScrollState())
            .padding(bottom = 104.dp)
    ) {
        AppleLargeTitleHeader(title = "Pair")

        if (scanning) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(250.dp)
                    .clip(RoundedCornerShape(12.dp))
            ) {
                QrScannerPreview(
                    modifier = Modifier.fillMaxSize(),
                    onDecoded = { scanned ->
                        scanning = false
                        graph.applyPairingCode(scanned)
                            .onSuccess { fp ->
                                currentCode = graph.pairingCode
                                feedback = "Paired successfully ($fp)."
                            }
                            .onFailure { err ->
                                feedback = "Invalid QR: ${err.message}"
                            }
                    }
                )
            }
            Spacer(Modifier.height(10.dp))
            ApplePrimaryButton(
                text = "Stop Camera",
                containerColor = c.secondaryFill,
                contentColor = c.label,
                onClick = { scanning = false },
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        } else {
            ApplePrimaryButton(
                text = "Scan Mac QR Code",
                iconRes = R.drawable.ic_sax_scan,
                onClick = {
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                        PackageManager.PERMISSION_GRANTED
                    ) {
                        scanning = true
                    } else {
                        cameraPermission.launch(Manifest.permission.CAMERA)
                    }
                },
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }

        // Manual code entry
        AppleSectionHeader("Manual Pairing")
        AppleGroupedSection {
            AppleTextFieldRow(
                label = "Code",
                value = codeInput,
                onValueChange = { codeInput = it },
                placeholder = "BL1-..."
            )
            AppleListDivider()
            AppleListRow(
                title = "Apply Pairing Code",
                titleColor = if (codeInput.isNotBlank()) c.blue else c.tertiaryLabel,
                onClick = if (codeInput.isNotBlank()) ({
                    graph.applyPairingCode(codeInput)
                        .onSuccess { fp ->
                            currentCode = graph.pairingCode
                            codeInput = ""
                            feedback = "Paired ($fp)."
                        }
                        .onFailure { feedback = it.message }
                }) else null
            )
        }
        AppleSectionFooter("Both devices derive identical AES-256-GCM keys locally. Supabase never sees your data.")

        // Current Key & QR
        AppleSectionHeader("This Device Key")
        AppleGroupedSection {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 18.dp, horizontal = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                val qrBitmap = remember(currentCode) {
                    if (currentCode.isNotBlank()) generateQrBitmap(currentCode, 384) else null
                }
                if (qrBitmap != null) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(androidx.compose.ui.graphics.Color.White)
                            .padding(10.dp)
                    ) {
                        Image(
                            bitmap = qrBitmap.asImageBitmap(),
                            contentDescription = "Pairing QR",
                            modifier = Modifier.size(164.dp)
                        )
                    }
                }
                Text(
                    text = "Fingerprint: ${graph.fingerprint}",
                    color = c.label,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = FontFamily.Monospace
                )
            }
            AppleListDivider()
            AppleListRow(
                title = "Copy Pairing Code",
                titleColor = if (currentCode.isNotBlank()) c.blue else c.tertiaryLabel,
                trailing = { AppleChevron() },
                onClick = if (currentCode.isNotBlank()) ({
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("BeamLink Code", currentCode))
                    Toast.makeText(context, "Pairing code copied", Toast.LENGTH_SHORT).show()
                }) else null
            )
            AppleListDivider()
            AppleListRow(
                title = "Generate New Key",
                leading = { AppleIconBadge(R.drawable.ic_sax_scan, c.orange) },
                trailing = { AppleChevron() },
                onClick = {
                    currentCode = graph.generateNewPairingSecret()
                    feedback = "Generated new key (${graph.fingerprint})."
                }
            )
            AppleListDivider()
            AppleListRow(
                title = "Unpair Device",
                titleColor = c.red,
                onClick = {
                    graph.unpair()
                    currentCode = ""
                    feedback = "Unpaired."
                }
            )
        }

        if (!feedback.isNullOrBlank()) {
            Text(
                text = feedback.orEmpty(),
                color = c.green,
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 32.dp, vertical = 12.dp)
            )
        }
    }
}

@Composable
private fun QrScannerPreview(modifier: Modifier, onDecoded: (String) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    val reader = remember { MultiFormatReader() }
    var delivered by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose { executor.shutdown() }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            val previewView = PreviewView(ctx)
            val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
            cameraProviderFuture.addListener({
                val provider = cameraProviderFuture.get()
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(executor) { imageProxy ->
                    try {
                        if (!delivered) {
                            val plane = imageProxy.planes[0]
                            val buffer = plane.buffer
                            val bytes = ByteArray(buffer.remaining())
                            buffer.get(bytes)
                            val source = PlanarYUVLuminanceSource(
                                bytes,
                                imageProxy.width,
                                imageProxy.height,
                                0,
                                0,
                                imageProxy.width,
                                imageProxy.height,
                                false
                            )
                            val bitmap = BinaryBitmap(HybridBinarizer(source))
                            val text = runCatching { reader.decodeWithState(bitmap).text }.getOrNull()
                            reader.reset()
                            if (text != null && text.startsWith("BL1-")) {
                                delivered = true
                                ContextCompat.getMainExecutor(context).execute { onDecoded(text) }
                            }
                        }
                    } finally {
                        imageProxy.close()
                    }
                }
                runCatching {
                    provider.unbindAll()
                    provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                }
            }, ContextCompat.getMainExecutor(ctx))
            previewView
        }
    )
}

private fun generateQrBitmap(content: String, size: Int): Bitmap? = runCatching {
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    for (x in 0 until size) {
        for (y in 0 until size) {
            bitmap.setPixel(x, y, if (matrix.get(x, y)) Color.BLACK else Color.WHITE)
        }
    }
    bitmap
}.getOrNull()
