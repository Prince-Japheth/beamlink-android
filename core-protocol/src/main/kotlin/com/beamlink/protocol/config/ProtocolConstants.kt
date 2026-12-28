package com.beamlink.protocol.config

object ProtocolConstants {
    const val APP_VERSION = "1.0.0"
    const val PROTOCOL_VERSION = 1
    const val PAIRING_PREFIX = "BL1-"
    const val HKDF_SALT = "beamlink-v1-salt"
    const val TOPIC_INFO = "beamlink/v1/channel-topic"
    const val AEAD_KEY_INFO = "beamlink/v1/aead-key"
    const val MAC_KEY_INFO = "beamlink/v1/mac-key"
    const val EVENT_MESSAGE = "bl_msg"
    const val EVENT_CHUNK = "bl_chunk"
    const val INLINE_TEXT_LIMIT_BYTES = 110_000
    const val CHUNK_SIZE_BYTES = 98_304 // 96 KB raw -> ~131 KB JSON frame
    const val LOCAL_ONLY_THRESHOLD_BYTES = 20L * 1_048_576L // 20 MB+ must use local LAN only
    const val CHUNK_PACE_MS = 45L
    const val REPLAY_WINDOW_MS = 300_000L
    const val REPLAY_CACHE_CAPACITY = 512
    const val ACK_INTERVAL_CHUNKS = 8
    const val MAX_RETRANSMIT_ROUNDS = 4
    const val HEARTBEAT_INTERVAL_SECONDS = 25L
    const val DEFAULT_MAX_TRANSFER_BYTES = 250L * 1_048_576L
}

data class SupabaseConfig(
    val supabaseUrl: String,
    val publishableKey: String
) {
    val cleanUrl: String get() = supabaseUrl.trim()
    val cleanKey: String get() = publishableKey.trim()

    val isConfigured: Boolean
        get() = cleanUrl.isNotEmpty() &&
            cleanKey.isNotEmpty() &&
            !cleanUrl.contains("YOUR_PROJECT_REF") &&
            !cleanKey.contains("YOUR_SUPABASE") &&
            cleanUrl.lowercase().startsWith("https://")

    fun realtimeWebSocketUrl(): String? {
        if (!isConfigured) return null
        val withoutScheme = cleanUrl.removePrefix("https://").removePrefix("HTTPS://").trimEnd('/')
        val host = withoutScheme.substringBefore('/')
        if (host.isEmpty()) return null
        val encodedKey = java.net.URLEncoder.encode(cleanKey, Charsets.UTF_8.name())
        return "wss://$host/realtime/v1/websocket?apikey=$encodedKey&vsn=1.0.0"
    }
}

