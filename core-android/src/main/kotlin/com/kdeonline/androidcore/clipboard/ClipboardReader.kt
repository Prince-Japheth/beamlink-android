package com.kdeonline.androidcore.clipboard

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import com.kdeonline.androidcore.storage.MediaStorageHelper
import com.kdeonline.androidcore.storage.StagedFile
import com.kdeonline.protocol.crypto.sha256Hex

sealed interface CapturedClipboard {
    data class Text(val text: String, val hash: String) : CapturedClipboard
    data class Media(val staged: StagedFile) : CapturedClipboard
    data object Empty : CapturedClipboard
}

class ClipboardReader(
    private val context: Context,
    private val storage: MediaStorageHelper
) {
    /**
     * Reads primary clipboard item. Checks URI FIRST because Samsung One UI
     * places screenshots in the clipboard as content:// image URIs!
     */
    fun capturePrimaryClip(): CapturedClipboard {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return CapturedClipboard.Empty
        val clip = manager.primaryClip ?: return CapturedClipboard.Empty
        if (clip.itemCount == 0) return CapturedClipboard.Empty

        val item = clip.getItemAt(0)
        val uri: Uri? = item.uri
        if (uri != null) {
            val mime = clip.description?.getMimeType(0)
            val staged = storage.stageUri(
                uri = uri,
                fallbackName = "clipboard-${System.currentTimeMillis() / 1000}",
                mimeHint = mime
            )
            if (staged != null) {
                return CapturedClipboard.Media(staged)
            }
        }

        val text = item.coerceToText(context)?.toString()
        if (!text.isNullOrEmpty()) {
            return CapturedClipboard.Text(text, sha256Hex(text.toByteArray(Charsets.UTF_8)))
        }
        return CapturedClipboard.Empty
    }
}

