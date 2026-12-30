package com.beamlink.mobile.media

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.beamlink.protocol.model.MediaAnswerPayload
import com.beamlink.protocol.model.MediaIcePayload
import com.beamlink.protocol.model.MediaOfferPayload
import com.beamlink.protocol.model.MediaStreamStopPayload
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera1Enumerator
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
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
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import java.util.UUID
import java.util.concurrent.Executors

enum class MediaStreamRole {
    IDLE,
    SHARING, // Android camera/mic -> Mac
    VIEWING  // Mac camera/mic -> Android
}

/**
 * Bidirectional WebRTC camera & microphone bridge on Android.
 * Runs independently of screen sharing so both features stay clean and reliable.
 */
class CameraMicManager(
    private val context: Context,
    private val onOfferCreated: (MediaOfferPayload) -> Unit,
    private val onAnswerCreated: (MediaAnswerPayload) -> Unit,
    private val onIceCandidate: (MediaIcePayload) -> Unit,
    private val onSessionStopped: (String?) -> Unit
) {
    companion object {
        private const val TAG = "BeamLinkCamMic"
        private val DEFAULT_ICE_SERVERS = listOf(
            PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
            PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer()
        )
    }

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

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "BeamLink-CamMic").apply { isDaemon = true }
    }
    private val mainHandler = Handler(Looper.getMainLooper())

    private var peerConnection: PeerConnection? = null
    private var videoCapturer: CameraVideoCapturer? = null
    private var videoSource: VideoSource? = null
    private var localAudioSource: AudioSource? = null
    private var localAudioTrack: AudioTrack? = null
    private var remoteAudioTrack: AudioTrack? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private val pendingRemoteIce = ArrayList<IceCandidate>()
    @Volatile private var hasRemoteDescription = false
    @Volatile private var activeSessionId: String? = null

    private val _role = MutableStateFlow(MediaStreamRole.IDLE)
    val role: StateFlow<MediaStreamRole> = _role.asStateFlow()

    private val _status = MutableStateFlow("Idle")
    val status: StateFlow<String> = _status.asStateFlow()

    private val _mode = MutableStateFlow("both")
    val mode: StateFlow<String> = _mode.asStateFlow()

    private val _facing = MutableStateFlow("back")
    val facing: StateFlow<String> = _facing.asStateFlow()

    private val _isMuted = MutableStateFlow(false)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    private val _localVideoTrack = MutableStateFlow<VideoTrack?>(null)
    val localVideoTrack: StateFlow<VideoTrack?> = _localVideoTrack.asStateFlow()

    private val _remoteVideoTrack = MutableStateFlow<VideoTrack?>(null)
    val remoteVideoTrack: StateFlow<VideoTrack?> = _remoteVideoTrack.asStateFlow()

    fun startStreaming(mode: String = "both", facing: String = "back") {
        executor.execute {
            stopInternal()
            val sid = UUID.randomUUID().toString().lowercase()
            activeSessionId = sid
            _role.value = MediaStreamRole.SHARING
            _mode.value = mode
            _facing.value = facing
            _isMuted.value = false
            _status.value = "Starting ${labelForMode(mode)}..."
            hasRemoteDescription = false
            pendingRemoteIce.clear()

            val wantVideo = mode == "camera" || mode == "both"
            val wantAudio = mode == "mic" || mode == "both"

            val pc = makePeerConnection() ?: run {
                _status.value = "Could not create WebRTC peer connection."
                stopInternal()
                return@execute
            }
            peerConnection = pc

            if (wantVideo) {
                val capturer = createCameraCapturer(facing)
                if (capturer != null) {
                    videoCapturer = capturer
                    val sth = SurfaceTextureHelper.create("CamMicCapture", eglBase.eglBaseContext)
                    surfaceTextureHelper = sth
                    val vs = factory.createVideoSource(false)
                    videoSource = vs
                    capturer.initialize(sth, context, vs.capturerObserver)
                    runCatching { capturer.startCapture(1280, 720, 30) }
                        .onFailure { Log.e(TAG, "Camera startCapture failed: ${it.message}") }
                    val vt = factory.createVideoTrack("cam0", vs)
                    vt.setEnabled(true)
                    _localVideoTrack.value = vt
                    pc.addTrack(vt, listOf("beamlink-cammic"))
                } else {
                    Log.w(TAG, "No camera capturer available")
                }
            }

            if (wantAudio) {
                val constraints = MediaConstraints().apply {
                    mandatory.add(MediaConstraints.KeyValuePair("googEchoCancellation", "true"))
                    mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression", "true"))
                    mandatory.add(MediaConstraints.KeyValuePair("googAutoGainControl", "true"))
                }
                val aSrc = factory.createAudioSource(constraints)
                localAudioSource = aSrc
                val at = factory.createAudioTrack("mic0", aSrc)
                at.setEnabled(true)
                localAudioTrack = at
                pc.addTrack(at, listOf("beamlink-cammic"))
            }

            val offerConstraints = MediaConstraints().apply {
                mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "false"))
                mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "false"))
            }
            pc.createOffer(object : SimpleSdpObserver() {
                override fun onCreateSuccess(desc: SessionDescription?) {
                    desc ?: return
                    pc.setLocalDescription(object : SimpleSdpObserver() {
                        override fun onSetSuccess() {
                            _status.value = "Connecting ${labelForMode(mode)}..."
                            mainHandler.post {
                                onOfferCreated(
                                    MediaOfferPayload(
                                        sessionId = sid,
                                        sdp = desc.description,
                                        hasVideo = wantVideo && _localVideoTrack.value != null,
                                        hasAudio = wantAudio,
                                        mode = mode,
                                        facing = facing
                                    )
                                )
                            }
                        }
                    }, desc)
                }
            }, offerConstraints)
        }
    }

    fun handleRemoteOffer(payload: MediaOfferPayload) {
        executor.execute {
            stopInternal()
            activeSessionId = payload.sessionId
            _role.value = MediaStreamRole.VIEWING
            _mode.value = payload.mode
            _isMuted.value = false
            _status.value = "Receiving Mac ${labelForMode(payload.mode)}..."
            hasRemoteDescription = false
            pendingRemoteIce.clear()

            val pc = makePeerConnection() ?: run {
                stopInternal()
                return@execute
            }
            peerConnection = pc
            val remoteDesc = SessionDescription(SessionDescription.Type.OFFER, payload.sdp)
            pc.setRemoteDescription(object : SimpleSdpObserver() {
                override fun onSetSuccess() {
                    hasRemoteDescription = true
                    drainPendingIce()
                    val answerConstraints = MediaConstraints().apply {
                        mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", payload.hasVideo.toString()))
                        mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", payload.hasAudio.toString()))
                    }
                    pc.createAnswer(object : SimpleSdpObserver() {
                        override fun onCreateSuccess(answer: SessionDescription?) {
                            answer ?: return
                            pc.setLocalDescription(object : SimpleSdpObserver() {
                                override fun onSetSuccess() {
                                    mainHandler.post {
                                        onAnswerCreated(
                                            MediaAnswerPayload(
                                                sessionId = payload.sessionId,
                                                sdp = answer.description
                                            )
                                        )
                                    }
                                }
                            }, answer)
                        }
                    }, answerConstraints)
                }
            }, remoteDesc)
        }
    }

    fun handleRemoteAnswer(payload: MediaAnswerPayload) {
        executor.execute {
            if (payload.sessionId != activeSessionId) return@execute
            val pc = peerConnection ?: return@execute
            val desc = SessionDescription(SessionDescription.Type.ANSWER, payload.sdp)
            pc.setRemoteDescription(object : SimpleSdpObserver() {
                override fun onSetSuccess() {
                    hasRemoteDescription = true
                    drainPendingIce()
                }
            }, desc)
        }
    }

    fun handleRemoteIce(payload: MediaIcePayload) {
        executor.execute {
            if (payload.sessionId != activeSessionId) return@execute
            val candidate = IceCandidate(payload.sdpMid, payload.sdpMLineIndex, payload.candidate)
            if (hasRemoteDescription) {
                peerConnection?.addIceCandidate(candidate)
            } else {
                pendingRemoteIce.add(candidate)
            }
        }
    }

    fun handleRemoteStop(payload: MediaStreamStopPayload) {
        executor.execute {
            if (payload.sessionId != activeSessionId && payload.sessionId != "stop-any" && activeSessionId != null) {
                return@execute
            }
            stopInternal()
            mainHandler.post { onSessionStopped(payload.reason) }
        }
    }

    fun stop(): MediaStreamStopPayload? {
        val sid = activeSessionId ?: return null
        executor.execute { stopInternal() }
        return MediaStreamStopPayload(sessionId = sid, reason = "Stopped by Android")
    }

    fun switchCamera() {
        val cap = videoCapturer ?: return
        cap.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
            override fun onCameraSwitchDone(isFrontCamera: Boolean) {
                _facing.value = if (isFrontCamera) "front" else "back"
            }
            override fun onCameraSwitchError(errorDescription: String?) {
                Log.w(TAG, "switchCamera error: $errorDescription")
            }
        })
    }

    fun toggleMute() {
        val next = !_isMuted.value
        _isMuted.value = next
        if (_role.value == MediaStreamRole.SHARING) {
            localAudioTrack?.setEnabled(!next)
        } else {
            remoteAudioTrack?.setEnabled(!next)
        }
    }

    private fun stopInternal() {
        activeSessionId = null
        hasRemoteDescription = false
        pendingRemoteIce.clear()
        runCatching { videoCapturer?.stopCapture() }
        runCatching { videoCapturer?.dispose() }
        videoCapturer = null
        runCatching { surfaceTextureHelper?.dispose() }
        surfaceTextureHelper = null
        runCatching { videoSource?.dispose() }
        videoSource = null
        runCatching { localAudioTrack?.dispose() }
        localAudioTrack = null
        runCatching { localAudioSource?.dispose() }
        localAudioSource = null
        remoteAudioTrack = null
        runCatching { peerConnection?.close() }
        runCatching { peerConnection?.dispose() }
        peerConnection = null
        _localVideoTrack.value = null
        _remoteVideoTrack.value = null
        _isMuted.value = false
        _role.value = MediaStreamRole.IDLE
        _status.value = "Idle"
    }

    private fun drainPendingIce() {
        val pc = peerConnection ?: return
        for (c in pendingRemoteIce) pc.addIceCandidate(c)
        pendingRemoteIce.clear()
    }

    private fun makePeerConnection(): PeerConnection? {
        val config = PeerConnection.RTCConfiguration(DEFAULT_ICE_SERVERS).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }
        return factory.createPeerConnection(config, object : PeerConnection.Observer {
            override fun onSignalingChange(state: PeerConnection.SignalingState?) {}
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
                when (state) {
                    PeerConnection.IceConnectionState.CONNECTED,
                    PeerConnection.IceConnectionState.COMPLETED -> {
                        _status.value = if (_role.value == MediaStreamRole.SHARING) {
                            "Streaming ${labelForMode(_mode.value)} to Mac"
                        } else {
                            "Viewing Mac ${labelForMode(_mode.value)}"
                        }
                    }
                    PeerConnection.IceConnectionState.FAILED,
                    PeerConnection.IceConnectionState.CLOSED -> {
                        if (_role.value != MediaStreamRole.IDLE) {
                            stopInternal()
                            mainHandler.post { onSessionStopped("Camera/Mic connection closed.") }
                        }
                    }
                    else -> Unit
                }
            }
            override fun onIceConnectionReceivingChange(receiving: Boolean) {}
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {}
            override fun onIceCandidate(candidate: IceCandidate?) {
                val sid = activeSessionId ?: return
                candidate ?: return
                mainHandler.post {
                    onIceCandidate(
                        MediaIcePayload(
                            sessionId = sid,
                            candidate = candidate.sdp,
                            sdpMid = candidate.sdpMid,
                            sdpMLineIndex = candidate.sdpMLineIndex
                        )
                    )
                }
            }
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}
            override fun onAddStream(stream: MediaStream?) {
                stream?.videoTracks?.firstOrNull()?.let { _remoteVideoTrack.value = it }
                stream?.audioTracks?.firstOrNull()?.let {
                    remoteAudioTrack = it
                    it.setEnabled(!_isMuted.value)
                }
            }
            override fun onRemoveStream(stream: MediaStream?) {}
            override fun onDataChannel(channel: DataChannel?) {}
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {
                val track = receiver?.track()
                if (track is VideoTrack) {
                    _remoteVideoTrack.value = track
                } else if (track is AudioTrack) {
                    remoteAudioTrack = track
                    track.setEnabled(!_isMuted.value)
                }
            }
        })
    }

    private fun createCameraCapturer(facing: String): CameraVideoCapturer? {
        val wantFront = facing.equals("front", ignoreCase = true)
        val enumerator = if (Camera2Enumerator.isSupported(context)) {
            Camera2Enumerator(context)
        } else {
            Camera1Enumerator(true)
        }
        val names = enumerator.deviceNames
        val preferred = names.firstOrNull { if (wantFront) enumerator.isFrontFacing(it) else enumerator.isBackFacing(it) }
            ?: names.firstOrNull()
            ?: return null
        return enumerator.createCapturer(preferred, null)
    }

    private fun labelForMode(mode: String): String = when (mode) {
        "camera" -> "camera"
        "mic" -> "mic"
        else -> "camera & mic"
    }

    private open class SimpleSdpObserver : SdpObserver {
        override fun onCreateSuccess(desc: SessionDescription?) {}
        override fun onSetSuccess() {}
        override fun onCreateFailure(error: String?) { Log.w(TAG, "SDP create failed: $error") }
        override fun onSetFailure(error: String?) { Log.w(TAG, "SDP set failed: $error") }
    }
}

