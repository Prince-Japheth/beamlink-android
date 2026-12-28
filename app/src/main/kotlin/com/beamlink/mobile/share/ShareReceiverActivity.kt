package com.kdeonline.mobile.share

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import com.kdeonline.mobile.KDEOnlineApplication
import com.kdeonline.mobile.service.SyncForegroundService
import com.kdeonline.protocol.model.TransferKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Android Share Sheet receiver. Supports text, single media/files (ACTION_SEND),
 * and multiple media/files (ACTION_SEND_MULTIPLE) and puts them on the Mac clipboard.
 */
class ShareReceiverActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SyncForegroundService.start(this)

        val graph = (application as KDEOnlineApplication).appGraph
        val incomingIntent = intent ?: run {
            finish()
            return
        }

        graph.scope.launch(Dispatchers.IO) {
            when (incomingIntent.action) {
                Intent.ACTION_SEND -> handleSingleSend(incomingIntent, graph)
                Intent.ACTION_SEND_MULTIPLE -> handleMultipleSend(incomingIntent, graph)
                else -> showToastAndFinish("Unsupported share action")
            }
        }
    }

    private suspend fun handleSingleSend(intent: Intent, graph: com.kdeonline.mobile.AppGraph) {
        val streamUri = getParcelableUri(intent, Intent.EXTRA_STREAM)
            ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
        val sharedText = if (streamUri == null) {
            intent.getStringExtra(Intent.EXTRA_TEXT)
                ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
        } else null
        val mime = intent.type ?: "application/octet-stream"

        if (streamUri != null) {
            Log.i("KDEOnlineShare", "Staging shared stream mime=$mime")
            val staged = graph.storage.stageUri(streamUri, mimeHint = mime)
            if (staged == null) {
                Log.w("KDEOnlineShare", "Failed to stage shared stream")
                showToastAndFinish("Could not read shared file")
                return
            }
            Log.i("KDEOnlineShare", "Staged ${staged.sizeBytes} bytes (${staged.mimeType})")
            val kind = if (staged.mimeType.startsWith("image/")) {
                TransferKind.CLIPBOARD_IMAGE
            } else {
                TransferKind.SHARE_MEDIA
            }
            startForegroundService(
                Intent(this, SyncForegroundService::class.java).apply {
                    action = SyncForegroundService.ACTION_SEND_STAGED_FILE
                    putExtra(SyncForegroundService.EXTRA_FILE_PATH, staged.file.absolutePath)
                    putExtra(SyncForegroundService.EXTRA_FILE_NAME, staged.fileName)
                    putExtra(SyncForegroundService.EXTRA_MIME_TYPE, staged.mimeType)
                    putExtra(SyncForegroundService.EXTRA_PUT_IN_CLIPBOARD, true)
                    putExtra(SyncForegroundService.EXTRA_KIND, kind.name)
                }
            )
            showToastAndFinish("Sending ${staged.fileName} to Mac clipboard...")
        } else if (!sharedText.isNullOrBlank()) {
            startForegroundService(
                Intent(this, SyncForegroundService::class.java).apply {
                    action = SyncForegroundService.ACTION_SEND_TEXT
                    putExtra(SyncForegroundService.EXTRA_TEXT, sharedText)
                    putExtra(SyncForegroundService.EXTRA_FORCE_NOTIFY, true)
                }
            )
            showToastAndFinish("Sent to Mac clipboard")
        } else {
            showToastAndFinish("Nothing to share")
        }
    }

    private suspend fun handleMultipleSend(intent: Intent, graph: com.kdeonline.mobile.AppGraph) {
        val uris = getParcelableUriList(intent, Intent.EXTRA_STREAM)
        if (uris.isEmpty()) {
            showToastAndFinish("No files selected")
            return
        }
        val mime = intent.type
        var queued = 0
        for (uri in uris) {
            val staged = graph.storage.stageUri(uri, mimeHint = mime) ?: continue
            startForegroundService(
                Intent(this, SyncForegroundService::class.java).apply {
                    action = SyncForegroundService.ACTION_SEND_STAGED_FILE
                    putExtra(SyncForegroundService.EXTRA_FILE_PATH, staged.file.absolutePath)
                    putExtra(SyncForegroundService.EXTRA_FILE_NAME, staged.fileName)
                    putExtra(SyncForegroundService.EXTRA_MIME_TYPE, staged.mimeType)
                    putExtra(SyncForegroundService.EXTRA_PUT_IN_CLIPBOARD, queued == 0)
                    putExtra(SyncForegroundService.EXTRA_KIND, TransferKind.SHARE_MEDIA.name)
                }
            )
            queued++
        }
        showToastAndFinish(if (queued > 0) "Sending $queued item(s) to Mac..." else "Failed to read shared items")
    }

    private fun getParcelableUri(intent: Intent, key: String): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(key, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(key)
        }
    }

    private fun getParcelableUriList(intent: Intent, key: String): List<Uri> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(key, Uri::class.java) ?: emptyList()
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableArrayListExtra<Uri>(key) ?: emptyList()
        }
    }

    private suspend fun showToastAndFinish(message: String) {
        withContext(Dispatchers.Main) {
            Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
            finish()
            overridePendingTransition(0, 0)
        }
    }
}

