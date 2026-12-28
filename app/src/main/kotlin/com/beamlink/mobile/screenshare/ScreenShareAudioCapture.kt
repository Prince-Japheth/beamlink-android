package com.beamlink.mobile.screenshare

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.Build
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Captures internal Android device audio (API 29+) via AudioPlaybackCapture into
 * compact 20ms Int16 48kHz mono PCM packets for the WebRTC audio data channel.
 */
class ScreenShareAudioCapture(
    private val onPcmPacket: (ByteArray) -> Unit
) {
    private val running = AtomicBoolean(false)
    private var workerThread: Thread? = null
    private var audioRecord: AudioRecord? = null

    @SuppressLint("MissingPermission")
    fun start(mediaProjection: MediaProjection): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        if (running.getAndSet(true)) return true

        return runCatching {
            val config = AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()

            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build()

            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(PACKET_BYTES * 2)

            val recorder = AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(minBuf)
                .setAudioPlaybackCaptureConfig(config)
                .build()

            audioRecord = recorder
            recorder.startRecording()

            workerThread = Thread({
                val buf = ByteArray(PACKET_BYTES)
                var silentStreak = 0
                while (running.get()) {
                    val read = recorder.read(buf, 0, buf.size)
                    if (read > 0) {
                        var maxAbs = 0
                        var i = 0
                        while (i + 1 < read) {
                            val lo = buf[i].toInt() and 0xFF
                            val hi = buf[i + 1].toInt()
                            val sample = ((hi shl 8) or lo).toShort().toInt()
                            val absVal = kotlin.math.abs(sample)
                            if (absVal > maxAbs) maxAbs = absVal
                            i += 2
                        }
                        if (maxAbs <= SILENCE_THRESHOLD) {
                            silentStreak++
                            if (silentStreak > SILENCE_HANGOVER_PACKETS) {
                                continue
                            }
                        } else {
                            silentStreak = 0
                        }
                        onPcmPacket(if (read == buf.size) buf.copyOf() else buf.copyOf(read))
                    }
                }
            }, "BeamLink-AudioCapture").apply { start() }
            true
        }.getOrElse {
            stop()
            false
        }
    }

    fun stop() {
        running.set(false)
        runCatching { audioRecord?.stop() }
        runCatching { audioRecord?.release() }
        audioRecord = null
        workerThread?.interrupt()
        workerThread = null
    }

    companion object {
        const val SAMPLE_RATE = 48_000
        const val PACKET_BYTES = 1920 // 20ms @ 48kHz Int16 mono
        private const val SILENCE_THRESHOLD = 24
        private const val SILENCE_HANGOVER_PACKETS = 15 // ~300ms
    }
}

