package com.beamlink.androidcore.clipboard

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.util.Log
import com.beamlink.androidcore.storage.MediaStorageHelper
import com.beamlink.androidcore.storage.StagedFile
import com.beamlink.protocol.crypto.sha256Hex

sealed interface CapturedClipboard {
    data class Text(val text: String, val hash: String) : CapturedClipboard
    data class Media(val staged: StagedFile) : CapturedClipboard
    data class Error(val message: String) : CapturedClipboard
    data object Empty : CapturedClipboard
}

class ClipboardReader(
    private val context: Context,
    private val storage: MediaStorageHelper
) {
    /**
     * Reads primary clipboard item. Checks URI FIRST because Samsung One UI
     * places screenshots in the clipboard as content:// image URIs!
     * Retries staging briefly in case the system is still finalizing a fresh screenshot,
     * and never falls back to coerceToText() for a media URI (which would send the raw
     * content:// URI string as plain text instead of the image).
     */
    fun capturePrimaryClip(): CapturedClipboard {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return CapturedClipboard.Empty
        val clip = manager.primaryClip
        if (clip == null || clip.itemCount == 0) {
            Log.i("BeamLinkClip", "primaryClip empty or null")
            return CapturedClipboard.Empty
        }

        val desc = clip.description
        val mimeTypes = if (desc != null) {
            (0 until desc.mimeTypeCount).joinToString(",") { desc.getMimeType(it) }
        } else {
            "none"
        }
        Log.i("BeamLinkClip", "primaryClip items=${clip.itemCount} mimes=[$mimeTypes]")

        var sawUnreadableUri = false
        for (i in 0 until clip.itemCount) {
            val item = clip.getItemAt(i)
            val uri: Uri? = item.uri ?: item.intent?.data
            if (uri != null) {
                val mime = if (desc != null && i < desc.mimeTypeCount) {
                    desc.getMimeType(i)
                } else {
                    desc?.let { if (it.mimeTypeCount > 0) it.getMimeType(0) else null }
                }
                val fallbackName = "clipboard-${System.currentTimeMillis() / 1000}"
                var staged: StagedFile? = null
                for (attempt in 1..3) {
                    staged = storage.stageUri(
                        uri = uri,
                        fallbackName = fallbackName,
                        mimeHint = mime
                    )
                    if (staged != null) break
                    if (attempt < 3) {
                        runCatching { Thread.sleep(150L) }
                    }
                }
                if (staged != null) {
                    Log.i("BeamLinkClip", "staged media=${staged.fileName} (${staged.sizeBytes}B, ${staged.mimeType})")
                    return CapturedClipboard.Media(staged)
                }
                Log.w("BeamLinkClip", "failed to stage clipboard URI after retries: $uri")
                sawUnreadableUri = true
                continue
            }

            val rawText = item.text?.toString()
                ?: item.coerceToText(context)?.toString()
            if (!rawText.isNullOrEmpty()) {
                // Guard against accidentally beaming a raw content:// URI string as text.
                if (rawText.startsWith("content://") && desc != null &&
                    (0 until desc.mimeTypeCount).any {
                        val m = desc.getMimeType(it)
                        m.startsWith("image/") || m.startsWith("video/")
                    }
                ) {
                    Log.w("BeamLinkClip", "ignoring raw content URI string in media clip: $rawText")
                    sawUnreadableUri = true
                    continue
                }
                Log.i("BeamLinkClip", "captured text len=${rawText.length}")
                return CapturedClipboard.Text(rawText, sha256Hex(rawText.toByteArray(Charsets.UTF_8)))
            }
        }

        return if (sawUnreadableUri) {
            CapturedClipboard.Error("Couldn't read clipboard image. Try Share -> BeamLink.")
        } else {
            CapturedClipboard.Empty
        }
    }
}

