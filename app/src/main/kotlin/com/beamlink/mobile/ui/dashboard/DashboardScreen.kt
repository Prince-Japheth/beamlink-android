package com.beamlink.mobile.ui.dashboard

import android.app.StatusBarManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.beamlink.mobile.AppGraph
import com.beamlink.mobile.R
import com.beamlink.mobile.screenshare.ScreenShareRole
import com.beamlink.mobile.screenshare.ScreenShareService
import com.beamlink.mobile.screenshare.ScreenShareViewerActivity
import com.beamlink.mobile.service.SyncForegroundService
import com.beamlink.mobile.tile.ShareClipboardTileService
import com.beamlink.mobile.trampoline.ClipboardTrampolineActivity
import com.beamlink.protocol.model.ConnectionState
import com.beamlink.protocol.model.TransferKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
fun DashboardScreen(graph: AppGraph, onOpenPairing: () -> Unit) {
    val context = LocalContext.current
    val connectionState by graph.engine.connectionState.collectAsState()
    val peers by graph.engine.peers.collectAsState()
    val prefs by graph.preferences.collectAsState()
    val active by graph.activeTransfers.collectAsState()
    val recent by graph.recentTransfers.collectAsState()
    val lastMessage by graph.lastStatusMessage.collectAsState()
    val shareRole by graph.screenShare.role.collectAsState()

    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK && result.data != null) {
            val svcIntent = Intent(context, ScreenShareService::class.java).apply {
                action = ScreenShareService.ACTION_START
                putExtra(ScreenShareService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(ScreenShareService.EXTRA_DATA, result.data)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(svcIntent)
            } else {
                context.startService(svcIntent)
            }
        }
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            graph.scope.launch(Dispatchers.IO) {
                val staged = graph.storage.stageUri(uri)
                if (staged != null) {
                    val kind = if (staged.mimeType.startsWith("image/")) {
                        TransferKind.CLIPBOARD_IMAGE
                    } else {
                        TransferKind.SHARE_MEDIA
                    }
                    runCatching {
                        graph.engine.sendFile(
                            file = staged.file,
                            kind = kind,
                            fileName = staged.fileName,
                            mimeType = staged.mimeType,
                            putInClipboard = true,
                            deleteWhenFinished = true
                        )
                    }.onFailure {
                        graph.setStatusMessage("Send failed: ${it.message}")
                    }
                }
            }
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("BeamLink", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(
                        text = when {
                            connectionState == ConnectionState.CONNECTED && peers.isNotEmpty() ->
                                "Connected to ${peers.first().name}"
                            connectionState == ConnectionState.CONNECTED ->
                                "Connected to relay • waiting for Mac"
                            else -> connectionState.label
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (connectionState == ConnectionState.CONNECTED) {
                            MaterialTheme.colorScheme.secondary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                    Text(
                        text = "Key Fingerprint: ${graph.fingerprint}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (peers.isEmpty() && graph.pairingCode.isEmpty()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Button(onClick = onOpenPairing) {
                            Text("Pair with Mac")
                        }
                    }
                }
            }
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    modifier = Modifier.weight(1f),
                    onClick = {
                        context.startActivity(Intent(context, ClipboardTrampolineActivity::class.java))
                    }
                ) {
                    Icon(painterResource(R.drawable.ic_sax_clipboard_export), contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Send Clip")
                }
                OutlinedButton(
                    modifier = Modifier.weight(1f),
                    onClick = { filePicker.launch(arrayOf("*/*")) }
                ) {
                    Icon(painterResource(R.drawable.ic_sax_document_upload), contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Send Media")
                }
            }
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    modifier = Modifier.weight(1f),
                    onClick = { SyncForegroundService.start(context, SyncForegroundService.ACTION_PING) }
                ) {
                    Icon(painterResource(R.drawable.ic_sax_notification), contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Ping Mac")
                }
                OutlinedButton(
                    modifier = Modifier.weight(1f),
                    onClick = { requestAddQuickSettingsTile(context) }
                ) {
                    Icon(painterResource(R.drawable.ic_sax_element_plus), contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Pin QS Tile")
                }
            }
        }

        item {
            when (shareRole) {
                ScreenShareRole.SHARING -> {
                    Button(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            context.startService(Intent(context, ScreenShareService::class.java).apply {
                                action = ScreenShareService.ACTION_STOP
                            })
                        }
                    ) {
                        Icon(painterResource(R.drawable.ic_sax_close_circle), contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Stop Screen Share")
                    }
                }
                ScreenShareRole.VIEWING -> {
                    Button(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            context.startActivity(Intent(context, ScreenShareViewerActivity::class.java))
                        }
                    ) {
                        Icon(painterResource(R.drawable.ic_sax_monitor), contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Open Mac Screen Viewer")
                    }
                }
                ScreenShareRole.IDLE -> {
                    OutlinedButton(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            if (peers.isEmpty()) {
                                Toast.makeText(context, "Connect your Mac first to share screen.", Toast.LENGTH_SHORT).show()
                            } else {
                                val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE)
                                    as? android.media.projection.MediaProjectionManager
                                if (mgr != null) {
                                    mediaProjectionLauncher.launch(mgr.createScreenCaptureIntent())
                                }
                            }
                        }
                    ) {
                        Icon(painterResource(R.drawable.ic_sax_monitor), contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Share Screen to Mac")
                    }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Auto-sync clipboard", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Mac → Phone is automatic; tap tile/notification for Phone → Mac.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = prefs.autoSyncEnabled,
                        onCheckedChange = { graph.updatePreferences(prefs.copy(autoSyncEnabled = it)) }
                    )
                }
            }
        }

        if (!lastMessage.isNullOrBlank()) {
            item {
                Text(
                    text = lastMessage.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (active.isNotEmpty()) {
            item {
                Text("Active Transfers", style = MaterialTheme.typography.titleSmall)
            }
            items(active, key = { it.id }) { record ->
                val pct = (record.progress * 100f).toInt().coerceIn(0, 100)
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(record.fileName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Text(
                                    text = "${if (record.direction == com.beamlink.protocol.model.TransferDirection.OUTGOING) "Sending" else "Receiving"} • $pct%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = {
                                    context.startService(
                                        Intent(context, SyncForegroundService::class.java).apply {
                                            action = SyncForegroundService.ACTION_CANCEL_TRANSFER
                                            putExtra(SyncForegroundService.EXTRA_TRANSFER_ID, record.id)
                                            putExtra(SyncForegroundService.EXTRA_DIRECTION, record.direction.name)
                                        }
                                    )
                                }
                            ) {
                                Icon(painterResource(R.drawable.ic_sax_close_circle), contentDescription = "Cancel transfer")
                            }
                        }
                        LinearProgressIndicator(progress = { record.progress }, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }

        if (recent.isNotEmpty()) {
            item {
                Text("Recent Activity", style = MaterialTheme.typography.titleSmall)
            }
            items(recent, key = { it.id }) { record ->
                val hasFile = !record.localUri.isNullOrBlank()
                val hasText = !record.textPreview.isNullOrBlank()
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = hasFile || hasText) {
                            openOrCopyRecent(context, record)
                        }
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(record.fileName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        val meta = buildString {
                            append(if (record.direction == com.beamlink.protocol.model.TransferDirection.OUTGOING) "Sent" else "Received")
                            if (record.totalBytes > 0L) {
                                append(" • ")
                                append(formatSize(record.totalBytes))
                            }
                            when {
                                hasFile -> append(" • Tap to open")
                                hasText -> append(" • Tap to copy")
                            }
                        }
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (hasText) {
                            Text(
                                text = record.textPreview.orEmpty().take(120),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun openOrCopyRecent(context: Context, record: com.beamlink.protocol.model.TransferRecord) {
    val rawUri = record.localUri
    if (!rawUri.isNullOrBlank()) {
        val uri = Uri.parse(rawUri)
        val mime = record.mimeType.ifBlank { "*/*" }
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching {
            context.startActivity(Intent.createChooser(viewIntent, "Open ${record.fileName}"))
        }.onFailure {
            Toast.makeText(context, "No app found to open ${record.fileName}", Toast.LENGTH_SHORT).show()
        }
        return
    }
    val text = record.textPreview
    if (!text.isNullOrBlank()) {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        manager?.setPrimaryClip(ClipData.newPlainText("BeamLink", text))
        Toast.makeText(context, "Copied text to clipboard", Toast.LENGTH_SHORT).show()
    }
}

private fun formatSize(bytes: Long): String = when {
    bytes >= 1_048_576L -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1_048_576.0)
    bytes >= 1_024L -> "${bytes / 1_024L} KB"
    else -> "$bytes B"
}

private fun requestAddQuickSettingsTile(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val statusBar = context.getSystemService(StatusBarManager::class.java)
        statusBar?.requestAddTileService(
            ComponentName(context, ShareClipboardTileService::class.java),
            context.getString(R.string.tile_label),
            Icon.createWithResource(context, R.drawable.ic_tile_clipboard),
            context.mainExecutor
        ) { result ->
            val msg = when (result) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "Added to Quick Settings!"
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "Tile is already in Quick Settings."
                else -> "Tile request dismissed."
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    } else {
        Toast.makeText(
            context,
            "Swipe down Quick Settings, tap Edit, and drag 'Send Clipboard' in.",
            Toast.LENGTH_LONG
        ).show()
    }
}

