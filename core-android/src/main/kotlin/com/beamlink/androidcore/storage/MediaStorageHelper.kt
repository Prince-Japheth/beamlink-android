package com.beamlink.androidcore.storage

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.beamlink.protocol.util.PathSanitizer
import java.io.File
import java.util.UUID

data class StagedFile(
    val file: File,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long
)

class MediaStorageHelper(private val context: Context) {
    val outboundDir: File get() = File(context.cacheDir, "outbound").apply { mkdirs() }
    val stagingDir: File get() = File(context.cacheDir, "staging").apply { mkdirs() }
    val incomingDir: File get() = File(context.cacheDir, "incoming").apply { mkdirs() }

    /**
     * Copies a content:// URI stream into private cache immediately while the
     * caller's temporary URI read grant is still alive (critical on Android 15).
     */
    fun stageUri(uri: Uri, fallbackName: String = "shared_item", mimeHint: String? = null): StagedFile? {
        val resolver = context.contentResolver
        val rawMime = mimeHint?.takeIf { it.isNotBlank() && it != "*/*" }
            ?: resolver.getType(uri)
            ?: "application/octet-stream"
        val queriedName = queryDisplayName(uri)
        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(rawMime)
        val rawName = queriedName ?: if (!ext.isNullOrBlank()) "$fallbackName.$ext" else fallbackName
        val safeName = PathSanitizer.sanitizeFileName(rawName, fallbackName)

        outboundDir.mkdirs()
        val dest = File(outboundDir, "${UUID.randomUUID()}-$safeName")
        return runCatching {
            resolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { output ->
                    val buffer = ByteArray(65_536)
                    while (true) {
                        val n = input.read(buffer)
                        if (n <= 0) break
                        output.write(buffer, 0, n)
                    }
                }
            } ?: return null
            if (dest.length() == 0L) {
                dest.delete()
                return null
            }
            StagedFile(dest, safeName, rawMime, dest.length())
        }.onFailure {
            android.util.Log.w("BeamLinkClip", "stageUri failed for $uri (mime=$rawMime): ${it.message}")
            dest.delete()
        }.getOrNull()
    }

    fun fileProviderUri(file: File): Uri {
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    fun saveToPublicStorage(source: File, fileName: String, mimeType: String, customTreeUri: String = ""): Uri? {
        val safeName = PathSanitizer.sanitizeFileName(fileName)
        if (customTreeUri.isNotBlank()) {
            val savedCustom = saveToCustomTree(source, safeName, mimeType, Uri.parse(customTreeUri))
            if (savedCustom != null) return savedCustom
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return fileProviderUri(source)
        }
        val isImage = mimeType.startsWith("image/")
        val isVideo = mimeType.startsWith("video/")
        val collection = when {
            isImage -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            isVideo -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            else -> MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }
        val relativeDir = when {
            isImage -> "${Environment.DIRECTORY_PICTURES}/BeamLink"
            isVideo -> "${Environment.DIRECTORY_MOVIES}/BeamLink"
            else -> "${Environment.DIRECTORY_DOWNLOADS}/BeamLink"
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDir)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val resolver = context.contentResolver
        val uri = resolver.insert(collection, values) ?: return null
        return runCatching {
            resolver.openOutputStream(uri)?.use { out ->
                source.inputStream().use { input -> input.copyTo(out) }
            } ?: error("Cannot open MediaStore output stream.")
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri
        }.onFailure {
            resolver.delete(uri, null, null)
        }.getOrNull()
    }

    private fun saveToCustomTree(source: File, fileName: String, mimeType: String, treeUri: Uri): Uri? = runCatching {
        val docId = DocumentsContract.getTreeDocumentId(treeUri)
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        val resolver = context.contentResolver
        val destUri = DocumentsContract.createDocument(resolver, parentUri, mimeType, fileName) ?: return null
        resolver.openOutputStream(destUri)?.use { out ->
            source.inputStream().use { input -> input.copyTo(out) }
        } ?: error("Cannot open custom folder output stream.")
        destUri
    }.getOrNull()

    /** Evicts stale cache files older than 1 hour or keeping directory lean (<50 MB). */
    fun pruneCaches() {
        val cutoff = System.currentTimeMillis() - 3_600_000L
        listOf(outboundDir, stagingDir, incomingDir).forEach { dir ->
            val files = dir.listFiles()?.sortedBy { it.lastModified() } ?: return@forEach
            var total = files.sumOf { it.length() }
            for (file in files) {
                if (file.lastModified() < cutoff || total > 50L * 1_048_576L) {
                    val len = file.length()
                    if (file.delete()) total -= len
                }
            }
        }
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) cursor.getString(idx) else null
            } else {
                null
            }
        }
    }.getOrNull()
}

