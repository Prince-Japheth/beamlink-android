package com.beamlink.mobile.ui.settings

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.beamlink.mobile.AppGraph
import com.beamlink.mobile.R
import com.beamlink.mobile.screenshare.BeamLinkAccessibilityService
import com.beamlink.mobile.service.BackgroundClipboardWatcher
import com.beamlink.mobile.ui.components.AppleChevron
import com.beamlink.mobile.ui.components.AppleGroupedSection
import com.beamlink.mobile.ui.components.AppleIconBadge
import com.beamlink.mobile.ui.components.AppleLargeTitleHeader
import com.beamlink.mobile.ui.components.AppleListDivider
import com.beamlink.mobile.ui.components.AppleListRow
import com.beamlink.mobile.ui.components.AppleSectionFooter
import com.beamlink.mobile.ui.components.AppleSectionHeader
import com.beamlink.mobile.ui.components.AppleSwitch
import com.beamlink.mobile.ui.components.AppleTextFieldRow
import com.beamlink.mobile.ui.theme.AppleTheme

@Composable
fun SettingsScreen(graph: AppGraph) {
    val context = LocalContext.current
    val c = AppleTheme.colors
    val cfg by graph.supabaseConfig.collectAsState()
    val prefs by graph.preferences.collectAsState()

    var urlText by remember(cfg.supabaseUrl) { mutableStateOf(cfg.supabaseUrl) }
    var keyText by remember(cfg.publishableKey) { mutableStateOf(cfg.publishableKey) }
    var turnUrl by remember(prefs.turnUrl) { mutableStateOf(prefs.turnUrl) }
    var turnUser by remember(prefs.turnUsername) { mutableStateOf(prefs.turnUsername) }
    var turnPass by remember(prefs.turnPassword) { mutableStateOf(prefs.turnPassword) }
    var savedMsg by remember { mutableStateOf<String?>(null) }

    val hasReadLogs = BackgroundClipboardWatcher.hasReadLogs(context)
    val hasOverlay = Settings.canDrawOverlays(context)
    val powerManager = remember {
        context.getSystemService(android.content.Context.POWER_SERVICE) as? android.os.PowerManager
    }
    var ignoringBattery by remember {
        mutableStateOf(powerManager?.isIgnoringBatteryOptimizations(context.packageName) == true)
    }
    var hasCallSmsPerms by remember {
        mutableStateOf(com.beamlink.mobile.telephony.PhoneAndSmsController.hasAllPermissions(context))
    }
    val callSmsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        hasCallSmsPerms = com.beamlink.mobile.telephony.PhoneAndSmsController.hasAllPermissions(context)
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    var touchControlEnabled by remember { mutableStateOf(BeamLinkAccessibilityService.isEnabled) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                touchControlEnabled = BeamLinkAccessibilityService.isEnabled
                ignoringBattery = powerManager?.isIgnoringBatteryOptimizations(context.packageName) == true
                hasCallSmsPerms = com.beamlink.mobile.telephony.PhoneAndSmsController.hasAllPermissions(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
            graph.updatePreferences(prefs.copy(downloadsFolderUri = uri.toString()))
        }
    }

    val folderLabel = remember(prefs.downloadsFolderUri) {
        if (prefs.downloadsFolderUri.isBlank()) {
            "Downloads/BeamLink (Default)"
        } else {
            runCatching {
                DocumentsContract.getTreeDocumentId(Uri.parse(prefs.downloadsFolderUri))
                    .substringAfter(':')
                    .ifBlank { "Custom Folder" }
            }.getOrDefault("Custom Folder")
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.background)
            .verticalScroll(rememberScrollState())
            .padding(bottom = 104.dp)
    ) {
        AppleLargeTitleHeader(title = "Settings")

        // Supabase Relay
        AppleSectionHeader("Supabase Relay")
        AppleGroupedSection {
            AppleTextFieldRow(
                label = "URL",
                value = urlText,
                onValueChange = { urlText = it },
                placeholder = "https://...supabase.co"
            )
            AppleListDivider()
            AppleTextFieldRow(
                label = "Key",
                value = keyText,
                onValueChange = { keyText = it },
                placeholder = "sb_publishable_...",
                isPassword = true
            )
            AppleListDivider()
            AppleListRow(
                title = "Save & Reconnect",
                titleColor = c.blue,
                onClick = {
                    val ok = graph.updateSupabaseConfig(urlText, keyText)
                    savedMsg = if (ok) "Saved & reconnecting." else "Invalid Supabase URL or key."
                }
            )
        }
        if (!savedMsg.isNullOrBlank()) {
            AppleSectionFooter(savedMsg.orEmpty())
        }

        // Clipboard & Media
        AppleSectionHeader("Clipboard & Media")
        AppleGroupedSection {
            AppleListRow(
                title = "Auto-Sync Clipboard",
                leading = { AppleIconBadge(R.drawable.ic_sax_clipboard_export, c.blue) },
                trailing = {
                    AppleSwitch(
                        checked = prefs.autoSyncEnabled,
                        onCheckedChange = { graph.updatePreferences(prefs.copy(autoSyncEnabled = it)) }
                    )
                }
            )
            AppleListDivider(startIndent = 57.dp)
            AppleListRow(
                title = "Sync Text",
                leading = { AppleIconBadge(R.drawable.ic_sax_home, c.orange) },
                trailing = {
                    AppleSwitch(
                        checked = prefs.syncText,
                        onCheckedChange = { graph.updatePreferences(prefs.copy(syncText = it)) }
                    )
                }
            )
            AppleListDivider(startIndent = 57.dp)
            AppleListRow(
                title = "Save Media to Gallery",
                leading = { AppleIconBadge(R.drawable.ic_sax_document_upload, c.green) },
                trailing = {
                    AppleSwitch(
                        checked = prefs.autoSaveToMediaStore,
                        onCheckedChange = { graph.updatePreferences(prefs.copy(autoSaveToMediaStore = it)) }
                    )
                }
            )
            AppleListDivider(startIndent = 57.dp)
            AppleListRow(
                title = "Sync Notifications",
                subtitle = if (com.beamlink.mobile.service.BeamLinkNotificationListener.isAccessGranted(context)) {
                    "Mirror phone notifications to Mac"
                } else {
                    "Requires Notification Access permission"
                },
                leading = { AppleIconBadge(R.drawable.ic_sax_notification, c.red) },
                trailing = {
                    AppleSwitch(
                        checked = prefs.syncNotifications,
                        onCheckedChange = { enabled ->
                            graph.updatePreferences(prefs.copy(syncNotifications = enabled))
                            if (enabled && !com.beamlink.mobile.service.BeamLinkNotificationListener.isAccessGranted(context)) {
                                runCatching {
                                    context.startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                                }
                            }
                        }
                    )
                }
            )
        }

        // Storage
        AppleSectionHeader("Storage")
        AppleGroupedSection {
            AppleListRow(
                title = "Downloads Folder",
                subtitle = folderLabel,
                leading = { AppleIconBadge(R.drawable.ic_sax_folder_open, c.blue) },
                trailing = { AppleChevron() },
                onClick = { folderPicker.launch(null) }
            )
            if (prefs.downloadsFolderUri.isNotBlank()) {
                AppleListDivider(startIndent = 57.dp)
                AppleListRow(
                    title = "Reset to Default",
                    titleColor = c.red,
                    onClick = { graph.updatePreferences(prefs.copy(downloadsFolderUri = "")) }
                )
            }
        }
        AppleSectionFooter("Choose where received files, photos, and videos are saved.")

        // Screen Share TURN Relay (Optional)
        AppleSectionHeader("Screen Share Relay (Optional)")
        AppleGroupedSection {
            AppleTextFieldRow(
                label = "TURN URL",
                value = turnUrl,
                onValueChange = { turnUrl = it; graph.updatePreferences(prefs.copy(turnUrl = it)) },
                placeholder = "turn:host:3478"
            )
            AppleListDivider()
            AppleTextFieldRow(
                label = "Username",
                value = turnUser,
                onValueChange = { turnUser = it; graph.updatePreferences(prefs.copy(turnUsername = it)) },
                placeholder = "Optional"
            )
            AppleListDivider()
            AppleTextFieldRow(
                label = "Password",
                value = turnPass,
                onValueChange = { turnPass = it; graph.updatePreferences(prefs.copy(turnPassword = it)) },
                placeholder = "Optional",
                isPassword = true
            )
        }
        AppleSectionFooter("Direct peer-to-peer STUN is used by default. Add TURN credentials only if cellular networks block direct connections.")

        // Permissions & Control
        AppleSectionHeader("Permissions & Control")
        AppleGroupedSection {
            AppleListRow(
                title = "Keep Running in Background",
                subtitle = if (ignoringBattery) "Unrestricted battery" else "Tap to disable battery optimization",
                trailing = {
                    Text(
                        text = if (ignoringBattery) "On" else "Optimize",
                        color = if (ignoringBattery) c.green else c.orange,
                        fontSize = 15.sp
                    )
                },
                onClick = {
                    runCatching {
                        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                            data = Uri.parse("package:${context.packageName}")
                        }
                        context.startActivity(intent)
                    }.onFailure {
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                        }
                    }
                }
            )
            AppleListDivider()
            AppleListRow(
                title = "Remote Touch Control",
                subtitle = if (touchControlEnabled) "Active" else "Off — Tap to enable in Accessibility",
                trailing = {
                    Text(
                        text = if (touchControlEnabled) "Active" else "Off",
                        color = if (touchControlEnabled) c.green else c.orange,
                        fontSize = 15.sp
                    )
                },
                onClick = {
                    runCatching {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    }
                }
            )
            AppleListDivider()
            AppleListRow(
                title = "Calls & SMS Sync",
                subtitle = if (hasCallSmsPerms) "Active" else "Tap to allow incoming calls & SMS on Mac",
                trailing = {
                    Text(
                        text = if (hasCallSmsPerms) "On" else "Grant",
                        color = if (hasCallSmsPerms) c.green else c.orange,
                        fontSize = 15.sp
                    )
                },
                onClick = {
                    callSmsLauncher.launch(com.beamlink.mobile.telephony.PhoneAndSmsController.requiredPermissions)
                }
            )
            AppleListDivider()
            AppleListRow(
                title = "READ_LOGS",
                trailing = {
                    Text(
                        text = if (hasReadLogs) "Granted" else "Off",
                        color = if (hasReadLogs) c.green else c.secondaryLabel,
                        fontSize = 15.sp
                    )
                }
            )
            AppleListDivider()
            AppleListRow(
                title = "Display Over Apps",
                trailing = {
                    Text(
                        text = if (hasOverlay) "Granted" else "Off",
                        color = if (hasOverlay) c.green else c.secondaryLabel,
                        fontSize = 15.sp
                    )
                }
            )
        }
        AppleSectionFooter(
            "Android 15 restricts background clipboard reads. For unattended sync via ADB, run:"
        )
        Text(
            text = "adb shell pm grant com.beamlink.mobile android.permission.READ_LOGS\n" +
                "adb shell appops set com.beamlink.mobile SYSTEM_ALERT_WINDOW allow",
            color = c.tertiaryLabel,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.padding(horizontal = 32.dp, vertical = 6.dp)
        )
    }
}
