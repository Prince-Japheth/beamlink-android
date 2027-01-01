package com.beamlink.mobile.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import com.beamlink.mobile.AppGraph
import com.beamlink.mobile.BeamLinkApplication
import com.beamlink.mobile.R
import com.beamlink.mobile.trampoline.ClipboardTrampolineActivity
import com.beamlink.mobile.ui.MainActivity
import com.beamlink.protocol.model.ConnectionState
import com.beamlink.protocol.model.TransferDirection
import com.beamlink.protocol.model.TransferKind
import com.beamlink.protocol.model.TransferRecord
import com.beamlink.protocol.model.TransferStatus
import com.beamlink.realtime.engine.SyncEvent
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

class SyncForegroundService : Service() {
    private val graph: AppGraph by lazy { (application as BeamLinkApplication).appGraph }
    private var collectJobs = mutableListOf<Job>()
    private var watcher: BackgroundClipboardWatcher? = null
    private val progressThrottle = HashMap<String, Pair<Long, Int>>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeRingtone: Ringtone? = null
    private var stopRingRunnable: Runnable? = null

    override fun onCreate() {
        super.onCreate()
        createChannels()
        com.beamlink.mobile.season.SeasonIcon.update(applicationContext)
        startForegroundCompat(buildStatusNotification("Connecting to Supabase Realtime..."))

        collectJobs += graph.scope.launch {
            graph.engine.connectionState.collect { state ->
                val text = when (state) {
                    ConnectionState.LOCAL -> "Connected locally • Encrypted LAN"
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
                val text = if ((state == ConnectionState.CONNECTED || state == ConnectionState.LOCAL) && peers.isNotEmpty()) {
                    val mode = if (state == ConnectionState.LOCAL) " (Local)" else ""
                    "Connected to ${peers.first().name}$mode"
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
                        // Background auto-sync stays quiet; only things the user asked for report back.
                        if (forceNotify && !graph.ensureMacReachable()) return@launch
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
                            if (!graph.ensureMacReachable()) {
                                file.delete()
                                return@launch
                            }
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
                    if (!graph.ensureMacReachable()) return@launch
                    val ok = graph.engine.sendPing()
                    graph.setStatusMessage(if (ok) "Ping sent!" else "Not connected.")
                }
            }
            ACTION_STOP_RING -> {
                stopRinging()
                cancelNotification(NOTIFICATION_ID_PING)
            }
            ACTION_CANCEL_TRANSFER -> {
                val id = intent.getStringExtra(EXTRA_TRANSFER_ID)
                val dirName = intent.getStringExtra(EXTRA_DIRECTION)
                val direction = runCatching { TransferDirection.valueOf(dirName ?: "") }
                    .getOrDefault(TransferDirection.INCOMING)
                if (!id.isNullOrBlank()) {
                    graph.scope.launch {
                        graph.engine.cancelTransfer(id, direction)
                        graph.removeActiveTransfer(id)
                        cancelNotification(progressNotificationId(id))
                        progressThrottle.remove(id)
                        graph.setStatusMessage("Transfer cancelled.")
                    }
                }
            }
            ACTION_RECONNECT -> graph.startEngineIfReady()
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep the background sync service alive even when swiped out of Recents
        runCatching { start(applicationContext) }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        stopRinging()
        watcher?.stop()
        collectJobs.forEach { it.cancel() }
        collectJobs.clear()
        graph.networkObserver.stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun handleSyncEvent(event: SyncEvent) {
        when (event) {
            is SyncEvent.PingReceived -> {
                startRinging()
                showPingNotification(event.from, event.message)
            }
            is SyncEvent.PongReceived -> graph.setStatusMessage("${event.from}: ${event.message}")
            is SyncEvent.NotificationMirrorReceived -> Unit
            is SyncEvent.CallStateReceived -> Unit
            is SyncEvent.SmsReceived -> Unit
            is SyncEvent.SmsSendResultReceived -> Unit
            is SyncEvent.CallActionReceived -> {
                val status = com.beamlink.mobile.telephony.PhoneAndSmsController.handleCallAction(this, event.payload)
                graph.setStatusMessage(status)
            }
            is SyncEvent.SmsSendRequested -> {
                graph.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    val result = com.beamlink.mobile.telephony.PhoneAndSmsController.handleSmsSend(this@SyncForegroundService, event.payload)
                    graph.engine.sendSmsSendResult(result)
                    graph.setStatusMessage(if (result.success) "SMS sent to ${event.payload.to}" else (result.error ?: "SMS failed"))
                }
            }
            is SyncEvent.MediaStreamRequested -> {
                val launch = Intent(this, com.beamlink.mobile.media.CameraMicActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra(com.beamlink.mobile.media.CameraMicActivity.EXTRA_AUTO_START, true)
                    putExtra(com.beamlink.mobile.media.CameraMicActivity.EXTRA_MODE, event.payload.mode)
                    putExtra(com.beamlink.mobile.media.CameraMicActivity.EXTRA_FACING, event.payload.facing)
                }
                runCatching { startActivity(launch) }
            }
            is SyncEvent.MediaOfferReceived -> {
                graph.cameraMic.handleRemoteOffer(event.payload)
                val launch = Intent(this, com.beamlink.mobile.media.CameraMicActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra(com.beamlink.mobile.media.CameraMicActivity.EXTRA_AUTO_START, false)
                    putExtra(com.beamlink.mobile.media.CameraMicActivity.EXTRA_MODE, event.payload.mode)
                }
                runCatching { startActivity(launch) }
            }
            is SyncEvent.MediaAnswerReceived -> graph.cameraMic.handleRemoteAnswer(event.payload)
            is SyncEvent.MediaIceReceived -> graph.cameraMic.handleRemoteIce(event.payload)
            is SyncEvent.MediaStreamStopped -> graph.cameraMic.handleRemoteStop(event.payload)
            is SyncEvent.FileListReceived -> Unit
            is SyncEvent.FileListRequested -> {
                val req = event.payload
                graph.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    val response = buildAndroidFileListResponse(req.requestId, req.path)
                    graph.engine.sendFileListResponse(response)
                }
            }
            is SyncEvent.FileDownloadRequested -> {
                val targetPath = event.payload.path
                graph.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    val file = resolveAllowedAndroidFile(targetPath) ?: return@launch
                    val mime = android.webkit.MimeTypeMap.getSingleton()
                        .getMimeTypeFromExtension(file.extension.lowercase())
                        ?: "application/octet-stream"
                    runCatching {
                        graph.engine.sendFile(
                            file = file,
                            kind = if (mime.startsWith("image/") || mime.startsWith("video/")) {
                                TransferKind.SHARE_MEDIA
                            } else {
                                TransferKind.SHARE_FILE
                            },
                            fileName = file.name,
                            mimeType = mime,
                            putInClipboard = false,
                            deleteWhenFinished = false
                        )
                    }.onFailure {
                        graph.setStatusMessage("File send failed: ${it.message}")
                    }
                }
            }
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
                }
            }
            is SyncEvent.ClipboardRequested -> {
                // Launch the brief translucent trampoline so Android 15 grants clipboard focus
                // (required for both text and Samsung One UI screenshot URIs).
                graph.setStatusMessage("${event.from} requested your clipboard...")
                val intent = Intent(this, ClipboardTrampolineActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                val launched = runCatching { startActivity(intent); true }.getOrDefault(false)
                if (!launched) {
                    val pi = PendingIntent.getActivity(
                        this,
                        3009,
                        intent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    val notification = NotificationCompat.Builder(this, CHANNEL_ALERTS)
                        .setSmallIcon(R.drawable.ic_stat_beamlink)
                        .setContentTitle("${event.from} requested your clipboard")
                        .setContentText("Tap to send your latest clipboard")
                        .setPriority(NotificationCompat.PRIORITY_HIGH)
                        .setAutoCancel(true)
                        .setContentIntent(pi)
                        .build()
                    updateNotification(3009, notification)
                }
            }
            is SyncEvent.TransferStarted -> {
                graph.upsertActiveTransfer(event.record)
                if (event.record.kind != TransferKind.VOICE_NOTE) {
                    showProgressNotification(event.record, 0L)
                    progressThrottle[event.record.id] = System.currentTimeMillis() to 0
                }
            }
            is SyncEvent.TransferProgress -> {
                graph.updateTransferProgress(event.id, event.bytes)
                val record = graph.activeTransfers.value.firstOrNull { it.id == event.id }
                if (record != null) {
                    val denom = if (event.total > 0L) event.total else record.totalBytes
                    val pct = if (denom > 0L) ((event.bytes * 100L) / denom).toInt().coerceIn(0, 100) else 0
                    val now = System.currentTimeMillis()
                    val prev = progressThrottle[event.id]
                    if (prev == null || now - prev.first >= 250L || kotlin.math.abs(pct - prev.second) >= 2 || event.bytes >= denom) {
                        showProgressNotification(record, event.bytes)
                        progressThrottle[event.id] = now to pct
                    }
                }
            }
            is SyncEvent.TransferCompleted -> {
                val completed = event.completed
                graph.removeActiveTransfer(completed.transferId)
                progressThrottle.remove(completed.transferId)
                cancelNotification(progressNotificationId(completed.transferId))
                if (completed.kind == TransferKind.VOICE_NOTE) {
                    com.beamlink.mobile.audio.VoiceTalkManager.playIncoming(completed.file)
                    graph.setStatusMessage("Playing voice message from ${event.from}…")
                    return
                }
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
                        completed.mimeType,
                        customTreeUri = prefs.downloadsFolderUri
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
                val notifId = progressNotificationId(completed.transferId)
                val tapIntent = buildOpenFilePendingIntent(
                    requestCode = notifId,
                    localUri = localUri,
                    mimeType = completed.mimeType
                )
                val shareIntent = buildShareFilePendingIntent(
                    requestCode = notifId + 100_000,
                    localUri = localUri,
                    mimeType = completed.mimeType,
                    fileName = completed.fileName
                )
                showAlertNotification(
                    id = notifId,
                    title = "Received from ${event.from}",
                    body = "${completed.fileName} (${formatBytes(completed.totalBytes)})",
                    highPriority = false,
                    contentIntent = tapIntent,
                    smallIconRes = android.R.drawable.stat_sys_download_done,
                    shareIntent = shareIntent
                )
            }
            is SyncEvent.OutgoingCompleted -> {
                progressThrottle.remove(event.id)
                cancelNotification(progressNotificationId(event.id))
                val finished = graph.removeActiveTransfer(event.id) ?: return
                if (finished.kind == TransferKind.VOICE_NOTE) {
                    graph.setStatusMessage("Voice message sent.")
                    return
                }
                graph.appendRecent(
                    finished.copy(
                        transferredBytes = finished.totalBytes,
                        status = TransferStatus.Completed
                    )
                )
                graph.setStatusMessage("Sent ${finished.fileName} to Mac.")
                showAlertNotification(
                    id = progressNotificationId(event.id),
                    title = "Sent to Mac",
                    body = "${finished.fileName} (${formatBytes(finished.totalBytes)})",
                    highPriority = false,
                    smallIconRes = android.R.drawable.stat_sys_upload_done
                )
            }
            is SyncEvent.TransferCancelled -> {
                progressThrottle.remove(event.id)
                cancelNotification(progressNotificationId(event.id))
                val cancelled = graph.removeActiveTransfer(event.id)
                val name = cancelled?.fileName
                graph.setStatusMessage(if (name != null) "Cancelled $name." else "Transfer cancelled.")
            }
            is SyncEvent.TransferFailed -> {
                progressThrottle.remove(event.id)
                cancelNotification(progressNotificationId(event.id))
                val failed = graph.removeActiveTransfer(event.id)
                val name = failed?.fileName ?: "Transfer"
                graph.setStatusMessage("Transfer failed: ${event.reason}")
                showAlertNotification(
                    id = progressNotificationId(event.id),
                    title = "Transfer failed: $name",
                    body = event.reason,
                    highPriority = false
                )
            }
            is SyncEvent.RtcOfferReceived -> {
                val prefs = graph.preferences.value
                graph.setStatusMessage("Incoming screen share from ${event.from}...")
                graph.screenShare.handleRemoteOffer(
                    payload = event.payload,
                    turnUrl = prefs.turnUrl,
                    turnUsername = prefs.turnUsername,
                    turnPassword = prefs.turnPassword
                )
                val viewerIntent = Intent(this, com.beamlink.mobile.screenshare.ScreenShareViewerActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                val launched = runCatching { startActivity(viewerIntent); true }.getOrDefault(false)
                if (!launched) {
                    val viewerPending = PendingIntent.getActivity(
                        this,
                        3003,
                        viewerIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    val liveNotification = NotificationCompat.Builder(this, CHANNEL_ALERTS)
                        .setSmallIcon(R.drawable.ic_stat_screenshare)
                        .setContentTitle("Mac Screen Live")
                        .setContentText("Tap to view your Mac screen")
                        .setPriority(NotificationCompat.PRIORITY_HIGH)
                        .setAutoCancel(true)
                        .setContentIntent(viewerPending)
                        .build()
                    updateNotification(3003, liveNotification)
                }
            }
            is SyncEvent.RtcAnswerReceived -> graph.screenShare.handleRemoteAnswer(event.payload)
            is SyncEvent.RtcIceReceived -> graph.screenShare.handleRemoteIce(event.payload)
            is SyncEvent.ScreenShareStopped -> {
                cancelNotification(3003)
                graph.screenShare.handleRemoteStop(event.payload)
                runCatching {
                    stopService(Intent(this, com.beamlink.mobile.screenshare.ScreenShareService::class.java))
                }
            }
            is SyncEvent.ScreenShareRequested -> {
                val promptIntent = PendingIntent.getActivity(
                    this,
                    3002,
                    Intent(this, com.beamlink.mobile.screenshare.ScreenShareRequestActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val notification = NotificationCompat.Builder(this, CHANNEL_ALERTS)
                    .setSmallIcon(R.drawable.ic_stat_screenshare)
                    .setContentTitle("${event.from} requested your screen")
                    .setContentText("Tap to approve and start sharing")
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setAutoCancel(true)
                    .setContentIntent(promptIntent)
                    .addAction(0, "Share Screen", promptIntent)
                    .build()
                updateNotification(3002, notification)
                graph.setStatusMessage("${event.from} requested your screen.")
            }
            is SyncEvent.RemoteControlReceived -> handleRemoteControl(event.event)
            is SyncEvent.StatusError -> graph.setStatusMessage(event.message)
        }
    }

    private fun handleRemoteControl(event: com.beamlink.protocol.model.RemoteControlEvent) {
        if (event.kind == "media") {
            val audio = getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager ?: return
            when (event.key?.lowercase()) {
                "play_pause" -> dispatchMediaKey(audio, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                "next" -> dispatchMediaKey(audio, android.view.KeyEvent.KEYCODE_MEDIA_NEXT)
                "previous" -> dispatchMediaKey(audio, android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                "volume_up" -> audio.adjustStreamVolume(
                    android.media.AudioManager.STREAM_MUSIC,
                    android.media.AudioManager.ADJUST_RAISE,
                    android.media.AudioManager.FLAG_SHOW_UI
                )
                "volume_down" -> audio.adjustStreamVolume(
                    android.media.AudioManager.STREAM_MUSIC,
                    android.media.AudioManager.ADJUST_LOWER,
                    android.media.AudioManager.FLAG_SHOW_UI
                )
                "mute" -> audio.adjustStreamVolume(
                    android.media.AudioManager.STREAM_MUSIC,
                    android.media.AudioManager.ADJUST_TOGGLE_MUTE,
                    android.media.AudioManager.FLAG_SHOW_UI
                )
            }
            return
        }
        com.beamlink.mobile.screenshare.BeamLinkAccessibilityService.instance?.executeControlEvent(event)
    }

    private fun dispatchMediaKey(audio: android.media.AudioManager, keyCode: Int) {
        val now = android.os.SystemClock.uptimeMillis()
        audio.dispatchMediaKeyEvent(android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_DOWN, keyCode, 0))
        audio.dispatchMediaKeyEvent(android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_UP, keyCode, 0))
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
            .setSmallIcon(R.drawable.ic_stat_beamlink)
            .setContentTitle("BeamLink")
            .setContentText(statusText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp)
            .addAction(R.drawable.ic_tile_clipboard, "Send Clipboard", sendClipboard)
            .build()
    }

    private fun showProgressNotification(record: TransferRecord, bytes: Long) {
        val total = record.totalBytes
        val pct = if (total > 0L) ((bytes * 100L) / total).toInt().coerceIn(0, 100) else 0
        val verb = if (record.direction == TransferDirection.OUTGOING) "Sending" else "Receiving"
        val statusIcon = if (record.direction == TransferDirection.OUTGOING) {
            android.R.drawable.stat_sys_upload
        } else {
            android.R.drawable.stat_sys_download
        }
        val cancelIntent = PendingIntent.getService(
            this,
            record.id.hashCode(),
            Intent(this, SyncForegroundService::class.java).apply {
                action = ACTION_CANCEL_TRANSFER
                putExtra(EXTRA_TRANSFER_ID, record.id)
                putExtra(EXTRA_DIRECTION, record.direction.name)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(statusIcon)
            .setContentTitle("$verb ${record.fileName}")
            .setContentText("${formatBytes(bytes)} / ${formatBytes(total)} ($pct%)")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(buildOpenAppPendingIntent(progressNotificationId(record.id)))
            .setProgress(100, pct, total <= 0L)
            .addAction(0, "Cancel", cancelIntent)
            .build()
        updateNotification(progressNotificationId(record.id), notification)
    }

    private fun cancelNotification(id: Int) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        manager.cancel(id)
    }

    private fun progressNotificationId(transferId: String): Int {
        return NOTIFICATION_ID_PROGRESS_BASE + (transferId.hashCode() and 0x7FFF)
    }

    private fun formatBytes(bytes: Long): String {
        val b = bytes.coerceAtLeast(0L)
        return when {
            b >= 1_048_576L -> String.format(java.util.Locale.US, "%.1f MB", b / 1_048_576.0)
            b >= 1_024L -> "${b / 1_024L} KB"
            else -> "$b B"
        }
    }

    private fun startRinging() {
        stopRinging()
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        runCatching {
            val ringtone = RingtoneManager.getRingtone(applicationContext, uri)
            if (ringtone != null) {
                ringtone.audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    ringtone.isLooping = true
                }
                ringtone.play()
                activeRingtone = ringtone
            }
        }
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            vibrator?.vibrate(
                VibrationEffect.createWaveform(longArrayOf(0, 500, 350, 500, 350), 0)
            )
        }
    }

    private fun stopRinging() {
        stopRingRunnable?.let { mainHandler.removeCallbacks(it) }
        stopRingRunnable = null
        runCatching { activeRingtone?.stop() }
        activeRingtone = null
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            vibrator?.cancel()
        }
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        manager?.cancel(NOTIFICATION_ID_PING)
    }

    private fun showPingNotification(from: String, message: String) {
        val stopIntent = PendingIntent.getService(
            this,
            NOTIFICATION_ID_PING,
            Intent(this, SyncForegroundService::class.java).apply { action = ACTION_STOP_RING },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openIntent = PendingIntent.getActivity(
            this,
            NOTIFICATION_ID_PING + 1,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_stat_beamlink)
            .setContentTitle("Ringing from $from")
            .setContentText(message)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(openIntent)
            .setDeleteIntent(stopIntent)
            .addAction(0, "Stop Ringing", stopIntent)
            .build()
        updateNotification(NOTIFICATION_ID_PING, notification)
    }

    private fun buildOpenAppPendingIntent(requestCode: Int): PendingIntent {
        val openApp = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this,
            requestCode,
            openApp,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildOpenFilePendingIntent(requestCode: Int, localUri: String?, mimeType: String): PendingIntent {
        if (!localUri.isNullOrBlank()) {
            val uri = android.net.Uri.parse(localUri)
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mimeType.ifBlank { "*/*" })
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (viewIntent.resolveActivity(packageManager) != null) {
                return PendingIntent.getActivity(
                    this,
                    requestCode,
                    viewIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            }
        }
        return buildOpenAppPendingIntent(requestCode)
    }

    private fun buildShareFilePendingIntent(
        requestCode: Int,
        localUri: String?,
        mimeType: String,
        fileName: String
    ): PendingIntent? {
        if (localUri.isNullOrBlank()) return null
        val uri = android.net.Uri.parse(localUri)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType.ifBlank { "*/*" }
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(sendIntent, "Share $fileName").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return PendingIntent.getActivity(
            this,
            requestCode,
            chooser,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun showAlertNotification(
        id: Int,
        title: String,
        body: String,
        highPriority: Boolean,
        contentIntent: PendingIntent? = null,
        smallIconRes: Int = R.drawable.ic_stat_beamlink,
        shareIntent: PendingIntent? = null
    ) {
        val channel = if (highPriority) CHANNEL_ALERTS else CHANNEL_TRANSFERS
        val builder = NotificationCompat.Builder(this, channel)
            .setSmallIcon(smallIconRes)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setContentIntent(contentIntent ?: buildOpenAppPendingIntent(id))
            .setPriority(if (highPriority) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
        if (shareIntent != null) {
            builder.addAction(android.R.drawable.ic_menu_share, "Share", shareIntent)
        }
        updateNotification(id, builder.build())
    }

    private fun updateNotification(id: Int, notification: Notification) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        manager.notify(id, notification)
    }

    private fun createChannels() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        // Clean up legacy badge-enabled status/progress channels so updated setShowBadge(false) takes effect immediately.
        manager.deleteNotificationChannel("beamlink_status")
        manager.deleteNotificationChannel("beamlink_progress")

        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_STATUS, "Sync Status", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
            }
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_PROGRESS, "Transfer Progress", NotificationManager.IMPORTANCE_LOW).apply {
                setSound(null, null)
                setShowBadge(false)
            }
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_TRANSFERS, "Clipboard & Files", NotificationManager.IMPORTANCE_DEFAULT)
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ALERTS, "Device Pings", NotificationManager.IMPORTANCE_HIGH)
        )
    }

    companion object {
        const val CHANNEL_STATUS = "beamlink_status_v2"
        const val CHANNEL_PROGRESS = "beamlink_progress_v2"
        const val CHANNEL_TRANSFERS = "beamlink_transfers"
        const val CHANNEL_ALERTS = "beamlink_alerts"

        private const val NOTIFICATION_ID_STATUS = 1001
        private const val NOTIFICATION_ID_CLIP = 1002
        private const val NOTIFICATION_ID_TRANSFER = 1003
        private const val NOTIFICATION_ID_PING = 1004
        private const val NOTIFICATION_ID_PROGRESS_BASE = 2000

        /** Clears delivered alert/transfer notifications so the launcher badge resets when the user opens the app. */
        fun clearAlertNotifications(context: Context) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            for (sbn in manager.activeNotifications) {
                if (sbn.id != NOTIFICATION_ID_STATUS && sbn.notification.channelId != CHANNEL_PROGRESS) {
                    manager.cancel(sbn.id)
                }
            }
            // Stop any active ringtone/vibration when user opens the app
            runCatching {
                context.startService(
                    Intent(context, SyncForegroundService::class.java).apply { action = ACTION_STOP_RING }
                )
            }
        }

        const val ACTION_START = "com.beamlink.mobile.START"
        const val ACTION_RECONNECT = "com.beamlink.mobile.RECONNECT"
        const val ACTION_PING = "com.beamlink.mobile.PING"
        const val ACTION_STOP_RING = "com.beamlink.mobile.STOP_RING"
        const val ACTION_SEND_TEXT = "com.beamlink.mobile.SEND_TEXT"
        const val ACTION_SEND_STAGED_FILE = "com.beamlink.mobile.SEND_STAGED_FILE"
        const val ACTION_CANCEL_TRANSFER = "com.beamlink.mobile.CANCEL_TRANSFER"

        const val EXTRA_TEXT = "extra_text"
        const val EXTRA_FORCE_NOTIFY = "extra_force_notify"
        const val EXTRA_FILE_PATH = "extra_file_path"
        const val EXTRA_FILE_NAME = "extra_file_name"
        const val EXTRA_MIME_TYPE = "extra_mime_type"
        const val EXTRA_KIND = "extra_kind"
        const val EXTRA_PUT_IN_CLIPBOARD = "extra_put_in_clipboard"
        const val EXTRA_TRANSFER_ID = "extra_transfer_id"
        const val EXTRA_DIRECTION = "extra_direction"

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

private fun allowedAndroidRoots(): List<Pair<String, File>> {
    val pairs = listOf(
        "Downloads" to android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS),
        "Pictures" to android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_PICTURES),
        "DCIM" to android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DCIM),
        "Documents" to android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOCUMENTS),
        "Movies" to android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_MOVIES)
    )
    return pairs.filter { it.second != null && it.second.exists() }
}

private fun isAllowedAndroidPath(target: File): Boolean {
    val canonical = runCatching { target.canonicalPath }.getOrNull() ?: return false
    return allowedAndroidRoots().any { (_, root) ->
        val rootPath = runCatching { root.canonicalPath }.getOrNull() ?: return@any false
        canonical == rootPath || canonical.startsWith("$rootPath/")
    }
}

private fun resolveAllowedAndroidFile(path: String): File? {
    val f = File(path)
    if (!f.exists() || !f.isFile) return null
    return if (isAllowedAndroidPath(f)) f else null
}

private fun buildAndroidFileListResponse(
    requestId: String,
    path: String
): com.beamlink.protocol.model.FileListResponsePayload {
    if (path.isBlank()) {
        val roots = allowedAndroidRoots().map { (label, dir) ->
            com.beamlink.protocol.model.RemoteFileEntry(
                name = label,
                path = dir.absolutePath,
                isDir = true,
                sizeBytes = 0L
            )
        }
        return com.beamlink.protocol.model.FileListResponsePayload(
            requestId = requestId,
            path = "",
            entries = roots
        )
    }
    val dir = File(path)
    if (!isAllowedAndroidPath(dir)) {
        return com.beamlink.protocol.model.FileListResponsePayload(
            requestId = requestId,
            path = path,
            error = "Access denied outside shared folders."
        )
    }
    val rawFiles = dir.listFiles()
    if (rawFiles == null) {
        return com.beamlink.protocol.model.FileListResponsePayload(
            requestId = requestId,
            path = path,
            error = "__PERMISSION_DENIED__:${dir.name.ifBlank { "folder" }}"
        )
    }
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R &&
        !android.os.Environment.isExternalStorageManager() &&
        rawFiles.isEmpty()
    ) {
        return com.beamlink.protocol.model.FileListResponsePayload(
            requestId = requestId,
            path = path,
            error = "__PERMISSION_DENIED__:${dir.name.ifBlank { "folder" }}"
        )
    }
    val children = rawFiles
        .filter { !it.name.startsWith(".") }
        .sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase() })
        .take(200)
        .map {
            com.beamlink.protocol.model.RemoteFileEntry(
                name = it.name,
                path = it.absolutePath,
                isDir = it.isDirectory,
                sizeBytes = if (it.isDirectory) 0L else it.length()
            )
        }
    return com.beamlink.protocol.model.FileListResponsePayload(
        requestId = requestId,
        path = dir.absolutePath,
        entries = children
    )
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON" -> {
                SyncForegroundService.start(context)
            }
        }
    }
}

