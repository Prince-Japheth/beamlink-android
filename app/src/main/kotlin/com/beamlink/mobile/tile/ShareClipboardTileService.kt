package com.beamlink.mobile.tile

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.beamlink.mobile.BeamLinkApplication
import com.beamlink.mobile.trampoline.ClipboardTrampolineActivity
import com.beamlink.protocol.model.ConnectionState

class ShareClipboardTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        val intent = Intent(this, ClipboardTrampolineActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val app = application as? BeamLinkApplication
        val state = app?.appGraph?.engine?.connectionState?.value
        val online = state == ConnectionState.CONNECTED || state == ConnectionState.LOCAL
        tile.state = if (online) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when (state) {
                ConnectionState.LOCAL -> "Local"
                ConnectionState.CONNECTED -> "Online"
                else -> "Offline"
            }
        }
        tile.updateTile()
    }
}

