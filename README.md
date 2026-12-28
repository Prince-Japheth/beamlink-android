# BeamLink — Android

**End-to-end encrypted, zero-storage cross-device clipboard & media bridge for Android** (Kotlin + Jetpack Compose), powered by **Supabase Realtime Broadcast & Presence** over TLS WebSockets (`wss://`). Share text, screenshots, images, videos, and files directly to your Mac clipboard from **any network** — no shared Wi-Fi, no database persistence, and no plaintext ever leaves your devices.

> Inspired by KDE Connect, built from scratch as an independent project for cross-network E2EE sync over Supabase Realtime.
>
> Companion macOS repository: [Prince-Japheth/beamlink-macos](https://github.com/Prince-Japheth/beamlink-macos)

---

## Highlights

- **Android Share Sheet Integration** — Appears under **Send to Mac Clipboard** for `text/*`, `image/*`, `video/*`, and `*/*` (single & multi-item shares, with `clipData` fallback for Samsung Gallery & Chrome).
- **Quick Settings / Control Center Tile** — One-tap **Send Clipboard** tile reads text or Samsung One UI screenshot `content://` URIs safely via a translucent focus trampoline (staging streams before closing to survive Android 15 URI permission expiry).
- **Zero-Knowledge E2EE (`v1`)** — 256-bit master secret (`BL1-...` QR pairing). HKDF-SHA256 derives an opaque channel topic, AES-256-GCM key, HMAC auth key, and visual fingerprint — byte-for-byte identical to the macOS Swift `CryptoKit` implementation.
- **Memory-Efficient Chunk Streaming** — Reuses a single **96 KB `ByteArray` buffer** and streams via `RandomAccessFile`, writing incoming chunks straight to disk with ACK-based selective retransmission and SHA-256 verification.
- **Modern Android 15 Compliance** — `remoteMessaging` foreground service (no 6-hour `dataSync` timeout), `PendingIntent`-based `TileService`, `AndroidKeyStore`-wrapped secret storage, `networkSecurityConfig` blocking cleartext traffic, and `allowBackup="false"`.

---

## Modular Architecture

```text
core-protocol/   # Pure JVM: HKDF-SHA256, AES-256-GCM, ReplayGuard, WireModels, PathSanitizer
core-realtime/   # Pure JVM: OkHttp Phoenix WSS client, ChunkStreamSender/Receiver, SyncEngine
core-android/    # Android library: AndroidKeyStore store, ClipboardReader/Writer, MediaStore, NetworkObserver
app/             # Compose UI (Dashboard, CameraX/ZXing Pairing, Settings), ForegroundService, QS Tile, ShareReceiver
```

---

## Security Practices

- **No Secrets in Source Control** — Credentials load from gitignored `local.properties` into `BuildConfig` or encrypted `SharedPreferences` wrapped by an `AndroidKeyStore` AES-256-GCM key.
- **Cloud Backup Excluded** — `allowBackup="false"` and `data_extraction_rules.xml` exclude secret prefs.
- **Strict TLS & Path Safety** — Cleartext HTTP disabled; incoming filenames sanitized against traversal; non-exported internal services.
- **Verified Cross-Platform Crypto** — `:core-protocol:test` asserts exact shared HKDF/AES-GCM test vectors against macOS `KDECoreTests`.

---

## Quick Start

1. **Configure Supabase (local only, gitignored):**
   ```bash
   cp local.properties.example local.properties
   # Set sdk.dir, BEAMLINK_SUPABASE_URL, and BEAMLINK_SUPABASE_KEY
   ```
2. **Run tests & build debug APK:**
   ```bash
   ./gradlew :core-protocol:test :core-realtime:test :app:assembleDebug
   ```
3. **Install on device:**
   ```bash
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```
4. **Optional — Unattended Background Android → Mac Clipboard Sync:**
   Android 15 blocks silent background clipboard reads without focus. `Mac → Phone` is fully automatic; for experimental unattended `Phone → Mac` sync (same workaround KDE Connect uses):
   ```bash
   adb shell pm grant com.beamlink.mobile android.permission.READ_LOGS
   adb shell appops set com.beamlink.mobile SYSTEM_ALERT_WINDOW allow
   ```
