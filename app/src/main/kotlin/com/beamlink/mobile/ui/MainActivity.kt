package com.beamlink.mobile.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import com.beamlink.mobile.BeamLinkApplication
import com.beamlink.mobile.BuildConfig
import com.beamlink.mobile.R
import com.beamlink.mobile.service.SyncForegroundService
import com.beamlink.mobile.ui.components.AppleTabBar
import com.beamlink.mobile.ui.components.AppleTabItem
import com.beamlink.mobile.ui.dashboard.DashboardScreen
import com.beamlink.mobile.ui.pairing.PairingScreen
import com.beamlink.mobile.ui.settings.SettingsScreen
import com.beamlink.mobile.ui.theme.AppleTheme
import com.beamlink.mobile.ui.theme.BeamLinkTheme

class MainActivity : ComponentActivity() {
    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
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
                val c = AppleTheme.colors
                var tab by remember { mutableIntStateOf(0) }
                val tabs = remember {
                    listOf(
                        AppleTabItem("Home", R.drawable.ic_sax_home),
                        AppleTabItem("Pair", R.drawable.ic_sax_scan),
                        AppleTabItem("Settings", R.drawable.ic_sax_settings)
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(c.background)
                        .statusBarsPadding()
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        when (tab) {
                            0 -> DashboardScreen(graph, onOpenPairing = { tab = 1 })
                            1 -> PairingScreen(graph)
                            else -> SettingsScreen(graph)
                        }
                    }
                    AppleTabBar(
                        items = tabs,
                        selectedIndex = tab,
                        onSelect = { tab = it },
                        modifier = Modifier.align(Alignment.BottomCenter)
                    )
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
