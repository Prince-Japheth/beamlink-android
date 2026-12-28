package com.kdeonline.protocol.util

import java.io.File

object PathSanitizer {
    const val MAX_FILE_NAME_LENGTH = 120

    private val forbidden = setOf('/', '\\', ':', '*', '?', '"', '<', '>', '|')

    fun sanitizeFileName(raw: String, fallback: String = "shared_file"): String {
        val stripped = raw.replace("\u0000", "").replace('\\', '/')
        val baseComponent = stripped.split('/').lastOrNull { it.isNotEmpty() } ?: ""

        val builder = StringBuilder(minOf(baseComponent.length, MAX_FILE_NAME_LENGTH))
        for (ch in baseComponent) {
            val code = ch.code
            if (code < 0x20 || code == 0x7F) continue
            builder.append(if (ch in forbidden) '_' else ch)
        }

        var cleaned = builder.toString()
        while (cleaned.contains("..")) {
            cleaned = cleaned.replace("..", "_")
        }
        cleaned = cleaned.trim('.', '_', ' ')
        if (cleaned.isEmpty()) return fallback

        if (cleaned.length > MAX_FILE_NAME_LENGTH) {
            val dot = cleaned.lastIndexOf('.')
            val ext = if (dot > 0) cleaned.substring(dot + 1) else ""
            cleaned = if (ext.isNotEmpty() && ext.length <= 12) {
                val suffix = ".$ext"
                cleaned.take(maxOf(1, MAX_FILE_NAME_LENGTH - suffix.length)) + suffix
            } else {
                cleaned.take(MAX_FILE_NAME_LENGTH)
            }
        }
        return cleaned
    }

    fun uniqueDestinationFile(directory: File, fileName: String): File {
        val safe = sanitizeFileName(fileName)
        var candidate = File(directory, safe)
        if (!candidate.exists()) return candidate

        val dot = safe.lastIndexOf('.')
        val stem = if (dot > 0) safe.substring(0, dot) else safe
        val ext = if (dot > 0) safe.substring(dot + 1) else ""
        for (counter in 1..999) {
            val numbered = if (ext.isEmpty()) "$stem ($counter)" else "$stem ($counter).$ext"
            candidate = File(directory, numbered)
            if (!candidate.exists()) return candidate
        }
        return File(directory, "${System.currentTimeMillis()}-$safe")
    }

    fun isAllowedTransferSize(totalBytes: Long, maxBytes: Long): Boolean {
        return totalBytes in 0..maxBytes
    }
}
