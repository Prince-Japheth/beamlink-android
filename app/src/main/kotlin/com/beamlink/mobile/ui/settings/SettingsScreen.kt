package com.beamlink.mobile.ui.settings

import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.beamlink.mobile.AppGraph
import com.beamlink.mobile.service.BackgroundClipboardWatcher

@Composable
fun SettingsScreen(graph: AppGraph) {
    val context = LocalContext.current
    val cfg by graph.supabaseConfig.collectAsState()
    val prefs by graph.preferences.collectAsState()

    var urlText by remember(cfg.supabaseUrl) { mutableStateOf(cfg.supabaseUrl) }
    var keyText by remember(cfg.publishableKey) { mutableStateOf(cfg.publishableKey) }
    var savedMsg by remember { mutableStateOf<String?>(null) }

    val hasReadLogs = BackgroundClipboardWatcher.hasReadLogs(context)
    val hasOverlay = Settings.canDrawOverlays(context)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Settings", style = MaterialTheme.typography.titleLarge)

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Supabase Realtime Relay", style = MaterialTheme.typography.titleSmall)
                OutlinedTextField(
                    value = urlText,
                    onValueChange = { urlText = it },
                    label = { Text("Project URL (https://...)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = keyText,
                    onValueChange = { keyText = it },
                    label = { Text("Publishable Key") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                Button(onClick = {
                    val ok = graph.updateSupabaseConfig(urlText, keyText)
                    savedMsg = if (ok) "Saved & reconnecting." else "Invalid Supabase URL or key."
                }) {
                    Text("Save & Reconnect")
                }
                if (!savedMsg.isNullOrBlank()) {
                    Text(savedMsg.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Sync Preferences", style = MaterialTheme.typography.titleSmall)
                ToggleRow("Auto-sync clipboard", prefs.autoSyncEnabled) {
                    graph.updatePreferences(prefs.copy(autoSyncEnabled = it))
                }
                ToggleRow("Sync text", prefs.syncText) {
                    graph.updatePreferences(prefs.copy(syncText = it))
                }
                ToggleRow("Auto-save received media to Gallery/Downloads", prefs.autoSaveToMediaStore) {
                    graph.updatePreferences(prefs.copy(autoSaveToMediaStore = it))
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Screen Share TURN Relay (Optional)", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Uses free STUN direct P2P by default. Add TURN credentials only if cellular networks block direct connections.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                var turnUrl by remember(prefs.turnUrl) { mutableStateOf(prefs.turnUrl) }
                var turnUser by remember(prefs.turnUsername) { mutableStateOf(prefs.turnUsername) }
                var turnPass by remember(prefs.turnPassword) { mutableStateOf(prefs.turnPassword) }
                OutlinedTextField(
                    value = turnUrl,
                    onValueChange = { turnUrl = it; graph.updatePreferences(prefs.copy(turnUrl = it)) },
                    label = { Text("TURN URL (turn:host:3478)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = turnUser,
                    onValueChange = { turnUser = it; graph.updatePreferences(prefs.copy(turnUsername = it)) },
                    label = { Text("TURN Username") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = turnPass,
                    onValueChange = { turnPass = it; graph.updatePreferences(prefs.copy(turnPassword = it)) },
                    label = { Text("TURN Password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Background Android → Mac Auto-Sync (Optional)", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Android 15 restricts background clipboard reads. By default use the Quick Settings tile or Share sheet. For experimental unattended background sync (same as KDE Connect), run via ADB:",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "adb shell pm grant com.beamlink.mobile android.permission.READ_LOGS\n" +
                        "adb shell appops set com.beamlink.mobile SYSTEM_ALERT_WINDOW allow",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    "Status: READ_LOGS=${if (hasReadLogs) "granted" else "off"} • Overlay=${if (hasOverlay) "granted" else "off"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

