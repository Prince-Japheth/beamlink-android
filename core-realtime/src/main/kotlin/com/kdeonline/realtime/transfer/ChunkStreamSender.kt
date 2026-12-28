package com.kdeonline.realtime.transfer

import com.kdeonline.protocol.config.ProtocolConstants
import com.kdeonline.protocol.crypto.DerivedKeys
import com.kdeonline.protocol.crypto.EnvelopeCipher
import com.kdeonline.protocol.crypto.toHexString
import com.kdeonline.protocol.model.ControlMessage
import com.kdeonline.protocol.model.EncryptedChunkFrame
import com.kdeonline.protocol.model.TransferAckPayload
import com.kdeonline.protocol.model.TransferCancelPayload
import com.kdeonline.protocol.model.TransferCompletePayload
import com.kdeonline.protocol.model.TransferInitPayload
import com.kdeonline.protocol.model.TransferKind
import com.kdeonline.protocol.util.PathSanitizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class OutgoingChunkSpec(
    val transferId: String,
    val file: File,
    val kind: TransferKind,
    val fileName: String,
    val mimeType: String,
    val totalBytes: Long,
    val totalChunks: Int,
    val chunkSize: Int,
    val sha256: String,
    val putInClipboard: Boolean,
    val deleteWhenFinished: Boolean
)

class ChunkStreamSender {
    private data class ActiveSend(
        val spec: OutgoingChunkSpec,
        @Volatile var cancelled: Boolean = false,
        @Volatile var completed: Boolean = false,
        @Volatile var retransmitRounds: Int = 0,
        @Volatile var pendingMissing: List<Int> = emptyList()
    )

    private val active = ConcurrentHashMap<String, ActiveSend>()

    suspend fun send(
        spec: OutgoingChunkSpec,
        keys: DerivedKeys,
        senderId: String,
        paceMs: Long = ProtocolConstants.CHUNK_PACE_MS,
        sendMessage: suspend (ControlMessage) -> Boolean,
        sendChunk: suspend (EncryptedChunkFrame) -> Boolean,
        onProgress: (id: String, bytes: Long, total: Long) -> Unit
    ) {
        val state = ActiveSend(spec)
        active[spec.transferId] = state
        try {
            val init = TransferInitPayload(
                transferId = spec.transferId,
                kind = spec.kind,
                fileName = spec.fileName,
                mimeType = spec.mimeType,
                totalBytes = spec.totalBytes,
                totalChunks = spec.totalChunks,
                chunkSize = spec.chunkSize,
                sha256 = spec.sha256,
                putInClipboard = spec.putInClipboard
            )
            check(sendMessage(ControlMessage.TransferInit(init))) { "Failed to send transfer_init." }

            val buffer = ByteArray(spec.chunkSize)
            RandomAccessFile(spec.file, "r").use { raf ->
                var sentBytes = 0L
                for (index in 0 until spec.totalChunks) {
                    if (state.cancelled) throw CancellationException("Transfer cancelled")
                    val bytes = readChunk(raf, index, spec.chunkSize, buffer)
                    val frame = EnvelopeCipher.sealChunk(
                        rawBytes = bytes,
                        keys = keys,
                        senderId = senderId,
                        transferId = spec.transferId,
                        index = index,
                        total = spec.totalChunks
                    )
                    check(sendChunk(frame)) { "Failed to send chunk $index." }
                    sentBytes += bytes.size
                    onProgress(spec.transferId, minOf(sentBytes, spec.totalBytes), spec.totalBytes)
                    if (paceMs > 0L && index + 1 < spec.totalChunks) {
                        delay(paceMs)
                    }
                }

                sendMessage(
                    ControlMessage.TransferComplete(
                        TransferCompletePayload(transferId = spec.transferId, sha256 = spec.sha256)
                    )
                )

                val deadlineMs = System.currentTimeMillis() + 15_000L
                while (System.currentTimeMillis() < deadlineMs) {
                    if (state.cancelled) throw CancellationException("Transfer cancelled")
                    if (state.completed) break
                    val missing = state.pendingMissing
                    if (missing.isNotEmpty() && state.retransmitRounds < ProtocolConstants.MAX_RETRANSMIT_ROUNDS) {
                        state.pendingMissing = emptyList()
                        state.retransmitRounds++
                        for (idx in missing) {
                            if (idx in 0 until spec.totalChunks) {
                                val bytes = readChunk(raf, idx, spec.chunkSize, buffer)
                                val frame = EnvelopeCipher.sealChunk(
                                    rawBytes = bytes,
                                    keys = keys,
                                    senderId = senderId,
                                    transferId = spec.transferId,
                                    index = idx,
                                    total = spec.totalChunks
                                )
                                sendChunk(frame)
                                if (paceMs > 0L) delay(paceMs)
                            }
                        }
                        sendMessage(
                            ControlMessage.TransferComplete(
                                TransferCompletePayload(transferId = spec.transferId, sha256 = spec.sha256)
                            )
                        )
                    }
                    delay(250L)
                }
            }
            onProgress(spec.transferId, spec.totalBytes, spec.totalBytes)
        } finally {
            active.remove(spec.transferId)
            if (spec.deleteWhenFinished) {
                runCatching { spec.file.delete() }
            }
        }
    }

    fun handleAck(ack: TransferAckPayload) {
        val state = active[ack.transferId] ?: return
        if (ack.missingIndices.isEmpty() && ack.receivedCount >= state.spec.totalChunks) {
            state.completed = true
        } else {
            state.pendingMissing = ack.missingIndices
        }
    }

    fun handleCancel(cancel: TransferCancelPayload) {
        active[cancel.transferId]?.cancelled = true
    }

    fun cancelLocal(transferId: String) {
        active[transferId]?.cancelled = true
    }

    private fun readChunk(raf: RandomAccessFile, index: Int, chunkSize: Int, buffer: ByteArray): ByteArray {
        raf.seek(index.toLong() * chunkSize.toLong())
        var readTotal = 0
        while (readTotal < chunkSize) {
            val n = raf.read(buffer, readTotal, chunkSize - readTotal)
            if (n <= 0) break
            readTotal += n
        }
        return if (readTotal == buffer.size) buffer.copyOf() else buffer.copyOf(readTotal)
    }

    companion object {
        fun prepareFile(
            file: File,
            kind: TransferKind,
            fileName: String? = null,
            mimeType: String,
            putInClipboard: Boolean,
            chunkSize: Int = ProtocolConstants.CHUNK_SIZE_BYTES,
            deleteWhenFinished: Boolean = false,
            maxBytes: Long = ProtocolConstants.DEFAULT_MAX_TRANSFER_BYTES
        ): OutgoingChunkSpec {
            val totalBytes = file.length()
            require(PathSanitizer.isAllowedTransferSize(totalBytes, maxBytes)) {
                "File exceeds maximum allowed transfer size."
            }
            val sha = computeSha256Streaming(file)
            val totalChunks = if (totalBytes == 0L) 0 else ((totalBytes + chunkSize - 1L) / chunkSize).toInt()
            val safeName = PathSanitizer.sanitizeFileName(fileName ?: file.name)
            return OutgoingChunkSpec(
                transferId = UUID.randomUUID().toString().lowercase(),
                file = file,
                kind = kind,
                fileName = safeName,
                mimeType = mimeType,
                totalBytes = totalBytes,
                totalChunks = totalChunks,
                chunkSize = chunkSize,
                sha256 = sha,
                putInClipboard = putInClipboard,
                deleteWhenFinished = deleteWhenFinished
            )
        }

        fun computeSha256Streaming(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(65_536)
            file.inputStream().use { input ->
                while (true) {
                    val n = input.read(buffer)
                    if (n <= 0) break
                    digest.update(buffer, 0, n)
                }
            }
            return digest.digest().toHexString()
        }
    }
}

