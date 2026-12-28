package com.beamlink.protocol

import com.beamlink.protocol.util.SdpVideoTuning
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SdpVideoTuningTest {
    private val sampleSdp = listOf(
        "v=0",
        "o=- 123 2 IN IP4 127.0.0.1",
        "s=-",
        "t=0 0",
        "m=audio 9 UDP/TLS/RTP/SAVPF 111",
        "c=IN IP4 0.0.0.0",
        "a=rtpmap:111 opus/48000/2",
        "a=fmtp:111 minptime=10;useinbandfec=1",
        "m=video 9 UDP/TLS/RTP/SAVPF 96 97 98 99 102 103",
        "c=IN IP4 0.0.0.0",
        "b=AS:1200",
        "a=rtpmap:96 VP8/90000",
        "a=rtpmap:97 rtx/90000",
        "a=fmtp:97 apt=96",
        "a=rtpmap:98 VP9/90000",
        "a=rtpmap:99 rtx/90000",
        "a=fmtp:99 apt=98",
        "a=rtpmap:102 H264/90000",
        "a=fmtp:102 level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=42e01f",
        "a=rtpmap:103 rtx/90000",
        "a=fmtp:103 apt=102",
        "m=application 9 UDP/DTLS/SCTP webrtc-datachannel",
        "c=IN IP4 0.0.0.0"
    ).joinToString("\r\n") + "\r\n"

    @Test
    fun prefersH264AndPairedRtxAndInjectsBitrate() {
        val tuned = SdpVideoTuning.tune(
            sampleSdp,
            preferH264 = true,
            minBitrateKbps = 2500,
            startBitrateKbps = 6000,
            maxBitrateKbps = 14000
        )
        assertTrue(tuned.contains("m=video 9 UDP/TLS/RTP/SAVPF 102 103 96 97 98 99\r\n"))
        assertTrue(tuned.contains("b=AS:14000\r\n"))
        assertFalse(tuned.contains("b=AS:1200\r\n"))
        assertTrue(
            tuned.contains("a=fmtp:102 level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=42e01f;x-google-min-bitrate=2500;x-google-start-bitrate=6000;x-google-max-bitrate=14000\r\n")
        )
        assertTrue(
            tuned.contains("a=fmtp:96 x-google-min-bitrate=2500;x-google-start-bitrate=6000;x-google-max-bitrate=14000\r\n")
        )
        assertTrue(tuned.contains("a=fmtp:103 apt=102\r\n"))
        assertTrue(tuned.contains("a=fmtp:111 minptime=10;useinbandfec=1\r\n"))
        assertTrue(tuned.contains("m=application 9 UDP/DTLS/SCTP webrtc-datachannel"))
    }

    @Test
    fun idempotentOnRepeatedCalls() {
        val once = SdpVideoTuning.tune(sampleSdp, minBitrateKbps = 2500, startBitrateKbps = 6000, maxBitrateKbps = 14000)
        val twice = SdpVideoTuning.tune(once, minBitrateKbps = 2500, startBitrateKbps = 6000, maxBitrateKbps = 14000)
        assertEquals(once, twice)
        assertEquals(3, twice.split("x-google-start-bitrate=").size - 1)
        assertEquals(1, twice.split("b=AS:").size - 1)
    }

    @Test
    fun leavesAudioOnlySdpUnchanged() {
        val audioOnly = "v=0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\na=rtpmap:111 opus/48000/2\r\n"
        assertEquals(audioOnly, SdpVideoTuning.tune(audioOnly))
    }
}
