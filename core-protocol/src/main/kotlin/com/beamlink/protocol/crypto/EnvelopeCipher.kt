package com.kdeonline.protocol.crypto

import com.kdeonline.protocol.config.ProtocolConstants
import com.kdeonline.protocol.model.EncryptedChunkFrame
import com.kdeonline.protocol.model.EncryptedEnvelope
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object EnvelopeCipher {
    private const val NONCE_LENGTH = 12
    private const val TAG_BITS = 128
    private const val TAG_BYTES = 16
    private val secureRandom = SecureRandom()

    fun messageAAD(
        channelTopic: String,
        senderId: String,
        messageId: String,
        timestampMs: Long
    ): ByteArray = "kdeonline:v1|$channelTopic|$senderId|$messageId|$timestampMs".toByteArray(Charsets.UTF_8)

    fun chunkAAD(
        channelTopic: String,
        senderId: String,
        transferId: String,
        index: Int,
        total: Int
    ): ByteArray = "kdeonline:v1|$channelTopic|$senderId|$transferId|$index|$total".toByteArray(Charsets.UTF_8)

    fun sealEnvelope(
        plaintext: ByteArray,
        keys: DerivedKeys,
        senderId: String,
        messageId: String = java.util.UUID.randomUUID().toString().lowercase(),
        timestampMs: Long = System.currentTimeMillis()
    ): EncryptedEnvelope {
        val aad = messageAAD(keys.channelTopic, senderId, messageId, timestampMs)
        val (nonce, ctWithTag) = encrypt(plaintext, keys.encryptionKey, aad)
        val encoder = Base64.getEncoder()
        return EncryptedEnvelope(
            v = ProtocolConstants.PROTOCOL_VERSION,
            id = messageId,
            sid = senderId,
            ts = timestampMs,
            n = encoder.encodeToString(nonce),
            ct = encoder.encodeToString(ctWithTag)
        )
    }

    fun openEnvelope(envelope: EncryptedEnvelope, keys: DerivedKeys): ByteArray {
        require(envelope.v == ProtocolConstants.PROTOCOL_VERSION) {
            "Unsupported wire protocol version: ${envelope.v}"
        }
        val aad = messageAAD(keys.channelTopic, envelope.sid, envelope.id, envelope.ts)
        return decrypt(envelope.n, envelope.ct, keys.encryptionKey, aad)
    }

    fun sealChunk(
        rawBytes: ByteArray,
        keys: DerivedKeys,
        senderId: String,
        transferId: String,
        index: Int,
        total: Int,
        timestampMs: Long = System.currentTimeMillis()
    ): EncryptedChunkFrame {
        val aad = chunkAAD(keys.channelTopic, senderId, transferId, index, total)
        val (nonce, ctWithTag) = encrypt(rawBytes, keys.encryptionKey, aad)
        val encoder = Base64.getEncoder()
        return EncryptedChunkFrame(
            v = ProtocolConstants.PROTOCOL_VERSION,
            tid = transferId,
            sid = senderId,
            i = index,
            t = total,
            ts = timestampMs,
            n = encoder.encodeToString(nonce),
            ct = encoder.encodeToString(ctWithTag)
        )
    }

    fun openChunk(frame: EncryptedChunkFrame, keys: DerivedKeys): ByteArray {
        require(frame.v == ProtocolConstants.PROTOCOL_VERSION) {
            "Unsupported wire protocol version: ${frame.v}"
        }
        val aad = chunkAAD(keys.channelTopic, frame.sid, frame.tid, frame.i, frame.t)
        return decrypt(frame.n, frame.ct, keys.encryptionKey, aad)
    }

    private fun encrypt(plaintext: ByteArray, key: ByteArray, aad: ByteArray): Pair<ByteArray, ByteArray> {
        val nonce = ByteArray(NONCE_LENGTH)
        secureRandom.nextBytes(nonce)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(aad)
        val ctWithTag = cipher.doFinal(plaintext)
        return nonce to ctWithTag
    }

    private fun decrypt(nonceBase64: String, ctBase64: String, key: ByteArray, aad: ByteArray): ByteArray {
        val decoder = Base64.getDecoder()
        val nonce = decoder.decode(nonceBase64)
        require(nonce.size == NONCE_LENGTH) { "Invalid AES-GCM nonce length." }
        val ctWithTag = decoder.decode(ctBase64)
        require(ctWithTag.size >= TAG_BYTES) { "Ciphertext shorter than GCM tag." }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(aad)
        return cipher.doFinal(ctWithTag)
    }
}

