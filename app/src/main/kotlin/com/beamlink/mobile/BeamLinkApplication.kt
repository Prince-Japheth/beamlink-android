package com.beamlink.mobile

import android.app.Application
import android.os.Build
import android.os.SystemClock
import android.widget.Toast
import com.beamlink.androidcore.clipboard.ClipboardReader
import com.beamlink.androidcore.clipboard.ClipboardWriter
import com.beamlink.androidcore.network.NetworkObserver
import com.beamlink.androidcore.security.KeystoreSecretStore
import com.beamlink.androidcore.security.SyncPreferences
import com.beamlink.androidcore.storage.MediaStorageHelper
import com.beamlink.mobile.media.CameraMicManager
import com.beamlink.mobile.screenshare.ScreenShareManager
import com.beamlink.protocol.config.SupabaseConfig
import com.beamlink.protocol.crypto.KeyDerivation
import com.beamlink.protocol.crypto.PairingCode
import com.beamlink.protocol.model.ConnectionState
import com.beamlink.protocol.model.RemoteControlEvent
import com.beamlink.protocol.model.TransferKind
import com.beamlink.protocol.model.TransferRecord
import com.beamlink.realtime.engine.SyncEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class BeamLinkApplication : Application() {
    lateinit var appGraph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        appGraph = AppGraph(this)
    }
}

class AppGraph(val app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val secretStore = KeystoreSecretStore(app)
    val storage = MediaStorageHelper(app)
    val clipboardReader = ClipboardReader(app, storage)
    val clipboardWriter = ClipboardWriter(app, storage)

    val deviceId: String = secretStore.loadOrCreateDeviceId()
    val deviceName: String = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"

    val engine = SyncEngine(
        scope = scope,
        deviceId = deviceId,
        deviceName = deviceName,
        stagingDirectory = storage.stagingDir,
        incomingDirectory = storage.incomingDir,
        onDiagnostic = { msg -> android.util.Log.i("BeamLinkRT", msg) }
    )

    val screenShare: ScreenShareManager by lazy {
        ScreenShareManager(
            context = app,
            onOfferCreated = { offer -> engine.sendRtcOffer(offer) },
            onAnswerCreated = { answer -> engine.sendRtcAnswer(answer) },
            onIceCandidate = { ice -> engine.sendRtcIce(ice) },
            onSessionStopped = { reason ->
                _lastStatusMessage.value = reason ?: "Screen share stopped."
            }
        )
    }

    fun stopScreenShare() {
        val stopPayload = screenShare.stop()
        if (stopPayload != null) {
            engine.sendScreenShareStop(stopPayload)
        }
        _lastStatusMessage.value = "Screen share stopped."
    }

    val cameraMic: CameraMicManager by lazy {
        CameraMicManager(
            context = app,
            onOfferCreated = { offer -> engine.sendMediaOffer(offer) },
            onAnswerCreated = { answer -> engine.sendMediaAnswer(answer) },
            onIceCandidate = { ice -> engine.sendMediaIce(ice) },
            onSessionStopped = { reason ->
                _lastStatusMessage.value = reason ?: "Camera/Mic stopped."
            },
            preferencesProvider = { preferences.value }
        )
    }

    fun stopCameraMic() {
        val stopPayload = cameraMic.stop()
        if (stopPayload != null) {
            engine.sendMediaStreamStop(stopPayload)
        }
        _lastStatusMessage.value = "Camera/Mic stopped."
    }

    val networkObserver = NetworkObserver(app) {
        engine.reconnectIfNeeded()
    }

    private val _supabaseConfig = MutableStateFlow(
        secretStore.loadSupabaseConfig(BuildConfig.DEFAULT_SUPABASE_URL, BuildConfig.DEFAULT_SUPABASE_KEY)
    )
    val supabaseConfig: StateFlow<SupabaseConfig> = _supabaseConfig.asStateFlow()

    private val _masterSecret = MutableStateFlow(secretStore.loadMasterSecret())
    val masterSecret: StateFlow<ByteArray?> = _masterSecret.asStateFlow()

    private val _preferences = MutableStateFlow(secretStore.loadPreferences())
    val preferences: StateFlow<SyncPreferences> = _preferences.asStateFlow()

    private val _activeTransfers = MutableStateFlow<List<TransferRecord>>(emptyList())
    val activeTransfers: StateFlow<List<TransferRecord>> = _activeTransfers.asStateFlow()

    private val _recentTransfers = MutableStateFlow<List<TransferRecord>>(emptyList())
    val recentTransfers: StateFlow<List<TransferRecord>> = _recentTransfers.asStateFlow()

    private val _lastStatusMessage = MutableStateFlow<String?>(null)
    val lastStatusMessage: StateFlow<String?> = _lastStatusMessage.asStateFlow()

    private val _quickTileHintSeen = MutableStateFlow(secretStore.hasSeenQuickTileHint())
    val quickTileHintSeen: StateFlow<Boolean> = _quickTileHintSeen.asStateFlow()

    fun markQuickTileHintSeen() {
        secretStore.setQuickTileHintSeen()
        _quickTileHintSeen.value = true
    }

    private val _setupChecklistDismissed = MutableStateFlow(secretStore.hasDismissedSetupChecklist())
    val setupChecklistDismissed: StateFlow<Boolean> = _setupChecklistDismissed.asStateFlow()

    fun dismissSetupChecklist() {
        secretStore.setSetupChecklistDismissed()
        secretStore.setQuickTileHintSeen()
        _setupChecklistDismissed.value = true
        _quickTileHintSeen.value = true
    }

    val fingerprint: String
        get() = _masterSecret.value?.let { runCatching { KeyDerivation.derive(it).fingerprint }.getOrNull() } ?: "--------"

    val pairingCode: String
        get() = _masterSecret.value?.let { runCatching { PairingCode.encode(it) }.getOrNull() } ?: ""

    fun startEngineIfReady() {
        storage.pruneCaches()
        engine.start(_supabaseConfig.value, _masterSecret.value)
        networkObserver.start()
    }

    fun applyPairingCode(code: String): Result<String> = runCatching {
        val secret = PairingCode.decode(code)
        secretStore.saveMasterSecret(secret)
        _masterSecret.value = secret
        val fp = KeyDerivation.derive(secret).fingerprint
        _lastStatusMessage.value = "Paired ($fp)"
        engine.start(_supabaseConfig.value, secret)
        fp
    }

    fun generateNewPairingSecret(): String {
        val secret = KeyDerivation.generateMasterSecret()
        secretStore.saveMasterSecret(secret)
        _masterSecret.value = secret
        val fp = KeyDerivation.derive(secret).fingerprint
        _lastStatusMessage.value = "Generated key ($fp)"
        engine.start(_supabaseConfig.value, secret)
        return PairingCode.encode(secret)
    }

    fun unpair() {
        secretStore.deleteMasterSecret()
        _masterSecret.value = null
        engine.stop()
        _lastStatusMessage.value = "Unpaired"
    }

    fun updateSupabaseConfig(url: String, key: String): Boolean {
        val cfg = SupabaseConfig(url, key)
        if (cfg.realtimeWebSocketUrl() == null) {
            _lastStatusMessage.value = "Enter a valid https:// Supabase URL and publishable key."
            return false
        }
        secretStore.saveSupabaseConfig(cfg)
        _supabaseConfig.value = cfg
        engine.start(cfg, _masterSecret.value)
        _lastStatusMessage.value = "Supabase config saved."
        return true
    }

    fun updatePreferences(prefs: SyncPreferences) {
        secretStore.savePreferences(prefs)
        _preferences.value = prefs
    }

    fun setStatusMessage(msg: String?) {
        _lastStatusMessage.value = msg
    }

    @Volatile private var lastOfflineAlertAt = 0L
    @Volatile private var lastRemoteCheckAt = 0L

    val macOfflineMessage: String
        get() = when (engine.connectionState.value) {
            ConnectionState.UNCONFIGURED, ConnectionState.UNPAIRED ->
                "No Mac is paired. Open Pairing to connect one."
            ConnectionState.CONNECTED, ConnectionState.LOCAL ->
                "Your Mac is offline. Open BeamLink on it, then connect it to the internet or to the same Wi-Fi as this phone."
            else ->
                "This phone isn't connected. Check its internet, or join the same Wi-Fi as your Mac."
        }

    suspend fun reportMacOffline() {
        val message = macOfflineMessage
        setStatusMessage(message)
        // Limited so a multi-file share or a burst of remote taps doesn't stack toasts.
        val now = SystemClock.elapsedRealtime()
        if (lastOfflineAlertAt != 0L && now - lastOfflineAlertAt < 5_000) return
        lastOfflineAlertAt = now
        withContext(Dispatchers.Main) { Toast.makeText(app, message, Toast.LENGTH_LONG).show() }
    }

    /** True if the Mac actually answers; otherwise tells the user why nothing will happen. */
    suspend fun ensureMacReachable(): Boolean {
        if (engine.heardFromPeer(withinMs = 5_000)) return true
        setStatusMessage(CHECKING_MAC_MESSAGE)
        if (!engine.checkPeerReachable()) {
            reportMacOffline()
            return false
        }
        if (_lastStatusMessage.value == CHECKING_MAC_MESSAGE) setStatusMessage(null)
        return true
    }

    /** Runs [action] on the main thread only if the Mac is reachable. */
    fun withMac(onOffline: () -> Unit = {}, action: () -> Unit) {
        scope.launch {
            val reachable = ensureMacReachable()
            withContext(Dispatchers.Main) { if (reachable) action() else onOffline() }
        }
    }

    fun refreshMacStatus() {
        scope.launch { engine.checkPeerReachable() }
    }

    fun sendVoiceNote(recorded: File) {
        scope.launch {
            if (!ensureMacReachable()) {
                recorded.delete()
                return@launch
            }
            setStatusMessage("Sending voice message…")
            runCatching {
                engine.sendFile(
                    file = recorded,
                    kind = TransferKind.VOICE_NOTE,
                    fileName = "voice.m4a",
                    mimeType = "audio/mp4",
                    putInClipboard = false,
                    deleteWhenFinished = true
                )
            }.onFailure {
                recorded.delete()
                setStatusMessage("Voice send failed: ${it.message}")
            }
        }
    }

    /** Pointer moves are too frequent to wait on, so reachability is checked alongside them. */
    fun sendRemoteControl(event: RemoteControlEvent) {
        if (engine.peers.value.isEmpty()) {
            scope.launch { reportMacOffline() }
            return
        }
        engine.sendRemoteControl(event)
        val now = SystemClock.elapsedRealtime()
        if (now - lastRemoteCheckAt < 5_000) return
        lastRemoteCheckAt = now
        scope.launch { if (!engine.checkPeerReachable()) reportMacOffline() }
    }

    private companion object {
        const val CHECKING_MAC_MESSAGE = "Checking that your Mac is online..."
    }

    fun upsertActiveTransfer(record: TransferRecord) {
        _activeTransfers.value = listOf(record) + _activeTransfers.value.filterNot { it.id == record.id }
    }

    fun updateTransferProgress(id: String, bytes: Long) {
        _activeTransfers.value = _activeTransfers.value.map {
            if (it.id == id) it.copy(transferredBytes = bytes) else it
        }
    }

    fun removeActiveTransfer(id: String): TransferRecord? {
        val found = _activeTransfers.value.firstOrNull { it.id == id }
        _activeTransfers.value = _activeTransfers.value.filterNot { it.id == id }
        return found
    }

    fun appendRecent(record: TransferRecord) {
        _recentTransfers.value = (listOf(record) + _recentTransfers.value.filterNot { it.id == record.id }).take(15)
    }

    fun clearRecent() {
        _recentTransfers.value = emptyList()
    }
}

