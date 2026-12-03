# SyncParty — Offline Multi-Device Synchronized Music Player

**Tagline:** One Music. Multiple Phones. One Party.

SyncParty turns multiple nearby Android smartphones into a coordinated wireless speaker system over local Wi-Fi or Hotspot—with **zero cloud backend, zero login, zero Firebase, and zero internet required** for Offline Party Mode.

## Core Architecture
- **Host–Client Star Network (Local Wi-Fi / Hotspot):**
  - `HostPartyServer`: TCP Control Server (`49210`), HTTP/1.1 Range Local Audio Stream Server (`49211`), UDP Monotonic Clock Sync Responder (`49212`), and Dynamic Host Capacity Monitor.
  - `PartyDiscoveryManager`: UDP LAN Room Discovery Beacon (`49215`) so listeners automatically discover active Host rooms on the same Hotspot/Wi-Fi.
  - `GuestPartyClient`: Authenticates with 6-digit Room Code + session token, performs NTP-style 4-timestamp clock offset estimation, and reports buffer/RTT/drift telemetry.
- **Audio & Synchronization Engine:**
  - `SyncPartyPlayerEngine` (AndroidX Media3 ExoPlayer) + `SyncPartyPlaybackService` (`MediaSessionService`).
  - Shared-source passthrough streaming (original MP3/AAC/M4A/WAV served via HTTP Range directly from Host storage without re-encoding per client or permanently saving files on Guest devices).
  - Scheduled future playback timestamps + continuous drift correction (`<=20ms` deadband, `20–140ms` pitch-preserving speed bend, `>140ms` hard seek).
- **Local Storage:**
  - Room Database (`SyncPartyDatabase`) for imported tracks, custom playlists, and recent parties.
  - DataStore Preferences (`SettingsRepository`) for theme, audio quality, sync pre-buffer, device name, and background playback toggles.
- **Isolated Online & Ad Boundary:**
  - `OnlineMusicManager` and `AdManager` are strictly isolated from Offline Party Mode and disabled while offline or while party playback is active.

## Running & Testing Locally
1. Build debug APK: `gradle :app:assembleDebug`
2. Run JVM unit tests: `gradle :app:testDebugUnitTest`
3. Install on 2+ physical Android devices connected to the Host's Hotspot or shared Wi-Fi network, tap **Create Party** on Device A, import local MP3/M4A/WAV audio via **Library**, and tap **Join Party** (QR scan, LAN discovery, or Room Code + Host IP) on Device B.

## Honest Technical Limitations
- Real-world synchronization accuracy across different Android manufacturers is influenced by hardware DAC pipeline latency and Wi-Fi jitter; zero-millisecond perfection is physically impossible, so SyncParty measures and exposes real RTT, offset, and drift in **Sync & Network Diagnostics**.
- Maximum simultaneous connected clients depends on the Host phone's Hotspot hardware, OEM SoftAP limits, and Wi-Fi channel quality rather than any arbitrary app-level cap.
