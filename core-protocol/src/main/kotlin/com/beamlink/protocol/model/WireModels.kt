package com.beamlink.protocol.model

import com.beamlink.protocol.config.ProtocolConstants
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable
data class EncryptedEnvelope(
    val v: Int,
    val id: String,
    val sid: String,
    val ts: Long,
    val n: String,
    val ct: String
)

@Serializable
data class EncryptedChunkFrame(
    val v: Int,
    val tid: String,
    val sid: String,
    val i: Int,
    val t: Int,
    val ts: Long,
    val n: String,
    val ct: String
)

@Serializable
enum class TransferKind {
    @SerialName("clipboard_image") CLIPBOARD_IMAGE,
    @SerialName("clipboard_file") CLIPBOARD_FILE,
    @SerialName("clipboard_text_large") CLIPBOARD_TEXT_LARGE,
    @SerialName("share_media") SHARE_MEDIA,
    @SerialName("share_file") SHARE_FILE,
    @SerialName("voice_note") VOICE_NOTE
}

@Serializable
data class HelloPayload(
    val type: String = "hello",
    val deviceName: String,
    val platform: String,
    val appVersion: String = ProtocolConstants.APP_VERSION,
    val capabilities: List<String> = listOf("clipboard", "media", "ping", "share"),
    val replyExpected: Boolean
)

@Serializable
data class PingPayload(
    val type: String = "ping",
    val message: String = "Ping!"
)

@Serializable
data class PongPayload(
    val type: String = "pong",
    val message: String = "Pong!"
)

@Serializable
data class ClipTextPayload(
    val type: String = "clip_text",
    val text: String,
    val hash: String,
    val originTs: Long,
    val forceNotify: Boolean = false
)

@Serializable
data class ClipRequestPayload(
    val type: String = "clip_request",
    val requestId: String = java.util.UUID.randomUUID().toString().lowercase()
)

@Serializable
data class NotificationMirrorPayload(
    val type: String = "notification_mirror",
    val id: String = java.util.UUID.randomUUID().toString().lowercase(),
    val appName: String,
    val packageName: String,
    val title: String,
    val body: String,
    val postTs: Long = System.currentTimeMillis(),
    val appIconBase64: String? = null
)

@Serializable
data class RemoteFileEntry(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val sizeBytes: Long = 0L
)

@Serializable
data class FileListRequestPayload(
    val type: String = "file_list_req",
    val requestId: String = java.util.UUID.randomUUID().toString().lowercase(),
    val path: String = ""
)

@Serializable
data class FileListResponsePayload(
    val type: String = "file_list_res",
    val requestId: String,
    val path: String,
    val entries: List<RemoteFileEntry> = emptyList(),
    val error: String? = null
)

@Serializable
data class FileDownloadRequestPayload(
    val type: String = "file_download_req",
    val path: String
)

@Serializable
data class CallStatePayload(
    val type: String = "call_state",
    val state: String,
    val number: String,
    val contactName: String? = null,
    val timestamp: Long = System.currentTimeMillis()
)

@Serializable
data class CallActionPayload(
    val type: String = "call_action",
    val action: String,
    val number: String? = null
)

@Serializable
data class SmsReceivedPayload(
    val type: String = "sms_received",
    val id: String = java.util.UUID.randomUUID().toString().lowercase(),
    val sender: String,
    val contactName: String? = null,
    val body: String,
    val timestamp: Long = System.currentTimeMillis()
)

@Serializable
data class SmsSendPayload(
    val type: String = "sms_send",
    val to: String,
    val body: String,
    val requestId: String = java.util.UUID.randomUUID().toString().lowercase()
)

@Serializable
data class SmsSendResultPayload(
    val type: String = "sms_send_result",
    val requestId: String,
    val success: Boolean,
    val error: String? = null
)

@Serializable
data class MediaStreamRequestPayload(
    val type: String = "media_stream_request",
    val mode: String = "both",
    val facing: String = "back"
)

@Serializable
data class MediaStreamStopPayload(
    val type: String = "media_stream_stop",
    val sessionId: String,
    val reason: String = "Stopped by user"
)

@Serializable
data class MediaOfferPayload(
    val type: String = "media_offer",
    val sessionId: String,
    val sdp: String,
    val hasVideo: Boolean,
    val hasAudio: Boolean,
    val mode: String = "both",
    val facing: String = "back"
)

@Serializable
data class MediaAnswerPayload(
    val type: String = "media_answer",
    val sessionId: String,
    val sdp: String
)

@Serializable
data class MediaIcePayload(
    val type: String = "media_ice",
    val sessionId: String,
    val candidate: String,
    val sdpMid: String? = null,
    val sdpMLineIndex: Int
)

@Serializable
data class TransferInitPayload(
    val type: String = "transfer_init",
    val transferId: String,
    val kind: TransferKind,
    val fileName: String,
    val mimeType: String,
    val totalBytes: Long,
    val totalChunks: Int,
    val chunkSize: Int = ProtocolConstants.CHUNK_SIZE_BYTES,
    val sha256: String,
    val putInClipboard: Boolean
)

@Serializable
data class TransferAckPayload(
    val type: String = "transfer_ack",
    val transferId: String,
    val receivedCount: Int,
    val missingIndices: List<Int>
)

@Serializable
data class TransferCompletePayload(
    val type: String = "transfer_complete",
    val transferId: String,
    val sha256: String
)

@Serializable
data class TransferCancelPayload(
    val type: String = "transfer_cancel",
    val transferId: String,
    val reason: String
)

@Serializable
data class RtcOfferPayload(
    val type: String = "rtc_offer",
    val sessionId: String,
    val sdp: String,
    val hasAudio: Boolean = true
)

@Serializable
data class RtcAnswerPayload(
    val type: String = "rtc_answer",
    val sessionId: String,
    val sdp: String
)

@Serializable
data class RtcIcePayload(
    val type: String = "rtc_ice",
    val sessionId: String,
    val candidate: String,
    val sdpMid: String? = null,
    val sdpMLineIndex: Int
)

@Serializable
data class ScreenShareStopPayload(
    val type: String = "screen_share_stop",
    val sessionId: String,
    val reason: String = "Stopped by user"
)

@Serializable
data class ScreenShareRequestPayload(
    val type: String = "screen_share_request",
    val withAudio: Boolean = true
)

@Serializable
data class RemoteControlPayload(
    val type: String = "remote_control",
    val event: RemoteControlEvent
)

@Serializable
data class RemoteControlEvent(
    val kind: String,
    val x: Double = 0.0,
    val y: Double = 0.0,
    val x2: Double = 0.0,
    val y2: Double = 0.0,
    val dx: Double = 0.0,
    val dy: Double = 0.0,
    val text: String? = null,
    val key: String? = null
)

val WireJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

sealed interface ControlMessage {
    data class Hello(val payload: HelloPayload) : ControlMessage
    data class Ping(val payload: PingPayload) : ControlMessage
    data class Pong(val payload: PongPayload) : ControlMessage
    data class ClipText(val payload: ClipTextPayload) : ControlMessage
    data class ClipRequest(val payload: ClipRequestPayload) : ControlMessage
    data class NotificationMirror(val payload: NotificationMirrorPayload) : ControlMessage
    data class FileListReq(val payload: FileListRequestPayload) : ControlMessage
    data class FileListRes(val payload: FileListResponsePayload) : ControlMessage
    data class FileDownloadReq(val payload: FileDownloadRequestPayload) : ControlMessage
    data class CallState(val payload: CallStatePayload) : ControlMessage
    data class CallAction(val payload: CallActionPayload) : ControlMessage
    data class SmsReceived(val payload: SmsReceivedPayload) : ControlMessage
    data class SmsSend(val payload: SmsSendPayload) : ControlMessage
    data class SmsSendResult(val payload: SmsSendResultPayload) : ControlMessage
    data class MediaStreamRequest(val payload: MediaStreamRequestPayload) : ControlMessage
    data class MediaStreamStop(val payload: MediaStreamStopPayload) : ControlMessage
    data class MediaOffer(val payload: MediaOfferPayload) : ControlMessage
    data class MediaAnswer(val payload: MediaAnswerPayload) : ControlMessage
    data class MediaIce(val payload: MediaIcePayload) : ControlMessage
    data class TransferInit(val payload: TransferInitPayload) : ControlMessage
    data class TransferAck(val payload: TransferAckPayload) : ControlMessage
    data class TransferComplete(val payload: TransferCompletePayload) : ControlMessage
    data class TransferCancel(val payload: TransferCancelPayload) : ControlMessage
    data class RtcOffer(val payload: RtcOfferPayload) : ControlMessage
    data class RtcAnswer(val payload: RtcAnswerPayload) : ControlMessage
    data class RtcIce(val payload: RtcIcePayload) : ControlMessage
    data class ScreenShareStop(val payload: ScreenShareStopPayload) : ControlMessage
    data class ScreenShareRequest(val payload: ScreenShareRequestPayload) : ControlMessage
    data class RemoteControl(val payload: RemoteControlPayload) : ControlMessage

    fun encodeToString(): String = when (this) {
        is Hello -> WireJson.encodeToString(HelloPayload.serializer(), payload)
        is Ping -> WireJson.encodeToString(PingPayload.serializer(), payload)
        is Pong -> WireJson.encodeToString(PongPayload.serializer(), payload)
        is ClipText -> WireJson.encodeToString(ClipTextPayload.serializer(), payload)
        is ClipRequest -> WireJson.encodeToString(ClipRequestPayload.serializer(), payload)
        is NotificationMirror -> WireJson.encodeToString(NotificationMirrorPayload.serializer(), payload)
        is FileListReq -> WireJson.encodeToString(FileListRequestPayload.serializer(), payload)
        is FileListRes -> WireJson.encodeToString(FileListResponsePayload.serializer(), payload)
        is FileDownloadReq -> WireJson.encodeToString(FileDownloadRequestPayload.serializer(), payload)
        is CallState -> WireJson.encodeToString(CallStatePayload.serializer(), payload)
        is CallAction -> WireJson.encodeToString(CallActionPayload.serializer(), payload)
        is SmsReceived -> WireJson.encodeToString(SmsReceivedPayload.serializer(), payload)
        is SmsSend -> WireJson.encodeToString(SmsSendPayload.serializer(), payload)
        is SmsSendResult -> WireJson.encodeToString(SmsSendResultPayload.serializer(), payload)
        is MediaStreamRequest -> WireJson.encodeToString(MediaStreamRequestPayload.serializer(), payload)
        is MediaStreamStop -> WireJson.encodeToString(MediaStreamStopPayload.serializer(), payload)
        is MediaOffer -> WireJson.encodeToString(MediaOfferPayload.serializer(), payload)
        is MediaAnswer -> WireJson.encodeToString(MediaAnswerPayload.serializer(), payload)
        is MediaIce -> WireJson.encodeToString(MediaIcePayload.serializer(), payload)
        is TransferInit -> WireJson.encodeToString(TransferInitPayload.serializer(), payload)
        is TransferAck -> WireJson.encodeToString(TransferAckPayload.serializer(), payload)
        is TransferComplete -> WireJson.encodeToString(TransferCompletePayload.serializer(), payload)
        is TransferCancel -> WireJson.encodeToString(TransferCancelPayload.serializer(), payload)
        is RtcOffer -> WireJson.encodeToString(RtcOfferPayload.serializer(), payload)
        is RtcAnswer -> WireJson.encodeToString(RtcAnswerPayload.serializer(), payload)
        is RtcIce -> WireJson.encodeToString(RtcIcePayload.serializer(), payload)
        is ScreenShareStop -> WireJson.encodeToString(ScreenShareStopPayload.serializer(), payload)
        is ScreenShareRequest -> WireJson.encodeToString(ScreenShareRequestPayload.serializer(), payload)
        is RemoteControl -> WireJson.encodeToString(RemoteControlPayload.serializer(), payload)
    }

    companion object {
        fun decodeFromString(json: String): ControlMessage {
            val type = WireJson.parseToJsonElement(json).jsonObject["type"]?.jsonPrimitive?.content
                ?: error("Control message missing 'type' field.")
            return when (type) {
                "hello" -> Hello(WireJson.decodeFromString(HelloPayload.serializer(), json))
                "ping" -> Ping(WireJson.decodeFromString(PingPayload.serializer(), json))
                "pong" -> Pong(WireJson.decodeFromString(PongPayload.serializer(), json))
                "clip_text" -> ClipText(WireJson.decodeFromString(ClipTextPayload.serializer(), json))
                "clip_request" -> ClipRequest(WireJson.decodeFromString(ClipRequestPayload.serializer(), json))
                "notification_mirror" -> NotificationMirror(WireJson.decodeFromString(NotificationMirrorPayload.serializer(), json))
                "file_list_req" -> FileListReq(WireJson.decodeFromString(FileListRequestPayload.serializer(), json))
                "file_list_res" -> FileListRes(WireJson.decodeFromString(FileListResponsePayload.serializer(), json))
                "file_download_req" -> FileDownloadReq(WireJson.decodeFromString(FileDownloadRequestPayload.serializer(), json))
                "call_state" -> CallState(WireJson.decodeFromString(CallStatePayload.serializer(), json))
                "call_action" -> CallAction(WireJson.decodeFromString(CallActionPayload.serializer(), json))
                "sms_received" -> SmsReceived(WireJson.decodeFromString(SmsReceivedPayload.serializer(), json))
                "sms_send" -> SmsSend(WireJson.decodeFromString(SmsSendPayload.serializer(), json))
                "sms_send_result" -> SmsSendResult(WireJson.decodeFromString(SmsSendResultPayload.serializer(), json))
                "media_stream_request" -> MediaStreamRequest(WireJson.decodeFromString(MediaStreamRequestPayload.serializer(), json))
                "media_stream_stop" -> MediaStreamStop(WireJson.decodeFromString(MediaStreamStopPayload.serializer(), json))
                "media_offer" -> MediaOffer(WireJson.decodeFromString(MediaOfferPayload.serializer(), json))
                "media_answer" -> MediaAnswer(WireJson.decodeFromString(MediaAnswerPayload.serializer(), json))
                "media_ice" -> MediaIce(WireJson.decodeFromString(MediaIcePayload.serializer(), json))
                "transfer_init" -> TransferInit(WireJson.decodeFromString(TransferInitPayload.serializer(), json))
                "transfer_ack" -> TransferAck(WireJson.decodeFromString(TransferAckPayload.serializer(), json))
                "transfer_complete" -> TransferComplete(WireJson.decodeFromString(TransferCompletePayload.serializer(), json))
                "transfer_cancel" -> TransferCancel(WireJson.decodeFromString(TransferCancelPayload.serializer(), json))
                "rtc_offer" -> RtcOffer(WireJson.decodeFromString(RtcOfferPayload.serializer(), json))
                "rtc_answer" -> RtcAnswer(WireJson.decodeFromString(RtcAnswerPayload.serializer(), json))
                "rtc_ice" -> RtcIce(WireJson.decodeFromString(RtcIcePayload.serializer(), json))
                "screen_share_stop" -> ScreenShareStop(WireJson.decodeFromString(ScreenShareStopPayload.serializer(), json))
                "screen_share_request" -> ScreenShareRequest(WireJson.decodeFromString(ScreenShareRequestPayload.serializer(), json))
                "remote_control" -> RemoteControl(WireJson.decodeFromString(RemoteControlPayload.serializer(), json))
                else -> error("Unknown control message type: $type")
            }
        }
    }
}

