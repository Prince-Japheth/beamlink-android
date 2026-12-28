package com.beamlink.protocol.model

enum class ConnectionState(val label: String) {
    UNCONFIGURED("Not Configured"),
    UNPAIRED("Not Paired"),
    CONNECTING("Connecting..."),
    CONNECTED("Connected"),
    LOCAL("Connected (Local)"),
    RECONNECTING("Reconnecting..."),
    ERROR("Error")
}

data class PairedDevice(
    val id: String,
    val name: String,
    val platform: String,
    val appVersion: String,
    val capabilities: List<String>,
    val lastSeenMs: Long = System.currentTimeMillis(),
    val isOnline: Boolean = true
)

enum class TransferDirection {
    INCOMING,
    OUTGOING
}

sealed interface TransferStatus {
    data object InProgress : TransferStatus
    data object Completed : TransferStatus
    data class Failed(val reason: String) : TransferStatus
    data class Cancelled(val reason: String) : TransferStatus
}

data class TransferRecord(
    val id: String,
    val direction: TransferDirection,
    val kind: TransferKind,
    val fileName: String,
    val mimeType: String,
    val totalBytes: Long,
    val transferredBytes: Long = 0L,
    val status: TransferStatus = TransferStatus.InProgress,
    val localUri: String? = null,
    val textPreview: String? = null,
    val createdAtMs: Long = System.currentTimeMillis()
) {
    val progress: Float
        get() = if (totalBytes <= 0L) {
            if (status is TransferStatus.Completed) 1f else 0f
        } else {
            (transferredBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        }
}

