# Changelog

## [1.0.0] - 2026-12-02
### Added
- Complete Offline Party Mode architecture (TCP Control, HTTP Range LAN Audio Streamer, UDP Clock Sync, UDP LAN Room Discovery).
- `ClockSyncEngine` with NTP 4-timestamp estimation, lowest-RTT outlier rejection, and smooth micro-speed / hard-seek drift correction.
- Media3 ExoPlayer engine + `SyncPartyPlaybackService` (`MediaSessionService`) for background playback and audio focus.
- Zero-permission SAF Local Music Library, MediaStore audio indexing, embedded album artwork extraction, and Room playlists.
- CameraX + ZXing live QR code scanner and QR invite generator.
- Dynamic Host Capacity monitoring (active client tracking, LAN Kbps throughput, heap monitoring, overload protection without hardcoded client caps).
- Full 18-screen Material 3 Midnight Navy studio UI with adaptive `NavigationBar` / `NavigationRail`.
- Isolated Online Music Module and Advertisement Container with strict offline/playback suppression.
- JVM unit test suite (`SyncPartyCoreTests`).
