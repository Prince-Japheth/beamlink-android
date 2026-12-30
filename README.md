# BeamLink — Android

![BeamLink — Mac ↔ Android. Anywhere. Zero cloud storage.](docs/banner.jpg)

**End-to-end encrypted, zero-storage cross-device clipboard, media, ping, and screen-sharing bridge for Android** (Kotlin + Jetpack Compose), powered by **Supabase Realtime Broadcast & Presence** over TLS WebSockets (`wss://`) and peer-to-peer **WebRTC**. Share text, screenshots, images, videos, and files — or mirror and control screens both ways — across **any network** with no shared Wi-Fi, no database persistence, and no plaintext leaving your devices.

> Inspired by KDE Connect, built from scratch as an independent project for cross-network E2EE sync.

## Repositories

BeamLink consists of two companion repositories that work together:

| Platform | Repository |
| :--- | :--- |
| **Android** *(this repo)* | [Prince-Japheth/beamlink-android](https://github.com/Prince-Japheth/beamlink-android) |
| **macOS** *(companion)* | [Prince-Japheth/beamlink-macos](https://github.com/Prince-Japheth/beamlink-macos) |

---

## Features

- **Android Share Sheet Integration** — Appears under **Send to Mac Clipboard** for `text/*`, `image/*`, `video/*`, and `*/*` (single & multi-item shares, with `clipData` fallback for Samsung Gallery & Chrome).
- **Quick Settings / Control Center Tile** — One-tap **Send Clipboard** tile reads text or screenshot `content://` URIs safely via a translucent focus trampoline (staging streams before closing to survive Android 15 URI permission expiry).
- **Zero-Knowledge E2EE (`v1`)** — 256-bit master secret (`BL1-...` QR pairing). HKDF-SHA256 derives an opaque channel topic, AES-256-GCM key, HMAC auth key, and visual fingerprint — byte-for-byte identical to the macOS Swift `CryptoKit` implementation.
- **Memory-Efficient Streaming Transfers** — Reuses a single **96 KB `ByteArray` buffer** and streams via `RandomAccessFile`, writing incoming chunks straight to disk with ACK-based selective retransmission, live progress notifications (with graceful cancellation), and SHA-256 verification.
- **Two-Way HD WebRTC Screen Share & Remote Control** —
  - **View Mac Screen:** Full-screen immersive landscape viewer with exact aspect-fit tap, long-press (right-click), drag, special keys & text input bar, and a quick gesture ghost tour.
  - **Share Screen to Mac:** Streams video + internal device audio (`AudioPlaybackCapture`, silence-gated) via hardware **H.264** SDP tuning (`b=AS:` + `x-google-*-bitrate`) with opt-in Accessibility remote touch/swipe/nav control.
- **Two-Way Camera & Mic + Camera Picker** — Stream your phone's **Cam + Mic**, **Camera**, or **Mic** (Back/Front) to your Mac — feeding **`BeamLink Phone Mic`** (system-wide macOS mic) and OBS/pop-out webcam output — or stream your Mac's camera/mic live to Android. Includes a built-in first-time walkthrough and registers **BeamLink Mac Camera** (`ACTION_IMAGE_CAPTURE`) in Android's system camera picker.
- **Continuous Device Ping** — Rings your phone or Mac continuously until dismissed from the notification action or in-app controls.
- **Clean Flat UI & Seasonal Icons** — Apple-HIG-inspired flat Jetpack Compose interface (zero gradients or glows), customizable SAF **Downloads Folder**, and automatic Christian-season launcher icons.
- **Modern Android 15 Compliance** — `remoteMessaging` foreground service (no 6-hour `dataSync` timeout), `PendingIntent`-based `TileService`, `AndroidKeyStore`-wrapped secret storage, `networkSecurityConfig` blocking cleartext traffic, and `allowBackup="false"`.

---

## Modular Architecture

```text
core-protocol/   # Pure JVM: HKDF-SHA256, AES-256-GCM, ReplayGuard, WireModels, SdpVideoTuning, PathSanitizer, ChurchYear
core-realtime/   # Pure JVM: OkHttp Phoenix WSS client, ChunkStreamSender/Receiver, SyncEngine
core-android/    # Android library: AndroidKeyStore store, ClipboardReader/Writer, MediaStorageHelper, NetworkObserver
app/             # Compose UI (Dashboard, CameraX/ZXing Pairing, Settings), SyncForegroundService,
                 # ScreenShare (WebRTC, AudioCapture, Viewer, AccessibilityService), ShareReceiver, QS Tile, SeasonIcon
```

---

## Setup Guide

### 1. Prerequisites
- **Android 10+** (API 29+)
- **JDK 21** and the **Android SDK**
- A free **Supabase** project (use the **same project** configured on your Mac — no database tables or Storage buckets required)
- The companion [BeamLink macOS app](https://github.com/Prince-Japheth/beamlink-macos)

### 2. Configure Supabase
Create a local properties file (gitignored so secrets are never committed):

```bash
cp local.properties.example local.properties
```

Fill in your values in `local.properties`:

```properties
sdk.dir=/path/to/android/sdk
BEAMLINK_SUPABASE_URL=https://YOUR_PROJECT_REF.supabase.co
BEAMLINK_SUPABASE_KEY=YOUR_SUPABASE_PUBLISHABLE_KEY
```

*(Alternatively, enter your Supabase URL and key later inside the app under **Settings**.)*

### 3. Test, Build & Install

```bash
./gradlew :core-protocol:test :core-realtime:test :app:assembleDebug
adb install --user 0 -r app/build/outputs/apk/debug/app-debug.apk
```

> **Note:** Passing `--user 0` installs strictly on your primary Android profile and avoids Samsung Dual Messenger cloning.

### 4. Pair with Mac
1. Open **BeamLink** on your Mac → **Pairing & Settings** to display the QR code.
2. Open **BeamLink** on Android → **Pair** tab → **Scan QR Code** (or paste the `BL1-...` pairing code).
3. Confirm both devices show the same 8-character key fingerprint and **Online • Encrypted Relay**.

### 5. Permissions & Optional Setup
- **Notifications:** Allow notifications so the sync status bar, transfer progress bars, incoming pings, and **Mac Screen Live** alerts work reliably.
- **Quick Settings Tile:** Tap the **Quick Tile** button on the Dashboard (or swipe down Quick Settings → **Edit** → drag **Send Clipboard** into your panel).
- **Remote Touch Control (Mac → Android):** Tap **Remote Touch Control** on the Dashboard and enable **BeamLink** under Android **Accessibility** settings so your Mac can tap, swipe, scroll, and press Back/Home/Recents.
  - **If Android shows "Restricted setting" / "App was denied access"** (standard on Android 13+ for sideloaded APKs):
    1. Close the dialog and open **Settings → Apps → BeamLink**.
    2. Tap the **⋮** menu icon in the top-right corner and select **Allow restricted settings** (confirm with your PIN/biometrics if prompted).
    3. Go back to **Settings → Accessibility → Installed apps → BeamLink** and toggle it **On**.
    *(If **Allow restricted settings** doesn't appear yet, tap **BeamLink** once inside **Installed apps** first.)*
- **Optional — Unattended Background Android → Mac Clipboard Sync:** Android 15 blocks silent background clipboard reads without window focus. `Mac → Phone` is always automatic; to enable experimental unattended `Phone → Mac` sync (same workaround KDE Connect uses):
  ```bash
  adb shell pm grant com.beamlink.mobile android.permission.READ_LOGS
  adb shell appops set com.beamlink.mobile SYSTEM_ALERT_WINDOW allow
  ```

---

## How to Use

- **Share Sheet:** In any app (Gallery, Chrome, Files, Screenshots), tap **Share → Send to Mac Clipboard** to push text, images, videos, or files straight to your Mac.
- **Quick Settings Tile:** After copying text or taking a screenshot, swipe down and tap **Send Clipboard** to push it immediately to your Mac clipboard.
- **Auto-Sync Clipboard:** Toggle **Auto-Sync Clipboard** on the Dashboard to receive copied items from your Mac automatically.
- **Screen Mirroring:**
  - Tap **View Mac Screen** to stream your Mac desktop in landscape with touch (tap = click, hold = right-click, drag) and a **Keys** typing bar.
  - Tap **Share Screen to Mac** to stream your phone screen + internal audio to your Mac.
  - For restrictive NATs/cellular networks where direct P2P cannot connect, add an optional **TURN server** under **Settings**.
  - **OS Limitations:** Screen share pauses when either device sleeps or locks, remote control is blocked on lock screens, macOS suspends capture with the lid closed unless an external/virtual display is active, Android blanks `FLAG_SECURE` (banking/DRM/password) apps, and Android 14+ requires tapping **Start now** for each share.
- **Camera & Mic (First-Time Tour Built In):**
  - On the Dashboard under **Camera & Mic**, choose **Back/Front** and tap **Cam + Mic**, **Camera**, or **Mic** for either **Use Phone on Mac** or **Use Mac on Phone**. A 3-step quick tour appears on first use (replay anytime with **Guide**). On your Mac, these controls live under **BeamLink › Pairing & Settings › Camera & Mic**.
  - **Android Camera Picker:** Any app that launches Android's system camera chooser (`ACTION_IMAGE_CAPTURE`) can pick **BeamLink Mac Camera** to snap a photo from your Mac's webcam.
  - *Note:* Non-root Android 15 does not allow apps to replace the system Camera2/microphone device inside WhatsApp or Google Meet, so live Mac → Phone streams play inside BeamLink.
- **Ping Mac:** Tap **Ping Mac** on the Dashboard to ring your Mac continuously until stopped.
- **Custom Downloads Folder:** Open **Settings → Storage → Downloads Folder** to pick any folder for received files (or **Reset to Default**).

---

## Security Practices

- **No Secrets in Source Control** — Credentials load from gitignored `local.properties` into `BuildConfig` or encrypted `SharedPreferences` wrapped by an `AndroidKeyStore` AES-256-GCM key.
- **Cloud Backup Excluded** — `allowBackup="false"` and `data_extraction_rules.xml` exclude secret prefs.
- **Strict TLS & Path Safety** — Cleartext HTTP disabled; incoming filenames sanitized against traversal; non-exported internal services.
- **Verified Cross-Platform Crypto** — `:core-protocol:test` asserts exact shared HKDF/AES-GCM test vectors against macOS `BeamCoreTests`.

---

## License & All Rights Reserved

**Copyright © 2026 Japheth Jerry ([Prince-Japheth](https://github.com/Prince-Japheth)). All Rights Reserved.**

> Required Notice: Copyright (c) 2026 Japheth Jerry (https://github.com/Prince-Japheth). All Rights Reserved.

This software is licensed for **noncommercial use only** under the [PolyForm Noncommercial License 1.0.0](https://polyformproject.org/licenses/noncommercial/1.0.0). See [LICENSE](./LICENSE) for the full terms.

All commercial rights are expressly reserved by the copyright holder. For commercial licensing inquiries, contact [princejaphethjj@gmail.com](mailto:princejaphethjj@gmail.com).

## Companion Apps
- [**beamlink-macos**](https://github.com/Prince-Japheth/beamlink-macos) — Companion macOS menu bar app for BeamLink.
- [**BeamClip**](https://github.com/Prince-Japheth/beamclip) — Standalone macOS menu bar clipboard manager (Maccy-inspired) with pinning and on-device Vision OCR search.
