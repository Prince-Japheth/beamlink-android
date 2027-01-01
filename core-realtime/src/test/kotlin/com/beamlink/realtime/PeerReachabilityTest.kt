package com.beamlink.realtime

import com.beamlink.protocol.config.ProtocolConstants
import com.beamlink.protocol.config.SupabaseConfig
import com.beamlink.protocol.crypto.DerivedKeys
import com.beamlink.protocol.crypto.EnvelopeCipher
import com.beamlink.protocol.crypto.KeyDerivation
import com.beamlink.protocol.model.ControlMessage
import com.beamlink.protocol.model.EncryptedEnvelope
import com.beamlink.protocol.model.HelloPayload
import com.beamlink.protocol.model.WireJson
import com.beamlink.realtime.engine.SyncEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Socket
import java.nio.file.Files
import kotlin.concurrent.thread

class PeerReachabilityTest {
    private val secret = KeyDerivation.generateMasterSecret()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dir = Files.createTempDirectory("beamlink-test").toFile()
    // Own free port: the default one may belong to a BeamLink app running on this computer.
    private val engine = SyncEngine(scope, "test-phone", "Test Phone", dir, dir, preferredLanPort = 0)

    @After
    fun tearDown() {
        engine.stop()
        scope.cancel()
        dir.deleteRecursively()
    }

    // Unroutable relay: only the simulated Mac below can answer.
    private fun start() = engine.start(SupabaseConfig("https://127.0.0.1:9", "test"), secret)

    @Test
    fun noMacIsOffline() = runBlocking {
        start()
        assertFalse(engine.checkPeerReachable(timeoutMs = 500))
    }

    @Test
    fun answeringMacIsReachableAndSilentMacIsNot() = runBlocking {
        start()
        val mac = FakeMac(engine.lanPort, KeyDerivation.derive(secret))
        delay(300)
        assertTrue(engine.checkPeerReachable(maxAgeMs = 0, timeoutMs = 1_000))
        assertTrue(engine.peers.value.isNotEmpty())

        // Socket stays open but nobody answers, like a Mac that went to sleep.
        mac.answering = false
        assertFalse(engine.checkPeerReachable(maxAgeMs = 0, timeoutMs = 500))
        assertTrue(engine.peers.value.isEmpty())
        assertFalse(engine.isLanAvailable)
        mac.socket.close()
    }

    private class FakeMac(port: Int, private val keys: DerivedKeys) {
        @Volatile var answering = true
        val socket = Socket("127.0.0.1", port)

        init {
            thread(isDaemon = true) {
                runCatching { socket.getInputStream().bufferedReader().forEachLine { if (answering) answer(it) } }
            }
        }

        private fun answer(line: String) {
            val payload = WireJson.parseToJsonElement(line).jsonObject.getValue("p").jsonPrimitive.content
            val envelope = WireJson.decodeFromString(EncryptedEnvelope.serializer(), payload)
            val message = ControlMessage.decodeFromString(
                EnvelopeCipher.openEnvelope(envelope, keys).toString(Charsets.UTF_8)
            )
            if (message !is ControlMessage.Hello || !message.payload.replyExpected) return
            val reply = ControlMessage.Hello(
                HelloPayload(deviceName = "Mac", platform = "macos", replyExpected = false)
            )
            val sealed = EnvelopeCipher.sealEnvelope(
                reply.encodeToString().toByteArray(Charsets.UTF_8), keys, senderId = "test-mac"
            )
            val frame = buildJsonObject {
                put("e", ProtocolConstants.EVENT_MESSAGE)
                put("p", WireJson.encodeToString(EncryptedEnvelope.serializer(), sealed))
            }
            socket.getOutputStream().apply {
                write((frame.toString() + "\n").toByteArray())
                flush()
            }
        }
    }
}
