package com.kdeonline.protocol

import com.kdeonline.protocol.crypto.EnvelopeCipher
import com.kdeonline.protocol.crypto.KeyDerivation
import com.kdeonline.protocol.crypto.PairingCode
import com.kdeonline.protocol.crypto.ReplayGuard
import com.kdeonline.protocol.crypto.hexToByteArray
import com.kdeonline.protocol.crypto.toHexString
import com.kdeonline.protocol.model.ClipTextPayload
import com.kdeonline.protocol.model.ControlMessage
import com.kdeonline.protocol.model.EncryptedEnvelope
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CryptoInteropTest {
    private val vectorHex = "000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f"

    @Test
    fun keyDerivationMatchesMacOSVectorExactly() {
        val secret = vectorHex.hexToByteArray()
        val keys = KeyDerivation.derive(secret)

        // Exact vectors verified against Swift CryptoKit KDECoreTests
        assertEquals("kdeonline-v1-69f350cc8c5abe4d27743166e01f834d", keys.channelTopic)
        assertEquals("17b70284d57d9b529ae720568206b4c704c59ab6e7d3b30c44217cf40de3e6dc", keys.encryptionKey.toHexString())
        assertEquals("f416b305de59b596863af43ff19236f5970c394f0fab4bc6c7f17f7ddeb71344", keys.authKey.toHexString())
        assertEquals("630DCD29", keys.fingerprint)
        assertEquals("92ba41481535711596c67a96", keys.presenceKey("device-a"))
        assertEquals("KDE1-AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8", PairingCode.encode(secret))
        assertArrayEquals(secret, PairingCode.decode(PairingCode.encode(secret)))
    }

    @Test
    fun envelopeSealOpenAndTamperRejection() {
        val keys = KeyDerivation.derive(vectorHex.hexToByteArray())
        val msg = ControlMessage.ClipText(
            ClipTextPayload(
                text = "Hello from KDE Online 🔒",
                hash = "abc123",
                originTs = 1_700_000_000_000L,
                forceNotify = true
            )
        )
        val env = EnvelopeCipher.sealEnvelope(
            plaintext = msg.encodeToString().toByteArray(Charsets.UTF_8),
            keys = keys,
            senderId = "android-1",
            messageId = "msg-1",
            timestampMs = 1_700_000_000_000L
        )
        val opened = EnvelopeCipher.openEnvelope(env, keys).toString(Charsets.UTF_8)
        assertEquals(msg, ControlMessage.decodeFromString(opened))

        val tampered = EncryptedEnvelope(env.v, env.id, env.sid, env.ts + 1L, env.n, env.ct)
        var failed = false
        try {
            EnvelopeCipher.openEnvelope(tampered, keys)
        } catch (_: Exception) {
            failed = true
        }
        assertTrue("Tampered envelope must fail authentication", failed)
    }

    @Test
    fun replayGuardRejectsDuplicatesAndStaleTimestamps() {
        val guard = ReplayGuard(maxSkewMs = 300_000L, capacity = 16)
        val now = 1_700_000_000_000L
        assertTrue(guard.validateAndRecord("m1", now, now))
        assertFalse(guard.validateAndRecord("m1", now, now))
        assertFalse(guard.validateAndRecord("m2", now - 301_000L, now))
    }
}

