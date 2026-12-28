package com.kdeonline.mobile.trampoline

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import com.kdeonline.androidcore.clipboard.CapturedClipboard
import com.kdeonline.mobile.KDEOnlineApplication
import com.kdeonline.mobile.service.SyncForegroundService
import com.kdeonline.protocol.model.TransferKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Brief translucent Activity so Android 15 grants input focus for reading the
 * primary clipboard — including Samsung One UI screenshot content:// URIs.
 * Copies any URI stream into private cache BEFORE calling finish()!
 */
class ClipboardTrampolineActivity : Activity() {
    private var handled = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SyncForegroundService.start(this)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || handled) return
        handled = true

        val graph = (application as KDEOnlineApplication).appGraph
        graph.scope.launch(Dispatchers.IO) {
            val captured = graph.clipboardReader.capturePrimaryClip()
            when (captured) {
                is CapturedClipboard.Text -> {
                    val serviceIntent = Intent(this@ClipboardTrampolineActivity, SyncForegroundService::class.java).apply {
                        action = SyncForegroundService.ACTION_SEND_TEXT
                        putExtra(SyncForegroundService.EXTRA_TEXT, captured.text)
                        putExtra(SyncForegroundService.EXTRA_FORCE_NOTIFY, true)
                    }
                    startForegroundCompat(serviceIntent)
                    showToastAndFinish("Sent clipboard text to Mac")
                }
                is CapturedClipboard.Media -> {
                    val s = captured.staged
                    val serviceIntent = Intent(this@ClipboardTrampolineActivity, SyncForegroundService::class.java).apply {
                        action = SyncForegroundService.ACTION_SEND_STAGED_FILE
                        putExtra(SyncForegroundService.EXTRA_FILE_PATH, s.file.absolutePath)
                        putExtra(SyncForegroundService.EXTRA_FILE_NAME, s.fileName)
                        putExtra(SyncForegroundService.EXTRA_MIME_TYPE, s.mimeType)
                        putExtra(SyncForegroundService.EXTRA_PUT_IN_CLIPBOARD, true)
                        putExtra(
                            SyncForegroundService.EXTRA_KIND,
                            if (s.mimeType.startsWith("image/")) TransferKind.CLIPBOARD_IMAGE.name else TransferKind.CLIPBOARD_FILE.name
                        )
                    }
                    startForegroundCompat(serviceIntent)
                    showToastAndFinish("Sending ${s.fileName} to Mac clipboard...")
                }
                CapturedClipboard.Empty -> showToastAndFinish("Clipboard is empty")
            }
        }
    }

    private fun startForegroundCompat(intent: Intent) {
        startForegroundService(intent)
    }

    private suspend fun showToastAndFinish(message: String) {
        withContext(Dispatchers.Main) {
            Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
            finish()
            overridePendingTransition(0, 0)
        }
    }
}

