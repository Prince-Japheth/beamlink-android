package com.beamlink.realtime.engine

import com.beamlink.protocol.config.ProtocolConstants
import com.beamlink.protocol.config.SupabaseConfig
import com.beamlink.protocol.crypto.DerivedKeys
import com.beamlink.protocol.crypto.EnvelopeCipher
import com.beamlink.protocol.crypto.KeyDerivation
import com.beamlink.protocol.crypto.ReplayGuard
import com.beamlink.protocol.crypto.sha256Hex
import com.beamlink.protocol.model.CallActionPayload
import com.beamlink.protocol.model.CallStatePayload
import com.beamlink.protocol.model.ClipRequestPayload
import com.beamlink.protocol.model.SmsReceivedPayload
import com.beamlink.protocol.model.SmsSendPayload
import com.beamlink.protocol.model.SmsSendResultPayload
import com.beamlink.protocol.model.ClipTextPayload
import com.beamlink.protocol.model.ConnectionState
import com.beamlink.protocol.model.ControlMessage
import com.beamlink.protocol.model.EncryptedChunkFrame
import com.beamlink.protocol.model.EncryptedEnvelope
import com.beamlink.protocol.model.FileDownloadRequestPayload
import com.beamlink.protocol.model.FileListRequestPayload
import com.beamlink.protocol.model.FileListResponsePayload
import com.beamlink.protocol.model.HelloPayload
import com.beamlink.protocol.model.MediaAnswerPayload
import com.beamlink.protocol.model.MediaIcePayload
import com.beamlink.protocol.model.MediaOfferPayload
import com.beamlink.protocol.model.MediaStreamRequestPayload
import com.beamlink.protocol.model.MediaStreamStopPayload
import com.beamlink.protocol.model.NotificationMirrorPayload
import com.beamlink.protocol.model.PairedDevice
import com.beamlink.protocol.model.PingPayload
import com.beamlink.protocol.model.PongPayload
import com.beamlink.protocol.model.RemoteControlEvent
import com.beamlink.protocol.model.RemoteControlPayload
import com.beamlink.protocol.model.RtcAnswerPayload
import com.beamlink.protocol.model.RtcIcePayload
import com.beamlink.protocol.model.RtcOfferPayload
import com.beamlink.protocol.model.ScreenShareRequestPayload
import com.beamlink.protocol.model.ScreenShareStopPayload
import com.beamlink.protocol.model.TransferCancelPayload
import com.beamlink.protocol.model.TransferDirection
import com.beamlink.protocol.model.TransferKind
import com.beamlink.protocol.model.TransferRecord
import com.beamlink.protocol.model.WireJson
import com.beamlink.protocol.util.PathSanitizer
import com.beamlink.realtime.lan.LocalLanEvent
import com.beamlink.realtime.lan.LocalLanTransport
import com.beamlink.realtime.phoenix.RealtimeEvent
import com.beamlink.realtime.phoenix.SupabaseRealtimeClient
import com.beamlink.realtime.transfer.ChunkReceiveResult
import com.beamlink.realtime.transfer.ChunkStreamReceiver
import com.beamlink.realtime.transfer.ChunkStreamSender
import com.beamlink.realtime.transfer.CompletedIncomingTransfer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.encodeToJsonElement
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

sealed interface SyncEvent {
    data class PingReceived(val from: String, val message: String) : SyncEvent
    data class PongReceived(val from: String, val message: String) : SyncEvent
    data class ClipboardTextReceived(
        val from: String,
        val text: String,
        val hash: String,
        val forceNotify: Boolean
    ) : SyncEvent
    data class ClipboardRequested(val from: String) : SyncEvent
    data class NotificationMirrorReceived(val from: String, val payload: NotificationMirrorPayload) : SyncEvent
    data class FileListRequested(val from: String, val payload: FileListRequestPayload) : SyncEvent
    data class FileListReceived(val from: String, val payload: FileListResponsePayload) : SyncEvent
    data class FileDownloadRequested(val from: String, val payload: FileDownloadRequestPayload) : SyncEvent
    data class CallStateReceived(val from: String, val payload: CallStatePayload) : SyncEvent
    data class CallActionReceived(val from: String, val payload: CallActionPayload) : SyncEvent
    data class SmsReceived(val from: String, val payload: SmsReceivedPayload) : SyncEvent
    data class SmsSendRequested(val from: String, val payload: SmsSendPayload) : SyncEvent
    data class SmsSendResultReceived(val from: String, val payload: SmsSendResultPayload) : SyncEvent
    data class MediaStreamRequested(val from: String, val payload: MediaStreamRequestPayload) : SyncEvent
    data class MediaStreamStopped(val from: String, val payload: MediaStreamStopPayload) : SyncEvent
    data class MediaOfferReceived(val from: String, val payload: MediaOfferPayload) : SyncEvent
    data class MediaAnswerReceived(val from: String, val payload: MediaAnswerPayload) : SyncEvent
    data class MediaIceReceived(val from: String, val payload: MediaIcePayload) : SyncEvent
    data class TransferStarted(val record: TransferRecord) : SyncEvent
    data class TransferProgress(val id: String, val bytes: Long, val total: Long) : SyncEvent
    data class TransferCompleted(val completed: CompletedIncomingTransfer, val from: String) : SyncEvent
    data class OutgoingCompleted(val id: String) : SyncEvent
    data class TransferCancelled(val id: String, val reason: String) : SyncEvent
    data class TransferFailed(val id: String, val reason: String) : SyncEvent
    data class RtcOfferReceived(val from: String, val payload: RtcOfferPayload) : SyncEvent
    data class RtcAnswerReceived(val from: String, val payload: RtcAnswerPayload) : SyncEvent
    data class RtcIceReceived(val from: String, val payload: RtcIcePayload) : SyncEvent
    data class ScreenShareStopped(val from: String, val payload: ScreenShareStopPayload) : SyncEvent
    data class ScreenShareRequested(val from: String, val payload: ScreenShareRequestPayload) : SyncEvent
    data class RemoteControlReceived(val from: String, val event: RemoteControlEvent) : SyncEvent
    data class StatusError(val message: String) : SyncEvent
}

class SyncEngine(
    private val scope: CoroutineScope,
    private val deviceId: String,
    private val deviceName: String,
    private val stagingDirectory: File,
    private val incomingDirectory: File,
    private val maxTransferBytes: Long = ProtocolConstants.DEFAULT_MAX_TRANSFER_BYTES,
    private val onDiagnostic: (String) -> Unit = {},
    preferredLanPort: Int = LocalLanTransport.DEFAULT_TCP_PORT
) {
    private val client = SupabaseRealtimeClient(scope, onLog = onDiagnostic)
    private val localLan = LocalLanTransport(scope, deviceId, preferredLanPort)
    private val replayGuard = ReplayGuard()
    private val sender = ChunkStreamSender()
    private val receiver = ChunkStreamReceiver(stagingDirectory)
    private val peersMap = ConcurrentHashMap<String, PairedDevice>()

    private val _connectionState = MutableStateFlow(ConnectionState.UNCONFIGURED)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _peers = MutableStateFlow<List<PairedDevice>>(emptyList())
    val peers: StateFlow<List<PairedDevice>> = _peers.asStateFlow()

    private val _events = MutableSharedFlow<SyncEvent>(extraBufferCapacity = 128)
    val events: SharedFlow<SyncEvent> = _events.asSharedFlow()

    @Volatile private var derivedKeys: DerivedKeys? = null
    @Volatile private var isCloudJoined = false
    @Volatile private var isLanConnected = false
    @Volatile private var lastCloudState = ConnectionState.UNCONFIGURED
    @Volatile private var lastHeardFromPeerAt = 0L
    private val onlinePeerIds = ConcurrentHashMap.newKeySet<String>()
    private val helloWaiters = ConcurrentHashMap.newKeySet<CompletableDeferred<Unit>>()
    private var collectorJob: Job? = null
    private var lanCollectorJob: Job? = null
    private var watchdogJob: Job? = null
    private val sendMutex = Mutex()

    fun start(config: SupabaseConfig, masterSecret: ByteArray?) {
        if (!config.isConfigured) {
            _connectionState.value = ConnectionState.UNCONFIGURED
            return
        }
        if (masterSecret == null || masterSecret.size != 32) {
            _connectionState.value = ConnectionState.UNPAIRED
            return
        }
        val keys = KeyDerivation.derive(masterSecret)
        derivedKeys = keys
        replayGuard.reset()
        peersMap.clear()
        markPeersOffline()
        isCloudJoined = false
        lastCloudState = ConnectionState.CONNECTING
        updateEffectiveConnectionState()

        if (collectorJob == null) {
            collectorJob = scope.launch {
                client.events.collect { handleRealtimeEvent(it) }
            }
        }
        if (lanCollectorJob == null) {
            lanCollectorJob = scope.launch {
                localLan.events.collect { handleLanEvent(it) }
            }
        }
        if (watchdogJob == null) {
            watchdogJob = scope.launch {
                while (isActive) {
                    delay(2_000L)
                    val (acks, timedOut) = receiver.pollStalledSessions()
                    acks.forEach { sendControl(ControlMessage.TransferAck(it)) }
                    timedOut.forEach { id ->
                        _events.tryEmit(SyncEvent.TransferFailed(id, "Transfer timed out (connection interrupted)."))
                        sendControl(ControlMessage.TransferCancel(TransferCancelPayload(transferId = id, reason = "Timed out")))
                    }
                }
            }
        }
        localLan.start(keys.channelTopic)
        client.start(config, keys.channelTopic, keys.presenceKey(deviceId))
    }

    fun stop() {
        watchdogJob?.cancel()
        watchdogJob = null
        localLan.stop()
        isLanConnected = false
        isCloudJoined = false
        lastCloudState = ConnectionState.UNPAIRED
        client.stop()
        derivedKeys = null
        peersMap.clear()
        markPeersOffline()
        _connectionState.value = ConnectionState.UNPAIRED
    }

    // region Peer reachability

    /** Internal: lets tests connect a simulated Mac. */
    internal val lanPort: Int get() = localLan.listeningPort

    val isLanAvailable: Boolean get() = localLan.isConnected

    fun heardFromPeer(withinMs: Long): Boolean =
        System.nanoTime() / 1_000_000 - lastHeardFromPeerAt < withinMs && lastHeardFromPeerAt != 0L

    /**
     * Finds out whether the other device is really there by asking it to answer a `hello`.
     * An open socket or relay channel only proves this side is connected. Clears [peers]
     * when nothing answers.
     */
    suspend fun checkPeerReachable(maxAgeMs: Long = 5_000, timeoutMs: Long = 3_000): Boolean {
        if (heardFromPeer(maxAgeMs)) return true
        if (localLan.isConnected) {
            if (probePeer(timeoutMs, localOnly = true)) return true
            localLan.dropConnection()
        }
        if (probePeer(timeoutMs, cloudOnly = true)) return true
        // Something else may have arrived while the last probe was timing out.
        if (heardFromPeer(timeoutMs)) return true
        markPeersOffline()
        return false
    }

    private suspend fun probePeer(
        timeoutMs: Long,
        localOnly: Boolean = false,
        cloudOnly: Boolean = false
    ): Boolean {
        val waiter = CompletableDeferred<Unit>()
        helloWaiters.add(waiter)
        try {
            val hello = ControlMessage.Hello(
                HelloPayload(deviceName = deviceName, platform = "android", replyExpected = true)
            )
            if (!sendControl(hello, localOnly = localOnly, cloudOnly = cloudOnly)) return false
            return withTimeoutOrNull(timeoutMs) { waiter.await() } != null
        } finally {
            helloWaiters.remove(waiter)
        }
    }

    /** Re-checks a known peer after a link change; the answer arrives via the event collectors. */
    private fun verifyPeersAfterLinkChange() {
        lastHeardFromPeerAt = 0L
        if (onlinePeerIds.isEmpty()) return
        scope.launch { checkPeerReachable() }
    }

    private fun notePeerActivity(senderId: String) {
        lastHeardFromPeerAt = System.nanoTime() / 1_000_000
        if (peersMap.containsKey(senderId) && onlinePeerIds.add(senderId)) publishPeers()
    }

    private fun markPeersOffline() {
        lastHeardFromPeerAt = 0L
        onlinePeerIds.clear()
        publishPeers()
    }

    private fun publishPeers() {
        _peers.value = peersMap.values.filter { it.id in onlinePeerIds }
    }

    // endregion

    fun reconnectIfNeeded() {
        client.forceReconnectNow()
    }

    fun sendPing(message: String = "Ping from $deviceName"): Boolean {
        return sendControl(ControlMessage.Ping(PingPayload(message = message)))
    }

    fun sendRtcOffer(payload: RtcOfferPayload): Boolean = sendControl(ControlMessage.RtcOffer(payload))
    fun sendRtcAnswer(payload: RtcAnswerPayload): Boolean = sendControl(ControlMessage.RtcAnswer(payload))
    fun sendRtcIce(payload: RtcIcePayload): Boolean = sendControl(ControlMessage.RtcIce(payload))
    fun sendScreenShareStop(payload: ScreenShareStopPayload): Boolean = sendControl(ControlMessage.ScreenShareStop(payload))
    fun sendScreenShareRequest(payload: ScreenShareRequestPayload = ScreenShareRequestPayload()): Boolean =
        sendControl(ControlMessage.ScreenShareRequest(payload))

    fun sendRemoteControl(event: RemoteControlEvent): Boolean =
        sendControl(ControlMessage.RemoteControl(RemoteControlPayload(event = event)))

    fun sendClipboardRequest(): Boolean =
        sendControl(ControlMessage.ClipRequest(ClipRequestPayload()))

    fun sendNotificationMirror(payload: NotificationMirrorPayload): Boolean =
        sendControl(ControlMessage.NotificationMirror(payload))

    fun sendFileListRequest(path: String): Boolean =
        sendControl(ControlMessage.FileListReq(FileListRequestPayload(path = path)))

    fun sendFileListResponse(payload: FileListResponsePayload): Boolean =
        sendControl(ControlMessage.FileListRes(payload))

    fun sendFileDownloadRequest(path: String): Boolean =
        sendControl(ControlMessage.FileDownloadReq(FileDownloadRequestPayload(path = path)))

    fun sendCallState(payload: CallStatePayload): Boolean =
        sendControl(ControlMessage.CallState(payload))

    fun sendSmsReceived(payload: SmsReceivedPayload): Boolean =
        sendControl(ControlMessage.SmsReceived(payload))

    fun sendSmsSendResult(payload: SmsSendResultPayload): Boolean =
        sendControl(ControlMessage.SmsSendResult(payload))

    fun sendMediaStreamRequest(mode: String = "both", facing: String = "back"): Boolean =
        sendControl(ControlMessage.MediaStreamRequest(MediaStreamRequestPayload(mode = mode, facing = facing)))

    fun sendMediaStreamStop(payload: MediaStreamStopPayload): Boolean =
        sendControl(ControlMessage.MediaStreamStop(payload))

    fun sendMediaOffer(payload: MediaOfferPayload): Boolean =
        sendControl(ControlMessage.MediaOffer(payload))

    fun sendMediaAnswer(payload: MediaAnswerPayload): Boolean =
        sendControl(ControlMessage.MediaAnswer(payload))

    fun sendMediaIce(payload: MediaIcePayload): Boolean =
        sendControl(ControlMessage.MediaIce(payload))

    suspend fun sendClipboardText(text: String, forceNotify: Boolean = false): Boolean {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size <= ProtocolConstants.INLINE_TEXT_LIMIT_BYTES) {
            val payload = ClipTextPayload(
                text = text,
                hash = sha256Hex(bytes),
                originTs = System.currentTimeMillis(),
                forceNotify = forceNotify
            )
            return sendControl(ControlMessage.ClipText(payload))
        }
        stagingDirectory.mkdirs()
        val tmp = File(stagingDirectory, "text-${UUID.randomUUID()}.txt")
        tmp.writeBytes(bytes)
        return runCatching {
            sendFile(
                file = tmp,
                kind = TransferKind.CLIPBOARD_TEXT_LARGE,
                fileName = "clipboard.txt",
                mimeType = "text/plain; charset=utf-8",
                putInClipboard = true,
                deleteWhenFinished = true
            )
            true
        }.getOrElse {
            tmp.delete()
            _events.tryEmit(SyncEvent.StatusError("Failed to send large text: ${it.message}"))
            false
        }
    }

    suspend fun sendFile(
        file: File,
        kind: TransferKind,
        fileName: String? = null,
        mimeType: String,
        putInClipboard: Boolean,
        deleteWhenFinished: Boolean = false
    ) {
        val keys = derivedKeys ?: error("Not paired.")
        val spec = ChunkStreamSender.prepareFile(
            file = file,
            kind = kind,
            fileName = fileName,
            mimeType = mimeType,
            putInClipboard = putInClipboard,
            deleteWhenFinished = deleteWhenFinished,
            maxBytes = maxTransferBytes
        )
        val requireLocal = spec.totalBytes >= ProtocolConstants.LOCAL_ONLY_THRESHOLD_BYTES
        if (requireLocal && !localLan.isConnected) {
            if (deleteWhenFinished) runCatching { file.delete() }
            val msg = "Files 20 MB or larger must be sent over local Wi-Fi/hotspot (not online)."
            _events.tryEmit(SyncEvent.TransferFailed(spec.transferId, msg))
            error(msg)
        }
        _events.tryEmit(
            SyncEvent.TransferStarted(
                TransferRecord(
                    id = spec.transferId,
                    direction = TransferDirection.OUTGOING,
                    kind = spec.kind,
                    fileName = spec.fileName,
                    mimeType = spec.mimeType,
                    totalBytes = spec.totalBytes
                )
            )
        )
        try {
            sendMutex.withLock {
                sender.send(
                    spec = spec,
                    keys = keys,
                    senderId = deviceId,
                    sendMessage = { msg ->
                        val ok = sendControl(msg, localOnly = requireLocal)
                        if (!ok && requireLocal) {
                            error("Local connection lost while sending 20 MB+ file.")
                        }
                        ok
                    },
                    sendChunk = { chunk ->
                        val ok = sendChunkFrame(chunk, localOnly = requireLocal)
                        if (!ok && requireLocal) {
                            error("Local connection lost while sending 20 MB+ file.")
                        }
                        ok
                    },
                    onProgress = { id, bytes, total ->
                        _events.tryEmit(SyncEvent.TransferProgress(id, bytes, total))
                    }
                )
            }
            _events.tryEmit(SyncEvent.OutgoingCompleted(spec.transferId))
        } catch (ce: CancellationException) {
            _events.tryEmit(SyncEvent.TransferCancelled(spec.transferId, "Cancelled"))
        } catch (t: Throwable) {
            _events.tryEmit(SyncEvent.TransferFailed(spec.transferId, t.message ?: "Send failed"))
            throw t
        }
    }

    fun cancelTransfer(id: String, direction: TransferDirection) {
        when (direction) {
            TransferDirection.OUTGOING -> sender.cancelLocal(id)
            TransferDirection.INCOMING -> receiver.cancel(id)
        }
        sendControl(ControlMessage.TransferCancel(TransferCancelPayload(transferId = id, reason = "Cancelled by user")))
    }

    private fun sendControl(
        message: ControlMessage,
        localOnly: Boolean = false,
        cloudOnly: Boolean = false
    ): Boolean {
        val keys = derivedKeys ?: return false
        val plaintext = message.encodeToString().toByteArray(Charsets.UTF_8)
        val envelope = EnvelopeCipher.sealEnvelope(plaintext, keys, senderId = deviceId)
        val json = WireJson.encodeToJsonElement(envelope)
        // Prefer direct E2EE local LAN whenever available (sub-2ms, immune to half-open cloud sockets).
        if (!cloudOnly && localLan.send(ProtocolConstants.EVENT_MESSAGE, json.toString())) {
            onDiagnostic("tx LAN msg")
            return true
        }
        if (localOnly) return false
        return client.sendBroadcast(ProtocolConstants.EVENT_MESSAGE, json)
    }

    private fun sendChunkFrame(chunk: EncryptedChunkFrame, localOnly: Boolean = false): Boolean {
        val json = WireJson.encodeToJsonElement(chunk)
        if (localLan.send(ProtocolConstants.EVENT_CHUNK, json.toString())) {
            return true
        }
        if (localOnly) return false
        return client.sendBroadcast(ProtocolConstants.EVENT_CHUNK, json)
    }

    private fun updateEffectiveConnectionState() {
        _connectionState.value = when {
            isLanConnected && !isCloudJoined -> ConnectionState.LOCAL
            isCloudJoined -> ConnectionState.CONNECTED
            isLanConnected -> ConnectionState.LOCAL
            else -> lastCloudState
        }
    }

    private fun handleLanEvent(event: LocalLanEvent) {
        when (event) {
            is LocalLanEvent.PeerConnected -> {
                isLanConnected = true
                updateEffectiveConnectionState()
                onDiagnostic("local LAN connected: ${event.remoteId}")
                sendControl(
                    ControlMessage.Hello(
                        HelloPayload(
                            deviceName = deviceName,
                            platform = "android",
                            replyExpected = true
                        )
                    )
                )
            }
            is LocalLanEvent.PeerDisconnected -> {
                isLanConnected = localLan.isConnected
                updateEffectiveConnectionState()
                onDiagnostic("local LAN disconnected: ${event.remoteId}")
                verifyPeersAfterLinkChange()
            }
            is LocalLanEvent.Frame -> {
                when (event.event) {
                    ProtocolConstants.EVENT_MESSAGE -> handleEnvelopeJson(event.payloadJson)
                    ProtocolConstants.EVENT_CHUNK -> handleChunkJson(event.payloadJson)
                }
            }
        }
    }

    private fun handleRealtimeEvent(event: RealtimeEvent) {
        when (event) {
            RealtimeEvent.Connected -> {
                lastCloudState = ConnectionState.CONNECTING
                updateEffectiveConnectionState()
            }
            RealtimeEvent.Joined -> {
                isCloudJoined = true
                lastCloudState = ConnectionState.CONNECTED
                updateEffectiveConnectionState()
                sendControl(
                    ControlMessage.Hello(
                        HelloPayload(
                            deviceName = deviceName,
                            platform = "android",
                            replyExpected = true
                        )
                    )
                )
            }
            is RealtimeEvent.Disconnected -> {
                isCloudJoined = false
                lastCloudState = ConnectionState.RECONNECTING
                updateEffectiveConnectionState()
                verifyPeersAfterLinkChange()
            }
            is RealtimeEvent.Error -> _events.tryEmit(SyncEvent.StatusError(event.message))
            is RealtimeEvent.PresenceChanged -> {
                val keys = derivedKeys ?: return
                val ownKey = keys.presenceKey(deviceId)
                if (event.onlineKeys.any { it != ownKey } && peersMap.isEmpty()) {
                    sendControl(
                        ControlMessage.Hello(
                            HelloPayload(
                                deviceName = deviceName,
                                platform = "android",
                                replyExpected = true
                            )
                        )
                    )
                }
            }
            is RealtimeEvent.Broadcast -> {
                when (event.event) {
                    ProtocolConstants.EVENT_MESSAGE -> handleEnvelopeJson(event.payloadJson)
                    ProtocolConstants.EVENT_CHUNK -> handleChunkJson(event.payloadJson)
                }
            }
        }
    }

    private fun handleEnvelopeJson(json: String) {
        val keys = derivedKeys ?: return
        val envelope = runCatching { WireJson.decodeFromString(EncryptedEnvelope.serializer(), json) }.getOrNull() ?: return
        if (envelope.sid == deviceId) return
        if (!replayGuard.validateAndRecord(envelope.id, envelope.ts)) return

        val plaintext = runCatching { EnvelopeCipher.openEnvelope(envelope, keys) }.getOrNull() ?: return
        val message = runCatching { ControlMessage.decodeFromString(plaintext.toString(Charsets.UTF_8)) }.getOrNull() ?: return
        notePeerActivity(envelope.sid)
        val senderName = peersMap[envelope.sid]?.name ?: "Mac"

        when (message) {
            is ControlMessage.Hello -> {
                val p = message.payload
                peersMap[envelope.sid] = PairedDevice(
                    id = envelope.sid,
                    name = p.deviceName,
                    platform = p.platform,
                    appVersion = p.appVersion,
                    capabilities = p.capabilities
                )
                onlinePeerIds.add(envelope.sid)
                publishPeers()
                helloWaiters.forEach { it.complete(Unit) }
                if (p.replyExpected) {
                    sendControl(
                        ControlMessage.Hello(
                            HelloPayload(
                                deviceName = deviceName,
                                platform = "android",
                                replyExpected = false
                            )
                        )
                    )
                }
            }
            is ControlMessage.Ping -> {
                _events.tryEmit(SyncEvent.PingReceived(senderName, message.payload.message))
                sendControl(ControlMessage.Pong(PongPayload(message = "Pong from $deviceName")))
            }
            is ControlMessage.Pong -> _events.tryEmit(SyncEvent.PongReceived(senderName, message.payload.message))
            is ControlMessage.ClipText -> {
                val c = message.payload
                _events.tryEmit(SyncEvent.ClipboardTextReceived(senderName, c.text, c.hash, c.forceNotify))
            }
            is ControlMessage.ClipRequest -> _events.tryEmit(SyncEvent.ClipboardRequested(senderName))
            is ControlMessage.NotificationMirror -> _events.tryEmit(SyncEvent.NotificationMirrorReceived(senderName, message.payload))
            is ControlMessage.FileListReq -> _events.tryEmit(SyncEvent.FileListRequested(senderName, message.payload))
            is ControlMessage.FileListRes -> _events.tryEmit(SyncEvent.FileListReceived(senderName, message.payload))
            is ControlMessage.FileDownloadReq -> _events.tryEmit(SyncEvent.FileDownloadRequested(senderName, message.payload))
            is ControlMessage.CallState -> _events.tryEmit(SyncEvent.CallStateReceived(senderName, message.payload))
            is ControlMessage.CallAction -> _events.tryEmit(SyncEvent.CallActionReceived(senderName, message.payload))
            is ControlMessage.SmsReceived -> _events.tryEmit(SyncEvent.SmsReceived(senderName, message.payload))
            is ControlMessage.SmsSend -> _events.tryEmit(SyncEvent.SmsSendRequested(senderName, message.payload))
            is ControlMessage.SmsSendResult -> _events.tryEmit(SyncEvent.SmsSendResultReceived(senderName, message.payload))
            is ControlMessage.MediaStreamRequest -> _events.tryEmit(SyncEvent.MediaStreamRequested(senderName, message.payload))
            is ControlMessage.MediaStreamStop -> _events.tryEmit(SyncEvent.MediaStreamStopped(senderName, message.payload))
            is ControlMessage.MediaOffer -> _events.tryEmit(SyncEvent.MediaOfferReceived(senderName, message.payload))
            is ControlMessage.MediaAnswer -> _events.tryEmit(SyncEvent.MediaAnswerReceived(senderName, message.payload))
            is ControlMessage.MediaIce -> _events.tryEmit(SyncEvent.MediaIceReceived(senderName, message.payload))
            is ControlMessage.TransferInit -> {
                val init = message.payload
                runCatching {
                    receiver.beginTransfer(init, maxTransferBytes)
                    _events.tryEmit(
                        SyncEvent.TransferStarted(
                            TransferRecord(
                                id = init.transferId,
                                direction = TransferDirection.INCOMING,
                                kind = init.kind,
                                fileName = PathSanitizer.sanitizeFileName(init.fileName),
                                mimeType = init.mimeType,
                                totalBytes = init.totalBytes
                            )
                        )
                    )
                }.onFailure { err ->
                    _events.tryEmit(SyncEvent.TransferFailed(init.transferId, err.message ?: "Rejected"))
                    sendControl(
                        ControlMessage.TransferCancel(
                            TransferCancelPayload(transferId = init.transferId, reason = err.message ?: "Rejected")
                        )
                    )
                }
            }
            is ControlMessage.TransferAck -> sender.handleAck(message.payload)
            is ControlMessage.TransferComplete -> {
                val id = message.payload.transferId
                runCatching {
                    val (completed, ack) = receiver.handleCompleteSignal(id, incomingDirectory)
                    ack?.let { sendControl(ControlMessage.TransferAck(it)) }
                    completed?.let { _events.tryEmit(SyncEvent.TransferCompleted(it, senderName)) }
                }.onFailure { err ->
                    _events.tryEmit(SyncEvent.TransferFailed(id, err.message ?: "Verify failed"))
                }
            }
            is ControlMessage.TransferCancel -> {
                sender.handleCancel(message.payload)
                receiver.cancel(message.payload.transferId)
                _events.tryEmit(SyncEvent.TransferCancelled(message.payload.transferId, message.payload.reason))
            }
            is ControlMessage.RtcOffer -> _events.tryEmit(SyncEvent.RtcOfferReceived(senderName, message.payload))
            is ControlMessage.RtcAnswer -> _events.tryEmit(SyncEvent.RtcAnswerReceived(senderName, message.payload))
            is ControlMessage.RtcIce -> _events.tryEmit(SyncEvent.RtcIceReceived(senderName, message.payload))
            is ControlMessage.ScreenShareStop -> _events.tryEmit(SyncEvent.ScreenShareStopped(senderName, message.payload))
            is ControlMessage.ScreenShareRequest -> _events.tryEmit(SyncEvent.ScreenShareRequested(senderName, message.payload))
            is ControlMessage.RemoteControl -> _events.tryEmit(SyncEvent.RemoteControlReceived(senderName, message.payload.event))
        }
    }

    private fun handleChunkJson(json: String) {
        val keys = derivedKeys ?: return
        val frame = runCatching { WireJson.decodeFromString(EncryptedChunkFrame.serializer(), json) }.getOrNull() ?: return
        if (frame.sid == deviceId) return
        if (!replayGuard.isTimestampFresh(frame.ts)) return

        val rawBytes = runCatching { EnvelopeCipher.openChunk(frame, keys) }.getOrNull() ?: return
        val senderName = peersMap[frame.sid]?.name ?: "Mac"

        runCatching {
            when (val res = receiver.appendChunk(frame.tid, frame.i, frame.t, rawBytes, incomingDirectory)) {
                is ChunkReceiveResult.Progress -> {
                    _events.tryEmit(SyncEvent.TransferProgress(res.transferId, res.receivedBytes, res.totalBytes))
                    res.shouldAck?.let { sendControl(ControlMessage.TransferAck(it)) }
                }
                is ChunkReceiveResult.Completed -> {
                    sendControl(ControlMessage.TransferAck(res.ack))
                    _events.tryEmit(SyncEvent.TransferCompleted(res.transfer, senderName))
                }
                ChunkReceiveResult.Ignored -> Unit
            }
        }.onFailure { err ->
            _events.tryEmit(SyncEvent.TransferFailed(frame.tid, err.message ?: "Chunk failed"))
        }
    }
}

