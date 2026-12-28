package com.kdeonline.androidcore.clipboard

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import com.kdeonline.androidcore.storage.MediaStorageHelper
import com.kdeonline.protocol.crypto.sha256Hex
import java.io.File

class ClipboardWriter(
    private val context: Context,
    private val storage: MediaStorageHelper
) {
    @Volatile var lastWrittenHash: String? = null
        private set

    fun writeText(text: String, hash: String? = null) {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        lastWrittenHash = hash ?: sha256Hex(text.toByteArray(Charsets.UTF_8))
        val clip = ClipData.newPlainText("KDE Online", text)
        manager.setPrimaryClip(clip)
    }

    fun writeFile(file: File, fileName: String, mimeType: String, saveToMediaStore: Boolean): Uri {
        val uri = if (saveToMediaStore) {
            storage.saveToPublicStorage(file, fileName, mimeType) ?: storage.fileProviderUri(file)
        } else {
            storage.fileProviderUri(file)
        }
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        if (manager != null) {
            lastWrittenHash = "file:$fileName:${file.length()}"
            val clip = ClipData.newUri(context.contentResolver, fileName, uri)
            manager.setPrimaryClip(clip)
        }
        return uri
    }

    fun isOwnRecentWrite(hash: String): Boolean = lastWrittenHash == hash
}

