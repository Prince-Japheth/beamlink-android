package com.beamlink.protocol

import com.beamlink.protocol.crypto.EnvelopeCipher
import com.beamlink.protocol.crypto.KeyDerivation
import com.beamlink.protocol.crypto.PairingCode
import com.beamlink.protocol.crypto.ReplayGuard
import com.beamlink.protocol.crypto.hexToByteArray
import com.beamlink.protocol.crypto.toHexString
import com.beamlink.protocol.model.ClipTextPayload
import com.beamlink.protocol.model.ControlMessage
import com.beamlink.protocol.model.EncryptedEnvelope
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
        assertEquals("beamlink-v1-caf8b12c2c3dbc312f6902c0be298e25", keys.channelTopic)
        assertEquals("eb38d26808c20a30409a010bc5a7f1fcff2272f397a8284480170ffaa3232fef", keys.encryptionKey.toHexString())
        assertEquals("cc61f9ebd970d660575ea5048f4afaf65089a202015a65c61165e29ed984d782", keys.authKey.toHexString())
        assertEquals("630DCD29", keys.fingerprint)
        assertEquals("d591dad7fd38f30ae006be14", keys.presenceKey("device-a"))
        assertEquals("BL1-AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8", PairingCode.encode(secret))
        assertArrayEquals(secret, PairingCode.decode(PairingCode.encode(secret)))
    }

    @Test
    fun envelopeSealOpenAndTamperRejection() {
        val keys = KeyDerivation.derive(vectorHex.hexToByteArray())
        val msg = ControlMessage.ClipText(
            ClipTextPayload(
                text = "Hello from BeamLink 🔒",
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

