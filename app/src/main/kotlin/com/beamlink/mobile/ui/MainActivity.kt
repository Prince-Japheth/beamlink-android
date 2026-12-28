package com.beamlink.mobile.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.core.content.ContextCompat
import com.beamlink.mobile.BeamLinkApplication
import com.beamlink.mobile.BuildConfig
import com.beamlink.mobile.R
import com.beamlink.mobile.service.SyncForegroundService
import com.beamlink.mobile.ui.dashboard.DashboardScreen
import com.beamlink.mobile.ui.pairing.PairingScreen
import com.beamlink.mobile.ui.settings.SettingsScreen
import com.beamlink.mobile.ui.theme.BeamLinkTheme

class MainActivity : ComponentActivity() {
    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val graph = (application as BeamLinkApplication).appGraph

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        handleDebugPairingIntent(intent, graph)
        com.beamlink.mobile.season.SeasonIcon.update(applicationContext)
        SyncForegroundService.start(this)

        setContent {
            BeamLinkTheme {
                var tab by remember { mutableIntStateOf(0) }
                Scaffold(
                    bottomBar = {
                        NavigationBar {
                            NavigationBarItem(
                                selected = tab == 0,
                                onClick = { tab = 0 },
                                icon = { Icon(painterResource(R.drawable.ic_sax_home), contentDescription = null) },
                                label = { Text("Home") }
                            )
                            NavigationBarItem(
                                selected = tab == 1,
                                onClick = { tab = 1 },
                                icon = { Icon(painterResource(R.drawable.ic_sax_scan), contentDescription = null) },
                                label = { Text("Pair") }
                            )
                            NavigationBarItem(
                                selected = tab == 2,
                                onClick = { tab = 2 },
                                icon = { Icon(painterResource(R.drawable.ic_sax_settings), contentDescription = null) },
                                label = { Text("Settings") }
                            )
                        }
                    }
                ) { padding ->
                    Box(modifier = Modifier.padding(padding)) {
                        when (tab) {
                            0 -> DashboardScreen(graph, onOpenPairing = { tab = 1 })
                            1 -> PairingScreen(graph)
                            else -> SettingsScreen(graph)
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        SyncForegroundService.clearAlertNotifications(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val graph = (application as BeamLinkApplication).appGraph
        handleDebugPairingIntent(intent, graph)
    }

    private fun handleDebugPairingIntent(intent: Intent?, graph: com.beamlink.mobile.AppGraph) {
        if (!BuildConfig.DEBUG || intent == null) return
        val debugCode = intent.getStringExtra("pair_code")
        if (!debugCode.isNullOrBlank()) {
            graph.applyPairingCode(debugCode)
        }
        val debugFilePath = intent.getStringExtra("debug_send_file")
        if (!debugFilePath.isNullOrBlank()) {
            val file = java.io.File(debugFilePath)
            if (file.isFile && file.canonicalPath.startsWith(cacheDir.canonicalPath)) {
                startForegroundService(
                    Intent(this, SyncForegroundService::class.java).apply {
                        action = SyncForegroundService.ACTION_SEND_STAGED_FILE
                        putExtra(SyncForegroundService.EXTRA_FILE_PATH, file.absolutePath)
                        putExtra(SyncForegroundService.EXTRA_FILE_NAME, file.name)
                        putExtra(SyncForegroundService.EXTRA_MIME_TYPE, intent.getStringExtra("debug_mime") ?: "image/png")
                        putExtra(SyncForegroundService.EXTRA_KIND, com.beamlink.protocol.model.TransferKind.CLIPBOARD_IMAGE.name)
                        putExtra(SyncForegroundService.EXTRA_PUT_IN_CLIPBOARD, true)
                    }
                )
            }
        }
    }
}

