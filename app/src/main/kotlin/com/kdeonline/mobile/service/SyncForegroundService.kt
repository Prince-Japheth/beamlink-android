package com.kdeonline.mobile.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.kdeonline.mobile.AppGraph
import com.kdeonline.mobile.KDEOnlineApplication
import com.kdeonline.mobile.R
import com.kdeonline.mobile.trampoline.ClipboardTrampolineActivity
import com.kdeonline.mobile.ui.MainActivity
import com.kdeonline.protocol.model.ConnectionState
import com.kdeonline.protocol.model.TransferDirection
import com.kdeonline.protocol.model.TransferKind
import com.kdeonline.protocol.model.TransferRecord
import com.kdeonline.protocol.model.TransferStatus
import com.kdeonline.realtime.engine.SyncEvent
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

class SyncForegroundService : Service() {
    private val graph: AppGraph by lazy { (application as KDEOnlineApplication).appGraph }
    private var collectJobs = mutableListOf<Job>()
    private var watcher: BackgroundClipboardWatcher? = null

    override fun onCreate() {
        super.onCreate()
        createChannels()
        startForegroundCompat(buildStatusNotification("Connecting to Supabase Realtime..."))

        collectJobs += graph.scope.launch {
            graph.engine.connectionState.collect { state ->
                val text = when (state) {
                    ConnectionState.CONNECTED -> {
                        val count = graph.engine.peers.value.size
                        if (count > 0) "Connected • $count device online" else "Connected • Waiting for Mac"
                    }
                    else -> state.label
                }
                updateNotification(NOTIFICATION_ID_STATUS, buildStatusNotification(text))
            }
        }
        collectJobs += graph.scope.launch {
            graph.engine.peers.collect { peers ->
                val state = graph.engine.connectionState.value
                val text = if (state == ConnectionState.CONNECTED && peers.isNotEmpty()) {
                    "Connected to ${peers.first().name}"
                } else {
                    state.label
                }
                updateNotification(NOTIFICATION_ID_STATUS, buildStatusNotification(text))
            }
        }
        collectJobs += graph.scope.launch {
            graph.engine.events.collect { handleSyncEvent(it) }
        }

        graph.startEngineIfReady()

        watcher = BackgroundClipboardWatcher(this) {
            val intent = Intent(this, ClipboardTrampolineActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            runCatching { startActivity(intent) }
        }.also { it.startIfPermitted() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_SEND_TEXT -> {
                val text = intent.getStringExtra(EXTRA_TEXT)
                val forceNotify = intent.getBooleanExtra(EXTRA_FORCE_NOTIFY, true)
                if (!text.isNullOrEmpty()) {
                    graph.scope.launch {
                        val ok = graph.engine.sendClipboardText(text, forceNotify = forceNotify)
                        graph.setStatusMessage(if (ok) "Sent text to Mac clipboard." else "Mac offline or send failed.")
                    }
                }
            }
            ACTION_SEND_STAGED_FILE -> {
                val path = intent.getStringExtra(EXTRA_FILE_PATH)
                val fileName = intent.getStringExtra(EXTRA_FILE_NAME) ?: "shared_file"
                val mimeType = intent.getStringExtra(EXTRA_MIME_TYPE) ?: "application/octet-stream"
                val putInClipboard = intent.getBooleanExtra(EXTRA_PUT_IN_CLIPBOARD, true)
                val kindName = intent.getStringExtra(EXTRA_KIND)
                val kind = runCatching { TransferKind.valueOf(kindName ?: "") }.getOrDefault(TransferKind.SHARE_MEDIA)
                if (!path.isNullOrBlank()) {
                    val file = File(path)
                    if (file.isFile) {
                        graph.scope.launch {
                            runCatching {
                                graph.engine.sendFile(
                                    file = file,
                                    kind = kind,
                                    fileName = fileName,
                                    mimeType = mimeType,
                                    putInClipboard = putInClipboard,
                                    deleteWhenFinished = true
                                )
                            }.onFailure {
                                graph.setStatusMessage("Send failed: ${it.message}")
                            }
                        }
                    }
                }
            }
            ACTION_PING -> {
                graph.scope.launch {
                    val ok = graph.engine.sendPing()
                    graph.setStatusMessage(if (ok) "Ping sent!" else "Not connected.")
                }
            }
            ACTION_RECONNECT -> graph.startEngineIfReady()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        watcher?.stop()
        collectJobs.forEach { it.cancel() }
        collectJobs.clear()
        graph.networkObserver.stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun handleSyncEvent(event: SyncEvent) {
        when (event) {
            is SyncEvent.PingReceived -> showAlertNotification(
                id = NOTIFICATION_ID_PING,
                title = "Ping from ${event.from}",
                body = event.message,
                highPriority = true
            )
            is SyncEvent.PongReceived -> graph.setStatusMessage("${event.from}: ${event.message}")
            is SyncEvent.ClipboardTextReceived -> {
                val prefs = graph.preferences.value
                if ((prefs.autoSyncEnabled && prefs.syncText) || event.forceNotify) {
                    graph.clipboardWriter.writeText(event.text, event.hash)
                    graph.appendRecent(
                        TransferRecord(
                            id = UUID.randomUUID().toString(),
                            direction = TransferDirection.INCOMING,
                            kind = TransferKind.CLIPBOARD_TEXT_LARGE,
                            fileName = "Clipboard Text",
                            mimeType = "text/plain",
                            totalBytes = event.text.toByteArray(Charsets.UTF_8).size.toLong(),
                            transferredBytes = event.text.toByteArray(Charsets.UTF_8).size.toLong(),
                            status = TransferStatus.Completed,
                            textPreview = event.text
                        )
                    )
                    graph.setStatusMessage("Copied text from ${event.from}.")
                    if (event.forceNotify) {
                        showAlertNotification(
                            id = NOTIFICATION_ID_CLIP,
                            title = "Clipboard from ${event.from}",
                            body = event.text.take(120),
                            highPriority = false
                        )
                    }
                }
            }
            is SyncEvent.TransferStarted -> graph.upsertActiveTransfer(event.record)
            is SyncEvent.TransferProgress -> graph.updateTransferProgress(event.id, event.bytes)
            is SyncEvent.TransferCompleted -> {
                val completed = event.completed
                graph.removeActiveTransfer(completed.transferId)
                val prefs = graph.preferences.value
                var preview: String? = null
                var localUri: String? = null
                if (completed.kind == TransferKind.CLIPBOARD_TEXT_LARGE) {
                    val text = runCatching { completed.file.readText(Charsets.UTF_8) }.getOrNull()
                    if (text != null) {
                        graph.clipboardWriter.writeText(text)
                        preview = text
                    }
                } else if (completed.putInClipboard) {
                    localUri = graph.clipboardWriter.writeFile(
                        file = completed.file,
                        fileName = completed.fileName,
                        mimeType = completed.mimeType,
                        saveToMediaStore = prefs.autoSaveToMediaStore
                    ).toString()
                } else if (prefs.autoSaveToMediaStore) {
                    localUri = graph.storage.saveToPublicStorage(
                        completed.file,
                        completed.fileName,
                        completed.mimeType
                    )?.toString()
                }
                graph.appendRecent(
                    TransferRecord(
                        id = completed.transferId,
                        direction = TransferDirection.INCOMING,
                        kind = completed.kind,
                        fileName = completed.fileName,
                        mimeType = completed.mimeType,
                        totalBytes = completed.totalBytes,
                        transferredBytes = completed.totalBytes,
                        status = TransferStatus.Completed,
                        localUri = localUri,
                        textPreview = preview
                    )
                )
                graph.setStatusMessage("Received ${completed.fileName} from ${event.from}.")
                showAlertNotification(
                    id = NOTIFICATION_ID_TRANSFER,
                    title = "Received from ${event.from}",
                    body = completed.fileName,
                    highPriority = false
                )
            }
            is SyncEvent.OutgoingCompleted -> {
                val finished = graph.removeActiveTransfer(event.id) ?: return
                graph.appendRecent(
                    finished.copy(
                        transferredBytes = finished.totalBytes,
                        status = TransferStatus.Completed
                    )
                )
                graph.setStatusMessage("Sent ${finished.fileName} to Mac.")
            }
            is SyncEvent.TransferFailed -> {
                graph.removeActiveTransfer(event.id)
                graph.setStatusMessage("Transfer failed: ${event.reason}")
            }
            is SyncEvent.StatusError -> graph.setStatusMessage(event.message)
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID_STATUS,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING
            )
        } else {
            startForeground(NOTIFICATION_ID_STATUS, notification)
        }
    }

    private fun buildStatusNotification(statusText: String): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val sendClipboard = PendingIntent.getActivity(
            this,
            2,
            Intent(this, ClipboardTrampolineActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_STATUS)
            .setSmallIcon(R.drawable.ic_tile_clipboard)
            .setContentTitle("KDE Online")
            .setContentText(statusText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp)
            .addAction(R.drawable.ic_tile_clipboard, "Send Clipboard", sendClipboard)
            .build()
    }

    private fun showAlertNotification(id: Int, title: String, body: String, highPriority: Boolean) {
        val channel = if (highPriority) CHANNEL_ALERTS else CHANNEL_TRANSFERS
        val notification = NotificationCompat.Builder(this, channel)
            .setSmallIcon(R.drawable.ic_tile_clipboard)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setPriority(if (highPriority) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .build()
        updateNotification(id, notification)
    }

    private fun updateNotification(id: Int, notification: Notification) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        manager.notify(id, notification)
    }

    private fun createChannels() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_STATUS, "Sync Status", NotificationManager.IMPORTANCE_LOW)
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_TRANSFERS, "Clipboard & Files", NotificationManager.IMPORTANCE_DEFAULT)
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ALERTS, "Device Pings", NotificationManager.IMPORTANCE_HIGH)
        )
    }

    companion object {
        const val CHANNEL_STATUS = "kdeonline_status"
        const val CHANNEL_TRANSFERS = "kdeonline_transfers"
        const val CHANNEL_ALERTS = "kdeonline_alerts"

        private const val NOTIFICATION_ID_STATUS = 1001
        private const val NOTIFICATION_ID_CLIP = 1002
        private const val NOTIFICATION_ID_TRANSFER = 1003
        private const val NOTIFICATION_ID_PING = 1004

        const val ACTION_START = "com.kdeonline.mobile.START"
        const val ACTION_RECONNECT = "com.kdeonline.mobile.RECONNECT"
        const val ACTION_PING = "com.kdeonline.mobile.PING"
        const val ACTION_SEND_TEXT = "com.kdeonline.mobile.SEND_TEXT"
        const val ACTION_SEND_STAGED_FILE = "com.kdeonline.mobile.SEND_STAGED_FILE"

        const val EXTRA_TEXT = "extra_text"
        const val EXTRA_FORCE_NOTIFY = "extra_force_notify"
        const val EXTRA_FILE_PATH = "extra_file_path"
        const val EXTRA_FILE_NAME = "extra_file_name"
        const val EXTRA_MIME_TYPE = "extra_mime_type"
        const val EXTRA_KIND = "extra_kind"
        const val EXTRA_PUT_IN_CLIPBOARD = "extra_put_in_clipboard"

        fun start(context: Context, action: String = ACTION_START) {
            val intent = Intent(context, SyncForegroundService::class.java).apply { this.action = action }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            SyncForegroundService.start(context)
        }
    }
}

