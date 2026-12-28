package com.beamlink.mobile.screenshare

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack

/**
 * Plays incoming Int16 48kHz mono PCM system audio from macOS over the WebRTC audio data channel.
 */
class PcmAudioPlayer(private val sampleRate: Int = 48_000) {
    private var track: AudioTrack? = null
    @Volatile var isMuted: Boolean = false
        set(value) {
            field = value
            runCatching { track?.setVolume(if (value) 0f else 1f) }
        }

    fun start() {
        if (track != null) return
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(3840)

        runCatching {
            val audioTrack = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            audioTrack.setVolume(if (isMuted) 0f else 1f)
            audioTrack.play()
            track = audioTrack
        }
    }

    fun enqueuePcm(data: ByteArray) {
        if (isMuted || data.isEmpty()) return
        runCatching { track?.write(data, 0, data.size, AudioTrack.WRITE_NON_BLOCKING) }
    }

    fun stop() {
        runCatching { track?.stop() }
        runCatching { track?.release() }
        track = null
    }
}

