package com.beamlink.realtime.lan

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

sealed interface LocalLanEvent {
    data class PeerConnected(val remoteId: String) : LocalLanEvent
    data class PeerDisconnected(val remoteId: String) : LocalLanEvent
    data class Frame(val event: String, val payloadJson: String) : LocalLanEvent
}

/**
 * Zero-dependency local LAN discovery (UDP broadcast) + direct TCP framing transport.
 * All payloads carried over this transport are already AES-256-GCM encrypted by SyncEngine.
 */
class LocalLanTransport(
    private val scope: CoroutineScope,
    private val deviceId: String,
    private val preferredPort: Int = DEFAULT_TCP_PORT
) {
    @Serializable
    private data class Beacon(val v: Int, val t: String, val sid: String, val port: Int)

    @Serializable
    private data class WireFrame(val e: String, val p: String)

    private val json = Json { ignoreUnknownKeys = true }
    private val running = AtomicBoolean(false)
    private val dialing = AtomicBoolean(false)
    private val lock = Any()
    private val sendExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "BeamLink-LAN-TX").apply { isDaemon = true }
    }

    @Volatile private var channelTopic: String? = null
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var udpSocket: DatagramSocket? = null
    @Volatile private var tcpPort: Int = DEFAULT_TCP_PORT
    @Volatile private var activeSocket: Socket? = null
    @Volatile private var activeWriter: BufferedWriter? = null
    @Volatile private var activeRemoteId: String? = null

    private var beaconJob: Job? = null
    private var udpJob: Job? = null
    private var acceptJob: Job? = null

    private val _events = MutableSharedFlow<LocalLanEvent>(extraBufferCapacity = 128)
    val events: SharedFlow<LocalLanEvent> = _events.asSharedFlow()

    val isConnected: Boolean
        get() = activeSocket?.let { !it.isClosed && it.isConnected } == true

    internal val listeningPort: Int get() = tcpPort

    /**
     * Hangs up a link whose peer stopped answering (e.g. it left the Wi-Fi without closing
     * the socket) so traffic can fall back to the relay.
     */
    internal fun dropConnection() {
        activeSocket?.let { closeClient(it) }
    }

    fun start(channelTopic: String) {
        synchronized(lock) {
            if (running.get() && this.channelTopic == channelTopic) return
            stopLocked()
            this.channelTopic = channelTopic
            running.set(true)
            startTcpServerLocked()
            startUdpDiscoveryLocked()
            startBeaconLoopLocked()
        }
    }

    fun stop() {
        synchronized(lock) { stopLocked() }
    }

    fun send(event: String, payloadJson: String): Boolean {
        val wire = json.encodeToString(WireFrame(e = event, p = payloadJson))
        val writer: BufferedWriter
        val socket: Socket
        synchronized(lock) {
            socket = activeSocket ?: return false
            if (socket.isClosed || !socket.isConnected) return false
            writer = activeWriter ?: return false
        }
        // Always write off the calling thread so UI onClick handlers never hit NetworkOnMainThreadException.
        sendExecutor.execute {
            runCatching {
                synchronized(writer) {
                    writer.write(wire)
                    writer.newLine()
                    writer.flush()
                }
            }.onFailure {
                closeClient(socket)
            }
        }
        return true
    }

    private fun stopLocked() {
        running.set(false)
        beaconJob?.cancel()
        beaconJob = null
        udpJob?.cancel()
        udpJob = null
        acceptJob?.cancel()
        acceptJob = null
        runCatching { udpSocket?.close() }
        udpSocket = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        activeSocket?.let { sock ->
            val oldId = activeRemoteId
            runCatching { sock.close() }
            activeSocket = null
            activeWriter = null
            activeRemoteId = null
            if (oldId != null) _events.tryEmit(LocalLanEvent.PeerDisconnected(oldId))
        }
        dialing.set(false)
    }

    private fun startTcpServerLocked() {
        val server = runCatching {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(preferredPort))
            }
        }.getOrElse {
            runCatching {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(0))
                }
            }.getOrNull()
        } ?: return

        tcpPort = server.localPort
        serverSocket = server
        acceptJob = scope.launch(Dispatchers.IO) {
            while (isActive && running.get()) {
                val client = runCatching { server.accept() }.getOrNull() ?: break
                runCatching { client.tcpNoDelay = true }
                attachClient(client, "lan-peer")
            }
        }
    }

    private fun startUdpDiscoveryLocked() {
        val udp = runCatching {
            DatagramSocket(null).apply {
                reuseAddress = true
                broadcast = true
                bind(InetSocketAddress(DISCOVERY_PORT))
            }
        }.getOrNull() ?: return
        udpSocket = udp

        udpJob = scope.launch(Dispatchers.IO) {
            val buf = ByteArray(1024)
            while (isActive && running.get()) {
                val packet = DatagramPacket(buf, buf.size)
                val ok = runCatching { udp.receive(packet); true }.getOrDefault(false)
                if (!ok) break
                val text = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
                val beacon = runCatching { json.decodeFromString(Beacon.serializer(), text) }.getOrNull() ?: continue
                if (beacon.v != 1 || beacon.sid == deviceId || beacon.port <= 0) continue
                if (beacon.t != channelTopic) continue
                // Deterministic tie-breaker so only one side dials (prevents simultaneous connect/clobber race).
                if (deviceId >= beacon.sid) continue
                if (isConnected || !dialing.compareAndSet(false, true)) continue

                val remoteIp = packet.address
                val remotePort = beacon.port
                val remoteId = beacon.sid
                scope.launch(Dispatchers.IO) {
                    try {
                        val sock = Socket()
                        sock.tcpNoDelay = true
                        sock.connect(InetSocketAddress(remoteIp, remotePort), 2_500)
                        attachClient(sock, remoteId)
                    } catch (_: Throwable) {
                        // Retry on next beacon
                    } finally {
                        dialing.set(false)
                    }
                }
            }
        }
    }

    private fun startBeaconLoopLocked() {
        beaconJob = scope.launch(Dispatchers.IO) {
            delay(200L)
            while (isActive && running.get()) {
                val topic = channelTopic
                val udp = udpSocket
                if (topic != null && udp != null && !udp.isClosed) {
                    val bytes = json.encodeToString(Beacon(1, topic, deviceId, tcpPort)).toByteArray(Charsets.UTF_8)
                    val targets = broadcastAddresses()
                    for (ip in targets) {
                        runCatching {
                            udp.send(DatagramPacket(bytes, bytes.size, ip, DISCOVERY_PORT))
                        }
                    }
                }
                delay(1_500L)
            }
        }
    }

    private fun attachClient(socket: Socket, remoteId: String) {
        synchronized(lock) {
            if (!running.get()) {
                runCatching { socket.close() }
                return
            }
            activeSocket?.let { old -> runCatching { old.close() } }
            activeSocket = socket
            activeWriter = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))
            activeRemoteId = remoteId
        }
        _events.tryEmit(LocalLanEvent.PeerConnected(remoteId))
        scope.launch(Dispatchers.IO) {
            runCatching {
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8), 65536)
                while (isActive && running.get()) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) continue
                    val frame = runCatching { json.decodeFromString(WireFrame.serializer(), line) }.getOrNull() ?: continue
                    _events.tryEmit(LocalLanEvent.Frame(frame.e, frame.p))
                }
            }
            closeClient(socket)
        }
    }

    private fun closeClient(socket: Socket) {
        val oldId = synchronized(lock) {
            if (activeSocket !== socket) return
            val id = activeRemoteId
            runCatching { socket.close() }
            activeSocket = null
            activeWriter = null
            activeRemoteId = null
            id
        }
        if (oldId != null) {
            _events.tryEmit(LocalLanEvent.PeerDisconnected(oldId))
        }
    }

    private fun broadcastAddresses(): Set<InetAddress> {
        val set = LinkedHashSet<InetAddress>()
        runCatching { set.add(InetAddress.getByName("255.255.255.255")) }
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                for (addr in iface.interfaceAddresses) {
                    val bcast = addr.broadcast ?: continue
                    if (bcast is Inet4Address) set.add(bcast)
                }
            }
        }
        return set
    }

    companion object {
        const val DISCOVERY_PORT = 47821
        const val DEFAULT_TCP_PORT = 47822
    }
}

