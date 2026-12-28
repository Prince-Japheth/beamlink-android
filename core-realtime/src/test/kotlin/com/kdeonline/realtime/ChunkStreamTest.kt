package com.kdeonline.realtime

import com.kdeonline.protocol.crypto.EnvelopeCipher
import com.kdeonline.protocol.crypto.KeyDerivation
import com.kdeonline.protocol.model.TransferInitPayload
import com.kdeonline.protocol.model.TransferKind
import com.kdeonline.realtime.transfer.ChunkReceiveResult
import com.kdeonline.realtime.transfer.ChunkStreamReceiver
import com.kdeonline.realtime.transfer.ChunkStreamSender
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files

class ChunkStreamTest {
    @Test
    fun outOfOrderChunksReassembleAndVerifySha256() {
        val tmpDir = Files.createTempDirectory("kde-chunk-test").toFile()
        try {
            val payload = ByteArray(300_000) { i -> (i % 251).toByte() }
            val src = File(tmpDir, "sample.bin").apply { writeBytes(payload) }
            val keys = KeyDerivation.derive(KeyDerivation.generateMasterSecret())

            val spec = ChunkStreamSender.prepareFile(
                file = src,
                kind = TransferKind.SHARE_MEDIA,
                fileName = "sample.bin",
                mimeType = "application/octet-stream",
                putInClipboard = false
            )
            assertEquals(4, spec.totalChunks)

            val receiver = ChunkStreamReceiver(File(tmpDir, "stage"))
            val destDir = File(tmpDir, "dest")
            receiver.beginTransfer(
                TransferInitPayload(
                    transferId = spec.transferId,
                    kind = spec.kind,
                    fileName = spec.fileName,
                    mimeType = spec.mimeType,
                    totalBytes = spec.totalBytes,
                    totalChunks = spec.totalChunks,
                    chunkSize = spec.chunkSize,
                    sha256 = spec.sha256,
                    putInClipboard = false
                ),
                maxBytes = 10_000_000L
            )

            RandomAccessFile(src, "r").use { raf ->
                fun readChunk(idx: Int): ByteArray {
                    val buf = ByteArray(spec.chunkSize)
                    raf.seek(idx.toLong() * spec.chunkSize)
                    var total = 0
                    while (total < spec.chunkSize) {
                        val n = raf.read(buf, total, spec.chunkSize - total)
                        if (n <= 0) break
                        total += n
                    }
                    return buf.copyOf(total)
                }

                for (idx in listOf(3, 1, 0)) {
                    val frame = EnvelopeCipher.sealChunk(readChunk(idx), keys, "mac-1", spec.transferId, idx, spec.totalChunks)
                    val raw = EnvelopeCipher.openChunk(frame, keys)
                    receiver.appendChunk(spec.transferId, idx, spec.totalChunks, raw, destDir)
                }

                val (premature, ack) = receiver.handleCompleteSignal(spec.transferId, destDir)
                assertNull(premature)
                assertEquals(listOf(2), ack?.missingIndices)

                val lastFrame = EnvelopeCipher.sealChunk(readChunk(2), keys, "mac-1", spec.transferId, 2, spec.totalChunks)
                val lastRaw = EnvelopeCipher.openChunk(lastFrame, keys)
                val result = receiver.appendChunk(spec.transferId, 2, spec.totalChunks, lastRaw, destDir)
                assertTrue(result is ChunkReceiveResult.Completed)
                val completed = (result as ChunkReceiveResult.Completed).transfer
                assertArrayEquals(payload, completed.file.readBytes())
            }
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}

