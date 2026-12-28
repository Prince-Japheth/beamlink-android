# KDE Online — Android

End-to-end encrypted, zero-database-storage KDE Connect companion for Android (Kotlin + Jetpack Compose), powered by **Supabase Realtime Broadcast + Presence** over TLS WebSockets (`wss://`).

## Quick Start

1. Copy `local.properties.example` to `local.properties` and set `sdk.dir`, `KDE_SUPABASE_URL`, and `KDE_SUPABASE_KEY` (never committed to Git).
2. Build & test: `./gradlew :core-protocol:test :core-realtime:test :app:assembleDebug`
3. Install on device: `adb install -r app/build/outputs/apk/debug/app-debug.apk`
4. Pair with the macOS app via QR code or `KDE1-...` pairing code, and tap **Add to Control Center** on the dashboard to add the Quick Settings tile.

