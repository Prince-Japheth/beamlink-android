package com.beamlink.realtime.phoenix

import com.beamlink.protocol.config.ProtocolConstants
import com.beamlink.protocol.config.SupabaseConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.min
import kotlin.math.pow

sealed interface RealtimeEvent {
    data object Connected : RealtimeEvent
    data class Disconnected(val reason: String?) : RealtimeEvent
    data object Joined : RealtimeEvent
    data class Broadcast(val event: String, val payloadJson: String) : RealtimeEvent
    data class PresenceChanged(val onlineKeys: Set<String>) : RealtimeEvent
    data class Error(val message: String) : RealtimeEvent
}

class SupabaseRealtimeClient(
    private val scope: CoroutineScope,
    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(30, TimeUnit.SECONDS)
        .build(),
    private val onLog: (String) -> Unit = {}
) {
    private val _events = MutableSharedFlow<RealtimeEvent>(extraBufferCapacity = 256)
    val events: SharedFlow<RealtimeEvent> = _events.asSharedFlow()

    private val refCounter = AtomicInteger(0)
    private val shouldRun = AtomicBoolean(false)
    private val isJoined = AtomicBoolean(false)
    private val presenceKeys = LinkedHashSet<String>()

    @Volatile private var config: SupabaseConfig? = null
    @Volatile private var channelTopic: String? = null
    @Volatile private var presenceKey: String? = null
    @Volatile private var webSocket: WebSocket? = null
    private var heartbeatJob: Job? = null
    private var reconnectJob: Job? = null
    private var reconnectAttempt = 0

    fun start(config: SupabaseConfig, channelTopic: String, presenceKey: String) {
        this.config = config
        this.channelTopic = channelTopic
        this.presenceKey = presenceKey
        this.shouldRun.set(true)
        this.reconnectAttempt = 0
        openSocket()
    }

    fun stop() {
        shouldRun.set(false)
        isJoined.set(false)
        reconnectJob?.cancel()
        heartbeatJob?.cancel()
        webSocket?.close(1000, "Stopped")
        webSocket = null
        synchronized(presenceKeys) { presenceKeys.clear() }
        _events.tryEmit(RealtimeEvent.Disconnected("stopped"))
    }

    fun forceReconnectNow() {
        // Never tear down a socket that is already open or actively handshaking
        if (!shouldRun.get() || isJoined.get() || webSocket != null) return
        onLog("forceReconnectNow")
        reconnectJob?.cancel()
        reconnectAttempt = 0
        openSocket()
    }

    fun sendBroadcast(eventName: String, payload: JsonElement): Boolean {
        val ws = webSocket ?: return false
        val topic = channelTopic ?: return false
        if (!isJoined.get()) return false
        val frame = PhoenixFrame.broadcast(topic, eventName, payload, nextRef())
        return ws.send(frame.encodeToString())
    }

    private fun nextRef(): String = refCounter.incrementAndGet().toString()

    @Synchronized
    private fun openSocket() {
        heartbeatJob?.cancel()
        webSocket?.cancel()
        isJoined.set(false)

        val cfg = config ?: return
        val wsUrl = cfg.realtimeWebSocketUrl()
        val topic = channelTopic
        val pKey = presenceKey
        if (!shouldRun.get() || wsUrl == null || topic == null || pKey == null) {
            onLog("openSocket aborted: invalid url/topic")
            _events.tryEmit(RealtimeEvent.Error("Invalid Supabase Realtime WSS URL."))
            return
        }

        onLog("openSocket start")
        val request = Request.Builder().url(wsUrl).build()
        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (this@SupabaseRealtimeClient.webSocket !== webSocket) return
                onLog("ws onOpen code=${response.code}")
                _events.tryEmit(RealtimeEvent.Connected)
                val joinFrame = PhoenixFrame.join(topic, pKey, nextRef())
                webSocket.send(joinFrame.encodeToString())
                startHeartbeat(webSocket)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (this@SupabaseRealtimeClient.webSocket !== webSocket) return
                handleIncoming(text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                onLog("ws onClosing code=$code reason=$reason")
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (this@SupabaseRealtimeClient.webSocket !== webSocket) return
                onLog("ws onClosed code=$code reason=$reason")
                handleFailure(reason.ifBlank { "Closed ($code)" })
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (this@SupabaseRealtimeClient.webSocket !== webSocket) return
                onLog("ws onFailure: ${t::class.java.simpleName}: ${t.message} http=${response?.code}")
                handleFailure(t.message ?: "WebSocket failure")
            }
        }
        webSocket = okHttpClient.newWebSocket(request, listener)
    }

    private fun startHeartbeat(socket: WebSocket) {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (isActive && shouldRun.get() && webSocket === socket) {
                delay(ProtocolConstants.HEARTBEAT_INTERVAL_SECONDS * 1000L)
                if (!socket.send(PhoenixFrame.heartbeat(nextRef()).encodeToString())) {
                    handleFailure("Heartbeat send failed")
                    return@launch
                }
            }
        }
    }

    private fun handleIncoming(text: String) {
        val frame = PhoenixFrame.decode(text) ?: return
        when (frame.event) {
            "phx_reply" -> {
                val status = frame.payload["status"]?.jsonPrimitive?.content
                if (frame.topic.startsWith("realtime:") && status == "ok" && !isJoined.getAndSet(true)) {
                    onLog("phx_join ok")
                    reconnectAttempt = 0
                    _events.tryEmit(RealtimeEvent.Joined)
                } else if (status == "error" && !frame.topic.startsWith("phoenix")) {
                    onLog("phx_reply error: ${frame.payload["response"]}")
                    _events.tryEmit(RealtimeEvent.Error("Realtime error: ${frame.payload["response"]}"))
                }
            }
            "broadcast" -> {
                val eventName = frame.payload["event"]?.jsonPrimitive?.content ?: return
                val inner = frame.payload["payload"] ?: return
                _events.tryEmit(RealtimeEvent.Broadcast(eventName, inner.toString()))
            }
            "presence_state" -> {
                val snapshot = synchronized(presenceKeys) {
                    presenceKeys.clear()
                    presenceKeys.addAll(frame.payload.keys)
                    presenceKeys.toSet()
                }
                _events.tryEmit(RealtimeEvent.PresenceChanged(snapshot))
            }
            "presence_diff" -> {
                val snapshot = synchronized(presenceKeys) {
                    frame.payload["joins"]?.jsonObject?.keys?.let { presenceKeys.addAll(it) }
                    frame.payload["leaves"]?.jsonObject?.keys?.let { presenceKeys.removeAll(it) }
                    presenceKeys.toSet()
                }
                _events.tryEmit(RealtimeEvent.PresenceChanged(snapshot))
            }
            "phx_close", "phx_error" -> {
                onLog("channel event=${frame.event} payload=${frame.payload}")
                handleFailure("Channel ${frame.event}")
            }
        }
    }

    private fun handleFailure(reason: String) {
        if (!shouldRun.get()) return
        onLog("handleFailure: $reason")
        isJoined.set(false)
        heartbeatJob?.cancel()
        webSocket = null
        _events.tryEmit(RealtimeEvent.Disconnected(reason))
        scheduleReconnect()
    }

    private fun scheduleReconnect() {
        reconnectJob?.cancel()
        val attempt = min(reconnectAttempt, 6)
        reconnectAttempt++
        val delayMs = min(30_000L, (2.0.pow(attempt.toDouble()) * 750.0).toLong())
        reconnectJob = scope.launch {
            delay(delayMs)
            if (isActive && shouldRun.get()) {
                openSocket()
            }
        }
    }
}

