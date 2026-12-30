package com.beamlink.mobile.ui.dashboard

import android.Manifest
import android.app.Activity
import android.app.StatusBarManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.beamlink.mobile.AppGraph
import com.beamlink.mobile.R
import com.beamlink.mobile.audio.VoiceTalkManager
import com.beamlink.mobile.screenshare.BeamLinkAccessibilityService
import com.beamlink.mobile.screenshare.ScreenShareRole
import com.beamlink.mobile.screenshare.ScreenShareService
import com.beamlink.mobile.screenshare.ScreenShareViewerActivity
import com.beamlink.mobile.service.SyncForegroundService
import com.beamlink.mobile.tile.ShareClipboardTileService
import com.beamlink.mobile.trampoline.ClipboardTrampolineActivity
import com.beamlink.mobile.ui.components.AppleChevron
import com.beamlink.mobile.ui.components.AppleGroupedSection
import com.beamlink.mobile.ui.components.AppleIconBadge
import com.beamlink.mobile.ui.components.AppleLargeTitleHeader
import com.beamlink.mobile.ui.components.AppleListDivider
import com.beamlink.mobile.ui.components.AppleListRow
import com.beamlink.mobile.ui.components.AppleSectionFooter
import com.beamlink.mobile.ui.components.AppleSectionHeader
import com.beamlink.mobile.ui.components.AppleSwitch
import com.beamlink.mobile.ui.theme.AppleTheme
import com.beamlink.protocol.model.ConnectionState
import com.beamlink.protocol.model.TransferDirection
import com.beamlink.protocol.model.TransferKind
import com.beamlink.protocol.model.TransferRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
fun DashboardScreen(graph: AppGraph, onOpenPairing: () -> Unit) {
    val context = LocalContext.current
    val c = AppleTheme.colors
    val connectionState by graph.engine.connectionState.collectAsState()
    val peers by graph.engine.peers.collectAsState()
    val prefs by graph.preferences.collectAsState()
    val active by graph.activeTransfers.collectAsState()
    val recent by graph.recentTransfers.collectAsState()
    val lastMessage by graph.lastStatusMessage.collectAsState()
    val shareRole by graph.screenShare.role.collectAsState()
    val quickTileHintSeen by graph.quickTileHintSeen.collectAsState()
    val setupChecklistDismissed by graph.setupChecklistDismissed.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    var showAllRecent by remember { mutableStateOf(false) }
    val recentPageSize = 4
    var touchControlEnabled by remember { mutableStateOf(BeamLinkAccessibilityService.isEnabled) }
    var notificationsGranted by remember { mutableStateOf(isNotificationsGranted(context)) }
    var batteryUnrestricted by remember { mutableStateOf(isBatteryUnrestricted(context)) }
    var fileAccessGranted by remember { mutableStateOf(isAllFilesAccessGranted(context)) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                touchControlEnabled = BeamLinkAccessibilityService.isEnabled
                notificationsGranted = isNotificationsGranted(context)
                batteryUnrestricted = isBatteryUnrestricted(context)
                fileAccessGranted = isAllFilesAccessGranted(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        notificationsGranted = granted || isNotificationsGranted(context)
    }

    var micPermissionGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
    }
    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        micPermissionGranted = granted
        if (granted) {
            Toast.makeText(context, "Hold to Talk ready — hold the button to speak.", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(context, "Microphone permission is needed for Hold to Talk.", Toast.LENGTH_SHORT).show()
        }
    }
    var isVoiceRecording by remember { mutableStateOf(false) }
    var voiceElapsedSeconds by remember { mutableStateOf(0) }
    LaunchedEffect(isVoiceRecording) {
        if (isVoiceRecording) {
            voiceElapsedSeconds = 0
            while (isVoiceRecording) {
                kotlinx.coroutines.delay(1000L)
                voiceElapsedSeconds += 1
                if (voiceElapsedSeconds >= 30) {
                    isVoiceRecording = false
                    val recorded = VoiceTalkManager.stopRecording()
                    if (recorded != null) {
                        graph.scope.launch(Dispatchers.IO) {
                            runCatching {
                                graph.engine.sendFile(
                                    file = recorded,
                                    kind = TransferKind.VOICE_NOTE,
                                    fileName = "voice.m4a",
                                    mimeType = "audio/mp4",
                                    putInClipboard = false,
                                    deleteWhenFinished = true
                                )
                            }.onFailure {
                                recorded.delete()
                                graph.setStatusMessage("Voice send failed: ${it.message}")
                            }
                        }
                    }
                    break
                }
            }
        } else {
            voiceElapsedSeconds = 0
        }
    }

    LaunchedEffect(shareRole) {
        if (shareRole == ScreenShareRole.VIEWING) {
            context.startActivity(
                Intent(context, ScreenShareViewerActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
            )
        }
    }
    LaunchedEffect(lastMessage) {
        val msg = lastMessage ?: return@LaunchedEffect
        if (msg.contains("Screen Recording", ignoreCase = true) ||
            msg.contains("failed", ignoreCase = true)
        ) {
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        }
    }

    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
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

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            graph.scope.launch(Dispatchers.IO) {
                for (uri in uris) {
                    val staged = graph.storage.stageUri(uri) ?: continue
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
                            putInClipboard = uris.size == 1,
                            deleteWhenFinished = true
                        )
                    }.onFailure {
                        graph.setStatusMessage("Send failed: ${it.message}")
                    }
                }
            }
        }
    }

    val statusDotColor = when {
        connectionState == ConnectionState.LOCAL -> c.green
        connectionState == ConnectionState.CONNECTED && peers.isNotEmpty() -> c.green
        connectionState == ConnectionState.CONNECTED -> c.orange
        connectionState == ConnectionState.CONNECTING || connectionState == ConnectionState.RECONNECTING -> c.orange
        else -> c.red
    }

    val statusSubtitle = when {
        connectionState == ConnectionState.LOCAL ->
            "Online • Direct Local LAN (No Internet)"
        connectionState == ConnectionState.CONNECTED && peers.isNotEmpty() ->
            "Online • Encrypted Relay"
        connectionState == ConnectionState.CONNECTED ->
            "Relay Connected • Waiting for Mac"
        else -> connectionState.label
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(c.background),
        contentPadding = PaddingValues(bottom = 104.dp)
    ) {
        item(key = "header", contentType = "header") {
            AppleLargeTitleHeader(title = "BeamLink")
        }

        // Device Hero Card (Continuity / AirDrop aesthetic)
        item(key = "hero", contentType = "hero") {
            AppleGroupedSection {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { if (peers.isEmpty()) onOpenPairing() }
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(50.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(c.blue),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_sax_monitor),
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = peers.firstOrNull()?.name ?: "No Mac Connected",
                            color = c.label,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(statusDotColor)
                            )
                            Text(
                                text = statusSubtitle,
                                color = c.secondaryLabel,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = "Key ${graph.fingerprint}",
                            color = c.tertiaryLabel,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    if (peers.isEmpty()) {
                        AppleChevron()
                    }
                }
            }
        }

        // Unified first-time setup checklist (Notifications, File Access, Remote Touch Control, Always Running, Quick Panel tile)
        val needsSetup = !notificationsGranted || !fileAccessGranted || !touchControlEnabled || !batteryUnrestricted || !quickTileHintSeen
        if (!setupChecklistDismissed && needsSetup) {
            item(key = "setup", contentType = "setup") {
                AppleSectionHeader("Finish Setup")
                AppleGroupedSection {
                    if (!notificationsGranted) {
                        SetupChecklistRow(
                            title = "Allow Notifications",
                            subtitle = "Transfer progress, pings & clipboard pulls",
                            iconRes = R.drawable.ic_sax_notification,
                            badgeColor = c.red,
                            actionLabel = "Enable",
                            onAction = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                            }
                                        )
                                    }
                                }
                            }
                        )
                        AppleListDivider(startIndent = 57.dp)
                    }
                    if (!fileAccessGranted) {
                        SetupChecklistRow(
                            title = "Allow File Access",
                            subtitle = "Let your Mac browse Downloads, Photos & Documents anytime",
                            iconRes = R.drawable.ic_sax_folder_open,
                            badgeColor = c.blue,
                            actionLabel = "Allow",
                            onAction = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                                                data = Uri.parse("package:${context.packageName}")
                                            }
                                        )
                                    }.onFailure {
                                        runCatching {
                                            context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                                        }
                                    }
                                } else {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                                data = Uri.parse("package:${context.packageName}")
                                            }
                                        )
                                    }
                                }
                            }
                        )
                        AppleListDivider(startIndent = 57.dp)
                    }
                    if (!touchControlEnabled) {
                        SetupChecklistRow(
                            title = "Remote Touch Control",
                            subtitle = "Android requires a one-time Accessibility toggle",
                            iconRes = R.drawable.ic_sax_settings,
                            badgeColor = c.orange,
                            actionLabel = "Turn On",
                            onAction = {
                                runCatching {
                                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                                }
                            }
                        )
                        AppleListDivider(startIndent = 57.dp)
                    }
                    if (!batteryUnrestricted) {
                        SetupChecklistRow(
                            title = "Keep Running in Background",
                            subtitle = "Avoid losing sync when your screen is off",
                            iconRes = R.drawable.ic_sax_settings,
                            badgeColor = c.green,
                            actionLabel = "Allow",
                            onAction = {
                                runCatching {
                                    context.startActivity(
                                        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                            data = Uri.parse("package:${context.packageName}")
                                        }
                                    )
                                }
                            }
                        )
                        AppleListDivider(startIndent = 57.dp)
                    }
                    if (!quickTileHintSeen) {
                        SetupChecklistRow(
                            title = "Quick Panel Shortcut",
                            subtitle = "Send screenshots or text from Quick Settings",
                            iconRes = R.drawable.ic_sax_element_plus,
                            badgeColor = c.blue,
                            actionLabel = "Add",
                            onAction = {
                                graph.markQuickTileHintSeen()
                                requestAddQuickSettingsTile(context)
                            }
                        )
                    }
                    AppleListDivider()
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { graph.dismissSetupChecklist() }
                            .padding(vertical = 11.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Dismiss Setup Checklist",
                            color = c.secondaryLabel,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }

        // 2x2 Quick Actions Grid (iOS Control Center style — flat, zero shadows)
        item(key = "quick_actions", contentType = "quick_actions") {
            Spacer(Modifier.height(14.dp))
            Column(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuickActionTile(
                        title = "Send Clip",
                        subtitle = "Clipboard",
                        iconRes = R.drawable.ic_sax_clipboard_export,
                        badgeColor = c.blue,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            context.startActivity(Intent(context, ClipboardTrampolineActivity::class.java))
                        }
                    )
                    QuickActionTile(
                        title = "Send Media",
                        subtitle = "Files & photos",
                        iconRes = R.drawable.ic_sax_document_upload,
                        badgeColor = c.green,
                        modifier = Modifier.weight(1f),
                        onClick = { filePicker.launch(arrayOf("*/*")) }
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuickActionTile(
                        title = "Ping Mac",
                        subtitle = "Ring device",
                        iconRes = R.drawable.ic_sax_notification,
                        badgeColor = c.orange,
                        modifier = Modifier.weight(1f),
                        onClick = { SyncForegroundService.start(context, SyncForegroundService.ACTION_PING) }
                    )
                    QuickActionTile(
                        title = "Quick Tile",
                        subtitle = "Control panel",
                        iconRes = R.drawable.ic_sax_element_plus,
                        badgeColor = c.gray,
                        modifier = Modifier.weight(1f),
                        onClick = { requestAddQuickSettingsTile(context) }
                    )
                }

                // Full-width flat Hold-to-Talk (walkie-talkie) button
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (isVoiceRecording) c.red else c.card)
                        .pointerInput(micPermissionGranted) {
                            detectTapGestures(
                                onPress = {
                                    if (!micPermissionGranted) {
                                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                        return@detectTapGestures
                                    }
                                    if (!VoiceTalkManager.startRecording(context)) {
                                        Toast.makeText(context, "Couldn't start microphone.", Toast.LENGTH_SHORT).show()
                                        return@detectTapGestures
                                    }
                                    isVoiceRecording = true
                                    tryAwaitRelease()
                                    if (isVoiceRecording) {
                                        isVoiceRecording = false
                                        val recorded = VoiceTalkManager.stopRecording()
                                        if (recorded != null) {
                                            graph.setStatusMessage("Sending voice message…")
                                            graph.scope.launch(Dispatchers.IO) {
                                                runCatching {
                                                    graph.engine.sendFile(
                                                        file = recorded,
                                                        kind = TransferKind.VOICE_NOTE,
                                                        fileName = "voice.m4a",
                                                        mimeType = "audio/mp4",
                                                        putInClipboard = false,
                                                        deleteWhenFinished = true
                                                    )
                                                }.onFailure {
                                                    recorded.delete()
                                                    graph.setStatusMessage("Voice send failed: ${it.message}")
                                                }
                                            }
                                        } else {
                                            graph.setStatusMessage("Hold longer to send a voice message.")
                                        }
                                    }
                                }
                            )
                        }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = if (isVoiceRecording) {
                            "Release to Send (${voiceElapsedSeconds}s)"
                        } else {
                            "Hold to Talk"
                        },
                        color = if (isVoiceRecording) Color.White else c.label,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                // Browse Mac Files button
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(c.card)
                        .clickable {
                            context.startActivity(
                                Intent(context, com.beamlink.mobile.ui.files.RemoteFileBrowserActivity::class.java)
                            )
                        }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = "Browse Mac Files",
                        color = c.label,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // Camera & Mic section
        item(key = "camera_mic", contentType = "section") {
            val prefs = remember { context.getSharedPreferences("beamlink_ui", Context.MODE_PRIVATE) }
            var phoneFacing by remember { mutableStateOf("back") }
            var showTour by remember { mutableStateOf(false) }
            var tourFilterMode by remember { mutableStateOf<String?>(null) }
            var pendingTourAction by remember { mutableStateOf<(() -> Unit)?>(null) }

            val startPhoneStream: (String) -> Unit = { mode ->
                val intent = Intent(context, com.beamlink.mobile.media.CameraMicActivity::class.java).apply {
                    putExtra(com.beamlink.mobile.media.CameraMicActivity.EXTRA_AUTO_START, true)
                    putExtra(com.beamlink.mobile.media.CameraMicActivity.EXTRA_MODE, mode)
                    putExtra(com.beamlink.mobile.media.CameraMicActivity.EXTRA_FACING, phoneFacing)
                }
                context.startActivity(intent)
            }
            val startMacStream: (String) -> Unit = { mode ->
                graph.engine.sendMediaStreamRequest(mode = mode, facing = "front")
                val intent = Intent(context, com.beamlink.mobile.media.CameraMicActivity::class.java).apply {
                    putExtra(com.beamlink.mobile.media.CameraMicActivity.EXTRA_AUTO_START, false)
                    putExtra(com.beamlink.mobile.media.CameraMicActivity.EXTRA_MODE, mode)
                }
                context.startActivity(intent)
            }
            val runWithTour: (String, () -> Unit) -> Unit = { mode, action ->
                val seenKey = "camera_mic_tour_seen_$mode"
                if (!prefs.getBoolean(seenKey, false)) {
                    tourFilterMode = mode
                    pendingTourAction = action
                    showTour = true
                } else {
                    action()
                }
            }
            val launchPhoneStream: (String) -> Unit = { mode -> runWithTour(mode) { startPhoneStream(mode) } }
            val launchMacStream: (String) -> Unit = { mode -> runWithTour(mode) { startMacStream(mode) } }

            if (showTour) {
                CameraMicTourDialog(
                    filterMode = tourFilterMode,
                    onDismiss = {
                        val key = tourFilterMode?.let { "camera_mic_tour_seen_$it" } ?: "camera_mic_tour_seen"
                        prefs.edit().putBoolean(key, true).apply()
                        showTour = false
                        val action = pendingTourAction
                        pendingTourAction = null
                        tourFilterMode = null
                        action?.invoke()
                    },
                    onSkip = {
                        val key = tourFilterMode?.let { "camera_mic_tour_seen_$it" } ?: "camera_mic_tour_seen"
                        prefs.edit().putBoolean(key, true).apply()
                        showTour = false
                        pendingTourAction = null
                        tourFilterMode = null
                    }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                AppleSectionHeader("Camera & Mic")
                Text(
                    text = "Guide",
                    color = c.blue,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable {
                            tourFilterMode = null
                            pendingTourAction = null
                            showTour = true
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
            AppleGroupedSection {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Use Phone on Mac", color = c.label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text("Mic feeds “BeamLink Phone Mic” • Cam feeds OBS", color = c.secondaryLabel, fontSize = 12.sp)
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(c.secondaryFill)
                                .clickable { phoneFacing = if (phoneFacing == "back") "front" else "back" }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text(if (phoneFacing == "back") "Back" else "Front", color = c.label, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("both" to "Cam + Mic", "camera" to "Camera", "mic" to "Mic").forEach { (mode, label) ->
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (mode == "both") c.blue else c.secondaryFill)
                                    .clickable { launchPhoneStream(mode) }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(label, color = if (mode == "both") Color.White else c.label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
                AppleListDivider()
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column {
                        Text("Use Mac on Phone", color = c.label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text("Stream Mac webcam or mic live to this phone", color = c.secondaryLabel, fontSize = 12.sp)
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("both" to "Cam + Mic", "camera" to "Camera", "mic" to "Mic").forEach { (mode, label) ->
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (mode == "both") c.green else c.secondaryFill)
                                    .clickable { launchMacStream(mode) }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(label, color = if (mode == "both") Color.White else c.label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
            AppleSectionFooter("Android doesn't let apps replace the system camera/mic in WhatsApp or Meet without root, so Mac Camera/Mic streams inside BeamLink (and appears in Android's camera picker).")
        }

        item(key = "screen_mirroring", contentType = "section") {
            var showShareLimits by remember { mutableStateOf(false) }

            if (showShareLimits) {
                ScreenShareLimitsSheet(onDismiss = { showShareLimits = false })
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                AppleSectionHeader("Screen Mirroring")
                Text(
                    text = "About Limits",
                    color = c.blue,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { showShareLimits = true }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
            AppleGroupedSection {
                when (shareRole) {
                    ScreenShareRole.SHARING -> {
                        AppleListRow(
                            title = "Stop Screen Share",
                            subtitle = "Live WebRTC stream + device audio",
                            titleColor = c.red,
                            leading = { AppleIconBadge(R.drawable.ic_sax_close_circle, c.red) },
                            onClick = {
                                context.startService(Intent(context, ScreenShareService::class.java).apply {
                                    action = ScreenShareService.ACTION_STOP
                                })
                            }
                        )
                    }
                    ScreenShareRole.VIEWING -> {
                        AppleListRow(
                            title = "Open Mac Screen Viewer",
                            subtitle = "Incoming live stream",
                            leading = { AppleIconBadge(R.drawable.ic_sax_monitor, c.indigo) },
                            trailing = { AppleChevron() },
                            onClick = {
                                context.startActivity(Intent(context, ScreenShareViewerActivity::class.java))
                            }
                        )
                    }
                    ScreenShareRole.IDLE -> {
                        AppleListRow(
                            title = "View Mac Screen",
                            subtitle = "Landscape • touch & keyboard control",
                            leading = { AppleIconBadge(R.drawable.ic_sax_monitor, c.blue) },
                            trailing = { AppleChevron() },
                            onClick = {
                                if (peers.isEmpty()) {
                                    Toast.makeText(context, "Connect your Mac first.", Toast.LENGTH_SHORT).show()
                                } else {
                                    graph.engine.sendScreenShareRequest()
                                    graph.setStatusMessage("Requesting Mac screen...")
                                }
                            }
                        )
                        AppleListDivider(startIndent = 57.dp)
                        AppleListRow(
                            title = "Share Screen to Mac",
                            subtitle = "Video & device audio via WebRTC",
                            leading = { AppleIconBadge(R.drawable.ic_sax_monitor, c.indigo) },
                            trailing = { AppleChevron() },
                            onClick = {
                                if (peers.isEmpty()) {
                                    Toast.makeText(context, "Connect your Mac first to share screen.", Toast.LENGTH_SHORT).show()
                                } else {
                                    val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE)
                                        as? MediaProjectionManager
                                    if (mgr != null) {
                                        mediaProjectionLauncher.launch(mgr.createScreenCaptureIntent())
                                    }
                                }
                            }
                        )
                    }
                }
                AppleListDivider(startIndent = 57.dp)
                AppleListRow(
                    title = "Remote Mouse, Media & Keys",
                    subtitle = "Trackpad, volume, playback & keyboard",
                    leading = { AppleIconBadge(R.drawable.ic_sax_monitor, c.indigo) },
                    trailing = { AppleChevron() },
                    onClick = {
                        context.startActivity(
                            Intent(context, com.beamlink.mobile.remote.RemoteControlActivity::class.java)
                        )
                    }
                )
                AppleListDivider(startIndent = 57.dp)
                AppleListRow(
                    title = "Remote Touch Control",
                    subtitle = if (touchControlEnabled) "Active" else "Off — Tap to enable",
                    leading = { AppleIconBadge(R.drawable.ic_sax_settings, if (touchControlEnabled) c.green else c.orange) },
                    trailing = { AppleChevron() },
                    onClick = {
                        runCatching {
                            context.startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        }
                    }
                )
            }
            AppleSectionFooter("Screen share pauses when either device sleeps or locks, and banking/DRM apps appear black by OS design.")
        }

        // Clipboard section
        item(key = "clipboard", contentType = "section") {
            AppleSectionHeader("Clipboard")
            AppleGroupedSection {
                AppleListRow(
                    title = "Get Latest from Mac",
                    subtitle = "Pull whatever you last copied on your Mac",
                    leading = { AppleIconBadge(R.drawable.ic_sax_clipboard_export, c.blue) },
                    trailing = { AppleChevron() },
                    onClick = {
                        if (peers.isEmpty()) {
                            Toast.makeText(context, "Connect your Mac first.", Toast.LENGTH_SHORT).show()
                        } else {
                            val ok = graph.engine.sendClipboardRequest()
                            val msg = if (ok) "Requesting Mac clipboard..." else "Not connected."
                            graph.setStatusMessage(msg)
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    }
                )
                AppleListDivider(startIndent = 57.dp)
                AppleListRow(
                    title = "Auto-Sync Clipboard",
                    leading = { AppleIconBadge(R.drawable.ic_sax_clipboard_export, c.green) },
                    trailing = {
                        AppleSwitch(
                            checked = prefs.autoSyncEnabled,
                            onCheckedChange = { graph.updatePreferences(prefs.copy(autoSyncEnabled = it)) }
                        )
                    }
                )
            }
            AppleSectionFooter(
                "Mac to Android syncs automatically. Use the Quick Settings tile or Share sheet to push from Android."
            )
        }

        if (!lastMessage.isNullOrBlank()) {
            item(key = "status_msg", contentType = "status") {
                Text(
                    text = lastMessage.orEmpty(),
                    color = c.secondaryLabel,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 32.dp, vertical = 10.dp)
                )
            }
        }

        // Active Transfers
        if (active.isNotEmpty()) {
            item(key = "active_transfers", contentType = "transfers") {
                AppleSectionHeader("Active Transfers")
                AppleGroupedSection {
                    active.forEachIndexed { index, record ->
                        val pct = (record.progress * 100f).toInt().coerceIn(0, 100)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = record.fileName,
                                        color = c.label,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${if (record.direction == TransferDirection.OUTGOING) "Sending" else "Receiving"} • $pct%",
                                        color = c.secondaryLabel,
                                        fontSize = 12.sp
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .clickable {
                                            context.startService(
                                                Intent(context, SyncForegroundService::class.java).apply {
                                                    action = SyncForegroundService.ACTION_CANCEL_TRANSFER
                                                    putExtra(SyncForegroundService.EXTRA_TRANSFER_ID, record.id)
                                                    putExtra(SyncForegroundService.EXTRA_DIRECTION, record.direction.name)
                                                }
                                            )
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_sax_close_circle),
                                        contentDescription = "Cancel",
                                        tint = c.secondaryLabel,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            LinearProgressIndicator(
                                progress = { record.progress },
                                color = c.blue,
                                trackColor = c.secondaryFill,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(CircleShape)
                            )
                        }
                        if (index < active.lastIndex) AppleListDivider()
                    }
                }
            }
        }

        // Recent Activity
        if (recent.isNotEmpty()) {
            item(key = "recent_header", contentType = "section_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    AppleSectionHeader("Recent")
                    Text(
                        text = "Clear",
                        color = c.blue,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .padding(end = 24.dp, top = 12.dp)
                            .clickable { graph.clearRecent() }
                    )
                }
            }
            val visibleRecent = if (showAllRecent) recent else recent.take(recentPageSize)
            val hasMoreRecent = recent.size > recentPageSize
            items(
                count = visibleRecent.size,
                key = { idx -> "recent_${visibleRecent[idx].id}" },
                contentType = { "recent_row" }
            ) { index ->
                val record = visibleRecent[index]
                val hasFile = !record.localUri.isNullOrBlank()
                val hasText = !record.textPreview.isNullOrBlank()
                val subtitle = remember(record.direction, record.totalBytes, record.textPreview) {
                    buildString {
                        append(if (record.direction == TransferDirection.OUTGOING) "Sent" else "Received")
                        if (record.totalBytes > 0L) {
                            append(" • ")
                            append(formatSize(record.totalBytes))
                        }
                        if (hasText) {
                            append(" • ")
                            append(record.textPreview.orEmpty().take(36))
                        }
                    }
                }
                val isFirst = index == 0
                val isLast = index == visibleRecent.lastIndex && !hasMoreRecent
                val shape = remember(isFirst, isLast) {
                    when {
                        isFirst && isLast -> RoundedCornerShape(12.dp)
                        isFirst -> RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)
                        isLast -> RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp)
                        else -> RoundedCornerShape(0.dp)
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .background(c.card, shape)
                ) {
                    AppleListRow(
                        title = record.fileName,
                        subtitle = subtitle,
                        leading = {
                            AppleIconBadge(
                                iconRes = if (hasFile) R.drawable.ic_sax_document_upload else R.drawable.ic_sax_clipboard_export,
                                backgroundColor = if (record.direction == TransferDirection.OUTGOING) c.blue else c.green
                            )
                        },
                        trailing = if (hasFile || hasText) ({ AppleChevron() }) else null,
                        onClick = if (hasFile || hasText) ({ openOrCopyRecent(context, record) }) else null
                    )
                    if (!isLast) AppleListDivider(startIndent = 57.dp)
                }
            }
            if (hasMoreRecent) {
                item(key = "recent_toggle", contentType = "recent_toggle") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .background(
                                c.card,
                                RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp)
                            )
                            .clickable { showAllRecent = !showAllRecent }
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (showAllRecent) "Show less" else "View more (${recent.size - recentPageSize})",
                            color = c.blue,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SetupChecklistRow(
    title: String,
    subtitle: String,
    @DrawableRes iconRes: Int,
    badgeColor: Color,
    actionLabel: String,
    onAction: () -> Unit
) {
    val c = AppleTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onAction)
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        AppleIconBadge(iconRes = iconRes, backgroundColor = badgeColor, size = 30.dp)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = title,
                color = c.label,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = subtitle,
                color = c.secondaryLabel,
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(c.blue)
                .padding(horizontal = 11.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = actionLabel,
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

private fun isNotificationsGranted(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    } else {
        true
    }
}

private fun isBatteryUnrestricted(context: Context): Boolean {
    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
    return pm.isIgnoringBatteryOptimizations(context.packageName)
}

@Composable
private fun QuickActionTile(
    title: String,
    subtitle: String,
    @DrawableRes iconRes: Int,
    badgeColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = AppleTheme.colors
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(c.card)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        AppleIconBadge(iconRes = iconRes, backgroundColor = badgeColor, size = 34.dp)
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = title,
                color = c.label,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
            Text(
                text = subtitle,
                color = c.secondaryLabel,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun openOrCopyRecent(context: Context, record: TransferRecord) {
    val rawUri = record.localUri
    if (!rawUri.isNullOrBlank()) {
        val uri = Uri.parse(rawUri)
        val isApk = record.fileName.endsWith(".apk", ignoreCase = true) ||
            record.mimeType.equals("application/vnd.android.package-archive", ignoreCase = true)
        val mime = if (isApk) "application/vnd.android.package-archive" else record.mimeType.ifBlank { "*/*" }

        if (isApk && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            Toast.makeText(context, "Allow BeamLink to install unknown apps, then tap again.", Toast.LENGTH_LONG).show()
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                        data = Uri.parse("package:${context.packageName}")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            }
            return
        }

        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val downloadsIntent = Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val samsungFilesIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(
                android.provider.DocumentsContract.buildRootUri(
                    "com.android.externalstorage.documents",
                    "primary"
                ),
                android.provider.DocumentsContract.Document.MIME_TYPE_DIR
            )
            setPackage("com.sec.android.app.myfiles")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val opened = runCatching {
            if (isApk) {
                context.startActivity(viewIntent)
            } else {
                val extras = mutableListOf<Intent>(downloadsIntent)
                if (samsungFilesIntent.resolveActivity(context.packageManager) != null) {
                    extras.add(samsungFilesIntent)
                }
                val chooser = Intent.createChooser(viewIntent, "Open ${record.fileName}").apply {
                    putExtra(Intent.EXTRA_INITIAL_INTENTS, extras.toTypedArray())
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(chooser)
            }
            true
        }.getOrDefault(false)

        if (!opened) {
            val openedFiles = runCatching {
                context.startActivity(
                    if (samsungFilesIntent.resolveActivity(context.packageManager) != null) {
                        samsungFilesIntent
                    } else {
                        downloadsIntent
                    }
                )
                true
            }.getOrDefault(false)
            Toast.makeText(
                context,
                if (openedFiles) "Saved in Downloads/BeamLink" else "Saved as ${record.fileName}",
                Toast.LENGTH_SHORT
            ).show()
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

private fun isAllFilesAccessGranted(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_EXTERNAL_STORAGE
        ) == PackageManager.PERMISSION_GRANTED
    }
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CameraMicTourDialog(
    filterMode: String? = null,
    onDismiss: () -> Unit,
    onSkip: () -> Unit
) {
    val c = AppleTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var step by remember(filterMode) { mutableStateOf(0) }
    data class TourStep(val mode: String, val iconRes: Int, val tint: Color, val title: String, val body: String, val caption: String)
    val allSteps = remember(c) {
        listOf(
            TourStep(
                mode = "mic",
                iconRes = R.drawable.ic_sax_settings,
                tint = c.blue,
                title = "Phone Mic as a Real Mac Mic",
                body = "On your Mac, open BeamLink › Pairing & Settings › Camera & Mic and click “Enable Mac Virtual Mic”. macOS will show a standard admin prompt saying it couldn't verify the script — enter your password once so “BeamLink Phone Mic” appears in Zoom, Google Meet, FaceTime, and Discord.",
                caption = "One-time Mac setup"
            ),
            TourStep(
                mode = "camera",
                iconRes = R.drawable.ic_sax_monitor,
                tint = c.indigo,
                title = "Phone Camera as a Mac Webcam",
                body = "On your Mac, open Pairing & Settings › Camera & Mic, click “Copy OBS URL”, add a Browser Source in OBS Studio (http://127.0.0.1:47470/), then press Start Virtual Camera — or use Pop-Out Clean Window.",
                caption = "Live video feed"
            ),
            TourStep(
                mode = "both",
                iconRes = R.drawable.ic_sax_element_plus,
                tint = c.green,
                title = "Cam + Mic, Camera, or Mic Only",
                body = "Use the separate mode buttons in either direction. Because non-root Android 15 blocks replacing the system camera inside WhatsApp or Meet, BeamLink registers “BeamLink Mac Camera” in Android's camera picker.",
                caption = "Flexible modes"
            )
        )
    }
    val steps = remember(allSteps, filterMode) {
        when (filterMode) {
            "mic" -> allSteps.filter { it.mode == "mic" }
            "camera" -> allSteps.filter { it.mode == "camera" }
            else -> allSteps
        }
    }
    val current = steps[step.coerceIn(0, steps.lastIndex)]

    ModalBottomSheet(
        onDismissRequest = onSkip,
        sheetState = sheetState,
        containerColor = c.card,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 6.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(CircleShape)
                    .background(c.secondaryFill)
            )
        },
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(top = 8.dp, bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(current.tint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = androidx.compose.ui.res.painterResource(id = current.iconRes),
                    contentDescription = null,
                    tint = current.tint,
                    modifier = Modifier.size(30.dp)
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = current.caption,
                color = current.tint,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = current.title,
                color = c.label,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = current.body,
                color = c.secondaryLabel,
                fontSize = 14.sp,
                lineHeight = 21.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )

            Spacer(modifier = Modifier.height(22.dp))

            if (steps.size > 1) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    steps.indices.forEach { idx ->
                        val isActive = idx == step
                        Box(
                            modifier = Modifier
                                .height(6.dp)
                                .size(width = if (isActive) 22.dp else 6.dp, height = 6.dp)
                                .clip(CircleShape)
                                .background(if (isActive) c.blue else c.secondaryFill)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(22.dp))
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(c.blue)
                    .clickable { if (step < steps.lastIndex) step++ else onDismiss() },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (step < steps.lastIndex) "Continue" else "Get Started",
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = if (step > 0) "Back" else "Not now",
                color = c.secondaryLabel,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { if (step > 0) step-- else onSkip() }
                    .padding(horizontal = 18.dp, vertical = 10.dp)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScreenShareLimitsSheet(
    onDismiss: () -> Unit
) {
    val c = AppleTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = c.card,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 6.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(CircleShape)
                    .background(c.secondaryFill)
            )
        },
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(top = 8.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Screen Share Limitations",
                    color = c.label,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "These restrictions are enforced by macOS and Android for security and power management.",
                    color = c.secondaryLabel,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("ON MAC", color = c.secondaryLabel, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                LimitBullet("Sleep", "Screen capture pauses when your Mac sleeps — wake it first.")
                LimitBullet("Locked screen", "Capture blanks and remote control is blocked until unlocked.")
                LimitBullet("Lid closed", "Display output stops unless an external or virtual display is active.")
            }

            AppleListDivider()

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("ON ANDROID", color = c.secondaryLabel, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                LimitBullet("Sleep & lock", "Sharing pauses when locked; remote touch is blocked on the lock screen.")
                LimitBullet("Protected apps", "Banking, passwords, Netflix, and view-once media appear black.")
                LimitBullet("Session prompt", "Android 14+ asks you to confirm “Start now” for each share.")
            }

            Spacer(modifier = Modifier.height(2.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(c.blue)
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Got It",
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun LimitBullet(title: String, detail: String) {
    val c = AppleTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, color = c.label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Text(detail, color = c.secondaryLabel, fontSize = 13.sp, lineHeight = 18.sp)
    }
}
