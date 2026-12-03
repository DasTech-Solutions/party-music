# SyncParty Real-Device Testing Checklist

> Automated JVM unit tests (`SyncPartyCoreTests`) verify protocol framing, room/token security, NTP clock math, drift correction, and ad isolation. Physical multi-device RF/audio tests below must be executed on real Android handsets.

## 1. Two-Device Baseline
- [ ] Enable Host Personal Hotspot or Local-Only Hotspot on Phone A and launch a Party Room.
- [ ] Connect Phone B to Phone A's Hotspot Wi-Fi.
- [ ] Verify Phone B auto-discovers the Party Room via LAN beacon, scans QR code, or connects via 6-digit Room Code + Host IP.
- [ ] Import local MP3/M4A/WAV track on Phone A (not present on Phone B) and press Play.
- [ ] Confirm audio streams to Phone B and plays synchronously; test Pause, Resume, Seek, Next, Previous.
- [ ] Adjust Personal Volume slider on Phone B and verify Phone A's volume is unaffected.

## 2. Background & Resilience
- [ ] Turn off screen on both Host and Listener phones; verify background playback continues via `MediaSessionService`.
- [ ] Test Host Approval toggle (approve & reject pending listener).
- [ ] Toggle Wi-Fi off/on on Listener to verify Auto Reconnect and re-synchronization.
- [ ] Close Party Room on Host and verify Listener stops cleanly and returns to standby.

## 3. Scaling & Network Health (3, 5, 10, 15+ Phones)
- [ ] Connect 3–5 phones across different Android versions/OEMs and check **Sync & Network Diagnostics** (RTT, jitter, drift, buffer %).
- [ ] Scale up to 10+ phones on a 5GHz Hotspot; verify **Dynamic Host Capacity** updates Kbps throughput, heap usage, and warnings without crashing.

## 4. Offline Isolation & Privacy
- [ ] Enable Airplane Mode + Wi-Fi only (no cellular/internet) and verify full Offline Party Mode operates with zero errors and zero ad requests.
