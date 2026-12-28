package com.kdeonline.protocol.crypto

import com.kdeonline.protocol.config.ProtocolConstants
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class DerivedKeys(
    val channelTopic: String,
    val encryptionKey: ByteArray,
    val authKey: ByteArray,
    val fingerprint: String
) {
    fun presenceKey(deviceId: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(authKey, "HmacSHA256"))
        return mac.doFinal(deviceId.toByteArray(Charsets.UTF_8)).toHexString().take(24)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DerivedKeys) return false
        return channelTopic == other.channelTopic &&
            encryptionKey.contentEquals(other.encryptionKey) &&
            authKey.contentEquals(other.authKey) &&
            fingerprint == other.fingerprint
    }

    override fun hashCode(): Int {
        var result = channelTopic.hashCode()
        result = 31 * result + encryptionKey.contentHashCode()
        result = 31 * result + authKey.contentHashCode()
        result = 31 * result + fingerprint.hashCode()
        return result
    }
}

object KeyDerivation {
    private val secureRandom = SecureRandom()

    fun generateMasterSecret(): ByteArray {
        val bytes = ByteArray(32)
        secureRandom.nextBytes(bytes)
        return bytes
    }

    fun derive(masterSecret: ByteArray): DerivedKeys {
        require(masterSecret.size == 32) {
            "Expected 32-byte master secret, received ${masterSecret.size} bytes."
        }
        val salt = ProtocolConstants.HKDF_SALT.toByteArray(Charsets.UTF_8)
        val topicBytes = hkdfSha256(masterSecret, salt, ProtocolConstants.TOPIC_INFO.toByteArray(Charsets.UTF_8), 32)
        val encBytes = hkdfSha256(masterSecret, salt, ProtocolConstants.AEAD_KEY_INFO.toByteArray(Charsets.UTF_8), 32)
        val macBytes = hkdfSha256(masterSecret, salt, ProtocolConstants.MAC_KEY_INFO.toByteArray(Charsets.UTF_8), 32)

        val topicHex = topicBytes.toHexString().take(32)
        val fingerprint = sha256Hex(masterSecret).take(8).uppercase()

        return DerivedKeys(
            channelTopic = "kdeonline-v1-$topicHex",
            encryptionKey = encBytes,
            authKey = macBytes,
            fingerprint = fingerprint
        )
    }

    /** RFC 5869 HKDF-SHA256 Extract + Expand (32-byte output). */
    private fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, outputLength: Int): ByteArray {
        val prkMac = Mac.getInstance("HmacSHA256")
        val actualSalt = if (salt.isEmpty()) ByteArray(32) else salt
        prkMac.init(SecretKeySpec(actualSalt, "HmacSHA256"))
        val prk = prkMac.doFinal(ikm)

        val expandMac = Mac.getInstance("HmacSHA256")
        expandMac.init(SecretKeySpec(prk, "HmacSHA256"))

        val result = ByteArray(outputLength)
        var t = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < outputLength) {
            expandMac.reset()
            if (t.isNotEmpty()) expandMac.update(t)
            expandMac.update(info)
            expandMac.update(counter.toByte())
            t = expandMac.doFinal()
            val copyLen = minOf(t.size, outputLength - offset)
            System.arraycopy(t, 0, result, offset, copyLen)
            offset += copyLen
            counter++
        }
        return result
    }
}

object PairingCode {
    fun encode(masterSecret: ByteArray): String {
        require(masterSecret.size == 32) { "Master secret must be 32 bytes." }
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(masterSecret)
        return ProtocolConstants.PAIRING_PREFIX + encoded
    }

    fun decode(code: String): ByteArray {
        val trimmed = code.trim()
        require(trimmed.startsWith(ProtocolConstants.PAIRING_PREFIX)) {
            "Pairing code must start with ${ProtocolConstants.PAIRING_PREFIX}."
        }
        val payload = trimmed.removePrefix(ProtocolConstants.PAIRING_PREFIX)
        val decoded = Base64.getUrlDecoder().decode(payload)
        require(decoded.size == 32) {
            "Expected a 32-byte secret, received ${decoded.size} bytes."
        }
        return decoded
    }
}

fun ByteArray.toHexString(): String {
    val chars = CharArray(size * 2)
    val hex = "0123456789abcdef"
    for (i in indices) {
        val v = this[i].toInt() and 0xFF
        chars[i * 2] = hex[v ushr 4]
        chars[i * 2 + 1] = hex[v and 0x0F]
    }
    return String(chars)
}

fun String.hexToByteArray(): ByteArray {
    val clean = trim()
    require(clean.length % 2 == 0) { "Hex string must have even length." }
    return ByteArray(clean.length / 2) { i ->
        clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
    }
}

fun sha256Hex(bytes: ByteArray): String {
    return MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
}

