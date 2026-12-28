package com.beamlink.realtime.transfer

import com.beamlink.protocol.config.ProtocolConstants
import com.beamlink.protocol.model.TransferAckPayload
import com.beamlink.protocol.model.TransferInitPayload
import com.beamlink.protocol.model.TransferKind
import com.beamlink.protocol.util.PathSanitizer
import java.io.File
import java.io.RandomAccessFile

data class CompletedIncomingTransfer(
    val transferId: String,
    val kind: TransferKind,
    val fileName: String,
    val mimeType: String,
    val totalBytes: Long,
    val file: File,
    val putInClipboard: Boolean
)

sealed interface ChunkReceiveResult {
    data class Progress(
        val transferId: String,
        val receivedBytes: Long,
        val totalBytes: Long,
        val shouldAck: TransferAckPayload?
    ) : ChunkReceiveResult

    data class Completed(
        val transfer: CompletedIncomingTransfer,
        val ack: TransferAckPayload
    ) : ChunkReceiveResult

    data object Ignored : ChunkReceiveResult
}

class ChunkStreamReceiver(
    private val stagingDirectory: File
) {
    private class IncomingSession(
        val meta: TransferInitPayload,
        val tempFile: File,
        val raf: RandomAccessFile,
        val received: BooleanArray = BooleanArray(meta.totalChunks),
        var receivedCount: Int = 0,
        var receivedBytes: Long = 0L,
        var lastActivityMs: Long = System.currentTimeMillis(),
        var stallAckAttempts: Int = 0
    )

    private val lock = Any()
    private val sessions = HashMap<String, IncomingSession>()

    fun beginTransfer(init: TransferInitPayload, maxBytes: Long) = synchronized(lock) {
        require(PathSanitizer.isAllowedTransferSize(init.totalBytes, maxBytes)) {
            "Incoming file exceeds size cap."
        }
        require(init.totalChunks >= 0 && init.chunkSize in 1..200_000) {
            "Invalid chunk geometry."
        }
        stagingDirectory.mkdirs()
        val tempFile = File(stagingDirectory, "${init.transferId}.part")
        val raf = RandomAccessFile(tempFile, "rw")
        raf.setLength(0L)
        sessions[init.transferId] = IncomingSession(init, tempFile, raf)
    }

    fun appendChunk(
        transferId: String,
        index: Int,
        total: Int,
        bytes: ByteArray,
        destinationDirectory: File
    ): ChunkReceiveResult = synchronized(lock) {
        val session = sessions[transferId] ?: return ChunkReceiveResult.Ignored
        if (index !in 0 until session.meta.totalChunks || total != session.meta.totalChunks) {
            return ChunkReceiveResult.Ignored
        }
        if (!session.received[index]) {
            session.raf.seek(index.toLong() * session.meta.chunkSize.toLong())
            session.raf.write(bytes)
            session.received[index] = true
            session.receivedCount++
            session.receivedBytes += bytes.size
            session.lastActivityMs = System.currentTimeMillis()
            session.stallAckAttempts = 0
        }

        if (session.receivedCount == session.meta.totalChunks) {
            val completed = finalizeLocked(transferId, destinationDirectory)
            val ack = TransferAckPayload(
                transferId = transferId,
                receivedCount = session.meta.totalChunks,
                missingIndices = emptyList()
            )
            return ChunkReceiveResult.Completed(completed, ack)
        }

        val ack = if (session.receivedCount % ProtocolConstants.ACK_INTERVAL_CHUNKS == 0) {
            makeAck(session)
        } else {
            null
        }
        ChunkReceiveResult.Progress(
            transferId = transferId,
            receivedBytes = minOf(session.receivedBytes, session.meta.totalBytes),
            totalBytes = session.meta.totalBytes,
            shouldAck = ack
        )
    }

    fun handleCompleteSignal(
        transferId: String,
        destinationDirectory: File
    ): Pair<CompletedIncomingTransfer?, TransferAckPayload?> = synchronized(lock) {
        val session = sessions[transferId] ?: return null to null
        if (session.receivedCount == session.meta.totalChunks) {
            val completed = finalizeLocked(transferId, destinationDirectory)
            val ack = TransferAckPayload(
                transferId = transferId,
                receivedCount = session.meta.totalChunks,
                missingIndices = emptyList()
            )
            completed to ack
        } else {
            null to makeAck(session)
        }
    }

    fun cancel(transferId: String) = synchronized(lock) {
        val session = sessions.remove(transferId) ?: return@synchronized
        runCatching { session.raf.close() }
        runCatching { session.tempFile.delete() }
    }

    /**
     * Checks active incoming sessions for stalls:
     * - After 3s of silence, returns a missing-chunk ACK to request retransmission.
     * - After 18s of silence, aborts and returns the timed-out transferId.
     */
    fun pollStalledSessions(
        nowMs: Long = System.currentTimeMillis(),
        nudgeAfterMs: Long = 3_000L,
        timeoutAfterMs: Long = 18_000L
    ): Pair<List<TransferAckPayload>, List<String>> = synchronized(lock) {
        val acks = ArrayList<TransferAckPayload>()
        val timedOut = ArrayList<String>()
        val iterator = sessions.entries.iterator()
        while (iterator.hasNext()) {
            val (id, session) = iterator.next()
            val idle = nowMs - session.lastActivityMs
            if (idle >= timeoutAfterMs) {
                runCatching { session.raf.close() }
                runCatching { session.tempFile.delete() }
                iterator.remove()
                timedOut.add(id)
            } else if (idle >= nudgeAfterMs && session.stallAckAttempts < ProtocolConstants.MAX_RETRANSMIT_ROUNDS) {
                session.stallAckAttempts++
                acks.add(makeAck(session))
            }
        }
        acks to timedOut
    }

    private fun makeAck(session: IncomingSession): TransferAckPayload {
        val missing = ArrayList<Int>()
        for (idx in 0 until session.meta.totalChunks) {
            if (!session.received[idx]) {
                missing.add(idx)
                if (missing.size >= 128) break
            }
        }
        return TransferAckPayload(
            transferId = session.meta.transferId,
            receivedCount = session.receivedCount,
            missingIndices = missing
        )
    }

    private fun finalizeLocked(transferId: String, destinationDirectory: File): CompletedIncomingTransfer {
        val session = sessions.remove(transferId) ?: error("Missing transfer session.")
        session.raf.close()

        val actualHash = ChunkStreamSender.computeSha256Streaming(session.tempFile)
        if (!actualHash.equals(session.meta.sha256, ignoreCase = true)) {
            session.tempFile.delete()
            error("SHA-256 verification failed for ${session.meta.fileName}.")
        }

        destinationDirectory.mkdirs()
        val destFile = PathSanitizer.uniqueDestinationFile(destinationDirectory, session.meta.fileName)
        if (!session.tempFile.renameTo(destFile)) {
            session.tempFile.copyTo(destFile, overwrite = true)
            session.tempFile.delete()
        }

        return CompletedIncomingTransfer(
            transferId = session.meta.transferId,
            kind = session.meta.kind,
            fileName = destFile.name,
            mimeType = session.meta.mimeType,
            totalBytes = session.meta.totalBytes,
            file = destFile,
            putInClipboard = session.meta.putInClipboard
        )
    }
}

