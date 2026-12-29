package com.beamlink.androidcore.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.beamlink.protocol.config.SupabaseConfig
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class SyncPreferences(
    val autoSyncEnabled: Boolean = true,
    val syncText: Boolean = true,
    val syncImages: Boolean = true,
    val syncFiles: Boolean = true,
    val syncNotifications: Boolean = false,
    val autoSaveToMediaStore: Boolean = true,
    val turnUrl: String = "",
    val turnUsername: String = "",
    val turnPassword: String = "",
    val downloadsFolderUri: String = ""
)

class KeystoreSecretStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadOrCreateDeviceId(): String {
        val existing = prefs.getString(KEY_DEVICE_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val created = "android-${UUID.randomUUID().toString().lowercase()}"
        prefs.edit().putString(KEY_DEVICE_ID, created).apply()
        return created
    }

    fun loadMasterSecret(): ByteArray? {
        val enc = prefs.getString(KEY_MASTER_SECRET, null) ?: return null
        return runCatching { decrypt(enc) }.getOrNull()?.takeIf { it.size == 32 }
    }

    fun saveMasterSecret(secret: ByteArray) {
        require(secret.size == 32) { "Master secret must be 32 bytes." }
        prefs.edit().putString(KEY_MASTER_SECRET, encrypt(secret)).apply()
    }

    fun deleteMasterSecret() {
        prefs.edit().remove(KEY_MASTER_SECRET).apply()
    }

    fun loadSupabaseConfig(defaultUrl: String, defaultKey: String): SupabaseConfig {
        val savedUrl = prefs.getString(KEY_SUPABASE_URL, null)
        val savedKeyEnc = prefs.getString(KEY_SUPABASE_KEY, null)
        val savedKey = savedKeyEnc?.let { runCatching { decrypt(it).toString(Charsets.UTF_8) }.getOrNull() }
        val url = if (!savedUrl.isNullOrBlank()) savedUrl else defaultUrl
        val key = if (!savedKey.isNullOrBlank()) savedKey else defaultKey
        return SupabaseConfig(url, key)
    }

    fun saveSupabaseConfig(config: SupabaseConfig) {
        prefs.edit()
            .putString(KEY_SUPABASE_URL, config.cleanUrl)
            .putString(KEY_SUPABASE_KEY, encrypt(config.cleanKey.toByteArray(Charsets.UTF_8)))
            .apply()
    }

    fun hasSeenQuickTileHint(): Boolean = prefs.getBoolean(KEY_SEEN_QUICK_TILE_HINT, false)

    fun setQuickTileHintSeen() {
        prefs.edit().putBoolean(KEY_SEEN_QUICK_TILE_HINT, true).apply()
    }

    fun hasDismissedSetupChecklist(): Boolean = prefs.getBoolean(KEY_DISMISSED_SETUP_CHECKLIST, false)

    fun setSetupChecklistDismissed() {
        prefs.edit().putBoolean(KEY_DISMISSED_SETUP_CHECKLIST, true).apply()
    }

    fun loadPreferences(): SyncPreferences = SyncPreferences(
        autoSyncEnabled = prefs.getBoolean("auto_sync", true),
        syncText = prefs.getBoolean("sync_text", true),
        syncImages = prefs.getBoolean("sync_images", true),
        syncFiles = prefs.getBoolean("sync_files", true),
        syncNotifications = prefs.getBoolean("sync_notifications", false),
        autoSaveToMediaStore = prefs.getBoolean("auto_save_media", true),
        turnUrl = prefs.getString("turn_url", "").orEmpty(),
        turnUsername = prefs.getString("turn_user", "").orEmpty(),
        turnPassword = prefs.getString("turn_pass", "").orEmpty(),
        downloadsFolderUri = prefs.getString("downloads_folder_uri", "").orEmpty()
    )

    fun savePreferences(p: SyncPreferences) {
        prefs.edit()
            .putBoolean("auto_sync", p.autoSyncEnabled)
            .putBoolean("sync_text", p.syncText)
            .putBoolean("sync_images", p.syncImages)
            .putBoolean("sync_files", p.syncFiles)
            .putBoolean("sync_notifications", p.syncNotifications)
            .putBoolean("auto_save_media", p.autoSaveToMediaStore)
            .putString("turn_url", p.turnUrl.trim())
            .putString("turn_user", p.turnUsername.trim())
            .putString("turn_pass", p.turnPassword)
            .putString("downloads_folder_uri", p.downloadsFolderUri)
            .apply()
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun encrypt(plaintext: ByteArray): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(plaintext)
        val combined = ByteArray(1 + iv.size + ct.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(ct, 0, combined, 1 + iv.size, ct.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): ByteArray {
        val combined = Base64.decode(encoded, Base64.NO_WRAP)
        val ivLen = combined[0].toInt() and 0xFF
        val iv = combined.copyOfRange(1, 1 + ivLen)
        val ct = combined.copyOfRange(1 + ivLen, combined.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        return cipher.doFinal(ct)
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "beamlink_master_wrap_key"
        private const val PREFS_NAME = "beamlink_secure_prefs"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_MASTER_SECRET = "master_secret_enc"
        private const val KEY_SUPABASE_URL = "supabase_url"
        private const val KEY_SUPABASE_KEY = "supabase_key_enc"
        private const val KEY_SEEN_QUICK_TILE_HINT = "seen_quick_tile_hint"
        private const val KEY_DISMISSED_SETUP_CHECKLIST = "dismissed_setup_checklist"
    }
}

