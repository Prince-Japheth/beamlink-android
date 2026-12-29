package com.beamlink.mobile.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import java.io.File
import java.util.UUID

/**
 * Lightweight push-to-talk (walkie-talkie) recorder and instant speaker player for Android.
 * Records compact mono AAC (.m4a, 16 kHz / 32 kbps) up to 30 seconds and deletes temp files on completion.
 */
object VoiceTalkManager {
    const val MAX_DURATION_MS = 30_000

    private var recorder: MediaRecorder? = null
    private var recordingFile: File? = null
    private var recordStartMs: Long = 0L

    private var player: MediaPlayer? = null
    private var playingFile: File? = null

    @Synchronized
    fun startRecording(context: Context): Boolean {
        if (recorder != null) return true
        stopPlayback()
        val outFile = File(context.cacheDir, "beamlink-ptt-${UUID.randomUUID()}.m4a")
        return try {
            val rec = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            rec.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioSamplingRate(16_000)
                setAudioEncodingBitRate(32_000)
                setAudioChannels(1)
                setMaxDuration(MAX_DURATION_MS)
                setOutputFile(outFile.absolutePath)
                prepare()
                start()
            }
            recorder = rec
            recordingFile = outFile
            recordStartMs = System.currentTimeMillis()
            true
        } catch (_: Throwable) {
            runCatching { outFile.delete() }
            recorder = null
            recordingFile = null
            false
        }
    }

    /**
     * Stops recording and returns the recorded `.m4a` file if held >= 250ms,
     * otherwise deletes the temp file and returns null.
     */
    @Synchronized
    fun stopRecording(): File? {
        val rec = recorder ?: return null
        val outFile = recordingFile
        val elapsedMs = System.currentTimeMillis() - recordStartMs
        recorder = null
        recordingFile = null
        recordStartMs = 0L

        runCatching { rec.stop() }
        runCatching { rec.release() }

        if (outFile == null || !outFile.exists() || elapsedMs < 250L || outFile.length() < 256L) {
            outFile?.let { runCatching { it.delete() } }
            return null
        }
        return outFile
    }

    @Synchronized
    fun playIncoming(file: File) {
        stopPlayback()
        try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(file.absolutePath)
                setOnCompletionListener {
                    stopPlayback()
                }
                setOnErrorListener { _, _, _ ->
                    stopPlayback()
                    true
                }
                prepare()
                start()
            }
            player = mp
            playingFile = file
        } catch (_: Throwable) {
            runCatching { file.delete() }
            stopPlayback()
        }
    }

    @Synchronized
    fun stopPlayback() {
        player?.let { mp ->
            runCatching { mp.stop() }
            runCatching { mp.release() }
        }
        player = null
        playingFile?.let { runCatching { it.delete() } }
        playingFile = null
    }
}

