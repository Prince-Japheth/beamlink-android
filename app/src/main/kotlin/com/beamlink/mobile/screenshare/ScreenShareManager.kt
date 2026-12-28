package com.beamlink.mobile.screenshare

import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjection
import android.util.DisplayMetrics
import android.view.WindowManager
import com.beamlink.protocol.model.RemoteControlEvent
import com.beamlink.protocol.model.RtcAnswerPayload
import com.beamlink.protocol.model.RtcIcePayload
import com.beamlink.protocol.model.RtcOfferPayload
import com.beamlink.protocol.model.ScreenShareStopPayload
import com.beamlink.protocol.model.WireJson
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.ScreenCapturerAndroid
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoCapturer
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import java.nio.ByteBuffer
import java.util.UUID

enum class ScreenShareRole {
    IDLE,
    SHARING, // Android -> Mac
    VIEWING  // Mac -> Android
}

/**
 * Manages two-way WebRTC screen share + low-latency system/device audio data channel on Android.
 * Signaling rides BeamLink's existing E2EE Supabase Realtime channel.
 */
class ScreenShareManager(
    private val context: Context,
    private val onOfferCreated: (RtcOfferPayload) -> Unit,
    private val onAnswerCreated: (RtcAnswerPayload) -> Unit,
    private val onIceCandidate: (RtcIcePayload) -> Unit,
    private val onSessionStopped: (String?) -> Unit
) {
    val eglBase: EglBase by lazy { EglBase.create() }
    private val factory: PeerConnectionFactory by lazy {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(context.applicationContext)
                .createInitializationOptions()
        )
        PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(eglBase.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(eglBase.eglBaseContext))
            .createPeerConnectionFactory()
    }

    private var peerConnection: PeerConnection? = null
    private var videoCapturer: VideoCapturer? = null
    private var videoSource: VideoSource? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var audioDataChannel: DataChannel? = null
    private var controlDataChannel: DataChannel? = null
    private val audioCapture = ScreenShareAudioCapture { packet -> sendAudioPacket(packet) }
    private val audioPlayer = PcmAudioPlayer()
    private val pendingRemoteIce = ArrayList<IceCandidate>()
    @Volatile private var hasRemoteDescription = false

    private val _role = MutableStateFlow(ScreenShareRole.IDLE)
    val role: StateFlow<ScreenShareRole> = _role.asStateFlow()

    private val _status = MutableStateFlow("Idle")
    val status: StateFlow<String> = _status.asStateFlow()

    private val _remoteVideoTrack = MutableStateFlow<VideoTrack?>(null)
    val remoteVideoTrack: StateFlow<VideoTrack?> = _remoteVideoTrack.asStateFlow()

    @Volatile var activeSessionId: String? = null
        private set

    var isRemoteAudioMuted: Boolean
        get() = audioPlayer.isMuted
        set(value) {
            audioPlayer.isMuted = value
        }

    fun startSharing(
        resultData: Intent,
        turnUrl: String = "",
        turnUsername: String = "",
        turnPassword: String = "",
        captureAudio: Boolean = true
    ) {
        stopInternal()
        val sessionId = UUID.randomUUID().toString().lowercase()
        activeSessionId = sessionId
        _role.value = ScreenShareRole.SHARING
        _status.value = "Starting Android screen share..."
        hasRemoteDescription = false
        pendingRemoteIce.clear()

        val pc = createPeerConnection(turnUrl, turnUsername, turnPassword) ?: run {
            onSessionStopped("Failed to create PeerConnection.")
            return
        }
        peerConnection = pc

        val helper = SurfaceTextureHelper.create("BeamLinkScreenCap", eglBase.eglBaseContext)
        surfaceTextureHelper = helper
        val src = factory.createVideoSource(true)
        videoSource = src

        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                val stopPayload = stop()
                if (stopPayload != null) onSessionStopped(stopPayload.reason)
            }
        }
        val capturer = ScreenCapturerAndroid(resultData, callback)
        videoCapturer = capturer
        capturer.initialize(helper, context.applicationContext, src.capturerObserver)

        val (width, height) = targetCaptureSize()
        capturer.startCapture(width, height, 60)

        val track = factory.createVideoTrack("screen0", src)
        val rtpSender = pc.addTrack(track, listOf("beamlink-screen"))
        rtpSender?.parameters?.let { params ->
            params.degradationPreference = org.webrtc.RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION
            params.encodings.firstOrNull()?.apply {
                maxBitrateBps = 8_000_000
                minBitrateBps = 1_500_000
                maxFramerate = 60
                scaleResolutionDownBy = 1.0
            }
            rtpSender.parameters = params
        }

        val ctrlInit = DataChannel.Init().apply { ordered = true }
        val ctrlDc = pc.createDataChannel(CONTROL_CHANNEL_LABEL, ctrlInit)
        ctrlDc?.registerObserver(controlChannelObserver)
        controlDataChannel = ctrlDc

        if (captureAudio) {
            val init = DataChannel.Init().apply {
                ordered = false
                maxRetransmits = 0
            }
            val dc = pc.createDataChannel(AUDIO_CHANNEL_LABEL, init)
            dc?.registerObserver(dataChannelObserver)
            audioDataChannel = dc

            // Grab MediaProjection from ScreenCapturerAndroid when available for internal audio capture
            runCatching {
                val field = ScreenCapturerAndroid::class.java.getDeclaredField("mediaProjection")
                field.isAccessible = true
                val projection = field.get(capturer) as? MediaProjection
                if (projection != null) {
                    audioCapture.start(projection)
                }
            }
        }

        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "false"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "false"))
        }
        pc.createOffer(object : SimpleSdpObserver() {
            override fun onCreateSuccess(desc: SessionDescription) {
                pc.setLocalDescription(object : SimpleSdpObserver() {
                    override fun onSetSuccess() {
                        onOfferCreated(RtcOfferPayload(sessionId = sessionId, sdp = desc.description, hasAudio = captureAudio))
                        _status.value = "Connecting to Mac..."
                    }
                    override fun onSetFailure(error: String?) {
                        onSessionStopped(error ?: "Failed to set local offer.")
                    }
                }, desc)
            }
            override fun onCreateFailure(error: String?) {
                onSessionStopped(error ?: "Failed to create offer.")
            }
        }, constraints)
    }

    fun handleRemoteOffer(
        payload: RtcOfferPayload,
        turnUrl: String = "",
        turnUsername: String = "",
        turnPassword: String = ""
    ) {
        stopInternal()
        activeSessionId = payload.sessionId
        _role.value = ScreenShareRole.VIEWING
        _status.value = "Receiving Mac screen..."
        hasRemoteDescription = false
        pendingRemoteIce.clear()
        audioPlayer.start()

        val pc = createPeerConnection(turnUrl, turnUsername, turnPassword) ?: run {
            onSessionStopped("Failed to create PeerConnection.")
            return
        }
        peerConnection = pc

        val remote = SessionDescription(SessionDescription.Type.OFFER, payload.sdp)
        pc.setRemoteDescription(object : SimpleSdpObserver() {
            override fun onSetSuccess() {
                hasRemoteDescription = true
                drainPendingIce()
                val constraints = MediaConstraints().apply {
                    mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
                    mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "false"))
                }
                pc.createAnswer(object : SimpleSdpObserver() {
                    override fun onCreateSuccess(answer: SessionDescription) {
                        pc.setLocalDescription(object : SimpleSdpObserver() {
                            override fun onSetSuccess() {
                                onAnswerCreated(RtcAnswerPayload(sessionId = payload.sessionId, sdp = answer.description))
                            }
                            override fun onSetFailure(error: String?) {
                                onSessionStopped(error ?: "Failed to set local answer.")
                            }
                        }, answer)
                    }
                    override fun onCreateFailure(error: String?) {
                        onSessionStopped(error ?: "Failed to create answer.")
                    }
                }, constraints)
            }
            override fun onSetFailure(error: String?) {
                onSessionStopped(error ?: "Failed to set remote offer.")
            }
        }, remote)
    }

    fun handleRemoteAnswer(payload: RtcAnswerPayload) {
        if (payload.sessionId != activeSessionId) return
        val pc = peerConnection ?: return
        val remote = SessionDescription(SessionDescription.Type.ANSWER, payload.sdp)
        pc.setRemoteDescription(object : SimpleSdpObserver() {
            override fun onSetSuccess() {
                hasRemoteDescription = true
                drainPendingIce()
            }
            override fun onSetFailure(error: String?) {
                onSessionStopped(error ?: "Failed to set remote answer.")
            }
        }, remote)
    }

    fun handleRemoteIce(payload: RtcIcePayload) {
        if (payload.sessionId != activeSessionId) return
        val candidate = IceCandidate(payload.sdpMid, payload.sdpMLineIndex, payload.candidate)
        synchronized(pendingRemoteIce) {
            if (hasRemoteDescription) {
                peerConnection?.addIceCandidate(candidate)
            } else {
                pendingRemoteIce.add(candidate)
            }
        }
    }

    fun handleRemoteStop(payload: ScreenShareStopPayload) {
        if (payload.sessionId != activeSessionId) return
        stopInternal()
        onSessionStopped(payload.reason)
    }

    fun sendControlEvent(event: RemoteControlEvent) {
        val dc = controlDataChannel ?: return
        if (dc.state() != DataChannel.State.OPEN) return
        val bytes = WireJson.encodeToString(RemoteControlEvent.serializer(), event).toByteArray(Charsets.UTF_8)
        dc.send(DataChannel.Buffer(ByteBuffer.wrap(bytes), false))
    }

    fun stop(): ScreenShareStopPayload? {
        val sid = activeSessionId
        stopInternal()
        return sid?.let { ScreenShareStopPayload(sessionId = it) }
    }

    private fun stopInternal() {
        audioCapture.stop()
        audioPlayer.stop()
        runCatching { videoCapturer?.stopCapture() }
        runCatching { videoCapturer?.dispose() }
        videoCapturer = null
        runCatching { surfaceTextureHelper?.dispose() }
        surfaceTextureHelper = null
        runCatching { videoSource?.dispose() }
        videoSource = null
        runCatching { audioDataChannel?.close() }
        audioDataChannel = null
        runCatching { controlDataChannel?.close() }
        controlDataChannel = null
        runCatching { peerConnection?.close() }
        peerConnection = null
        hasRemoteDescription = false
        synchronized(pendingRemoteIce) { pendingRemoteIce.clear() }
        _remoteVideoTrack.value = null
        _role.value = ScreenShareRole.IDLE
        _status.value = "Idle"
        activeSessionId = null
    }

    private fun createPeerConnection(turnUrl: String, turnUser: String, turnPass: String): PeerConnection? {
        val servers = mutableListOf(
            PeerConnection.IceServer.builder(
                listOf("stun:stun.l.google.com:19302", "stun:stun1.l.google.com:19302")
            ).createIceServer()
        )
        if (turnUrl.isNotBlank()) {
            val builder = PeerConnection.IceServer.builder(turnUrl.trim())
            if (turnUser.isNotBlank()) builder.setUsername(turnUser.trim())
            if (turnPass.isNotEmpty()) builder.setPassword(turnPass)
            servers.add(builder.createIceServer())
        }
        val rtcConfig = PeerConnection.RTCConfiguration(servers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }
        return factory.createPeerConnection(rtcConfig, pcObserver)
    }

    private fun drainPendingIce() {
        val queued = synchronized(pendingRemoteIce) {
            val copy = ArrayList(pendingRemoteIce)
            pendingRemoteIce.clear()
            copy
        }
        val pc = peerConnection ?: return
        queued.forEach { pc.addIceCandidate(it) }
    }

    private fun sendAudioPacket(data: ByteArray) {
        val dc = audioDataChannel ?: return
        if (dc.state() != DataChannel.State.OPEN) return
        // Drop packet if buffer exceeds 64 KB to prevent memory bloat under stall.
        if (dc.bufferedAmount() >= 64_000L) return
        dc.send(DataChannel.Buffer(ByteBuffer.wrap(data), true))
    }

    private fun targetCaptureSize(): Pair<Int, Int> {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm?.defaultDisplay?.getRealMetrics(metrics)
        val srcW = metrics.widthPixels.coerceAtLeast(720)
        val srcH = metrics.heightPixels.coerceAtLeast(1280)
        val maxSide = 1920
        val scale = (maxSide.toFloat() / maxOf(srcW, srcH).toFloat()).coerceAtMost(1f)
        val w = ((srcW * scale).toInt() and 1.inv()).coerceAtLeast(2)
        val h = ((srcH * scale).toInt() and 1.inv()).coerceAtLeast(2)
        return w to h
    }

    private val pcObserver = object : PeerConnection.Observer {
        override fun onSignalingChange(state: PeerConnection.SignalingState?) {}
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
            when (state) {
                PeerConnection.IceConnectionState.CONNECTED,
                PeerConnection.IceConnectionState.COMPLETED ->
                    _status.value = if (_role.value == ScreenShareRole.SHARING) "Sharing screen (P2P live)" else "Viewing Mac screen (P2P live)"
                PeerConnection.IceConnectionState.FAILED ->
                    _status.value = "Connection failed (try TURN relay in Settings)"
                PeerConnection.IceConnectionState.DISCONNECTED ->
                    _status.value = "Reconnecting stream..."
                else -> Unit
            }
        }
        override fun onIceConnectionReceivingChange(receiving: Boolean) {}
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {}
        override fun onIceCandidate(candidate: IceCandidate?) {
            val sid = activeSessionId ?: return
            candidate ?: return
            onIceCandidate(
                RtcIcePayload(
                    sessionId = sid,
                    candidate = candidate.sdp,
                    sdpMid = candidate.sdpMid,
                    sdpMLineIndex = candidate.sdpMLineIndex
                )
            )
        }
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}
        override fun onAddStream(stream: MediaStream?) {
            stream?.videoTracks?.firstOrNull()?.let { _remoteVideoTrack.value = it }
        }
        override fun onRemoveStream(stream: MediaStream?) {}
        override fun onDataChannel(dataChannel: DataChannel?) {
            when (dataChannel?.label()) {
                AUDIO_CHANNEL_LABEL -> {
                    dataChannel.registerObserver(dataChannelObserver)
                    audioDataChannel = dataChannel
                }
                CONTROL_CHANNEL_LABEL -> {
                    dataChannel.registerObserver(controlChannelObserver)
                    controlDataChannel = dataChannel
                }
            }
        }
        override fun onRenegotiationNeeded() {}
        override fun onAddTrack(receiver: RtpReceiver?, mediaStreams: Array<out MediaStream>?) {
            val video = receiver?.track() as? VideoTrack
            if (video != null) _remoteVideoTrack.value = video
        }
    }

    private val dataChannelObserver = object : DataChannel.Observer {
        override fun onBufferedAmountChange(previousAmount: Long) {}
        override fun onStateChange() {}
        override fun onMessage(buffer: DataChannel.Buffer?) {
            if (buffer == null || !buffer.binary || _role.value != ScreenShareRole.VIEWING) return
            val bytes = ByteArray(buffer.data.remaining())
            buffer.data.get(bytes)
            audioPlayer.enqueuePcm(bytes)
        }
    }

    private val controlChannelObserver = object : DataChannel.Observer {
        override fun onBufferedAmountChange(previousAmount: Long) {}
        override fun onStateChange() {}
        override fun onMessage(buffer: DataChannel.Buffer?) {
            if (buffer == null || buffer.binary) return
            val bytes = ByteArray(buffer.data.remaining())
            buffer.data.get(bytes)
            val event = runCatching {
                WireJson.decodeFromString(RemoteControlEvent.serializer(), bytes.toString(Charsets.UTF_8))
            }.getOrNull() ?: return
            BeamLinkAccessibilityService.instance?.executeControlEvent(event)
        }
    }

    private open class SimpleSdpObserver : SdpObserver {
        override fun onCreateSuccess(desc: SessionDescription) {}
        override fun onSetSuccess() {}
        override fun onCreateFailure(error: String?) {}
        override fun onSetFailure(error: String?) {}
    }

    companion object {
        const val AUDIO_CHANNEL_LABEL = "beamlink-audio"
        const val CONTROL_CHANNEL_LABEL = "beamlink-control"
    }
}

