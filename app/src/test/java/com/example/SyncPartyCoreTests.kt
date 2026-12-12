package com.example

import androidx.compose.ui.unit.dp
import app.syncparty.dts.ads.manager.AdManager
import app.syncparty.dts.ads.manager.AdState
import com.example.audio.cache.GuestTrackCacheManager
import com.example.audio.receiver.ClientAudioReceiver
import com.example.core.common.QrCodeUtils
import java.io.File
import java.net.ServerSocket
import kotlin.concurrent.thread
import com.example.core.model.PartyRoom
import com.example.core.model.WifiDirectPeer
import com.example.core.model.WifiDirectPeerStatus
import com.example.network.client.GuestConnectionState
import com.example.network.client.GuestPartyClient
import com.example.network.p2p.WifiDirectP2pManager
import com.example.network.protocol.PartyProtocol
import com.example.sync.ClockSyncEngine
import com.example.sync.DriftCorrectionAction
import com.example.ui.theme.SyncWindowSizeClass
import com.example.ui.theme.computeSyncPartyDimens
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncPartyCoreTests {

    @Test
    fun roomCodeAndSessionTokenValidation() {
        val code = PartyProtocol.generateRoomCode()
        assertEquals(6, code.length)
        assertTrue(PartyProtocol.isValidRoomCode(code))
        assertFalse(PartyProtocol.isValidRoomCode("12345"))
        assertFalse(PartyProtocol.isValidRoomCode("12AB56"))

        val tokenA = PartyProtocol.generateSessionToken()
        val tokenB = PartyProtocol.generateSessionToken()
        assertEquals(32, tokenA.length)
        assertTrue(tokenA != tokenB)
    }

    @Test
    fun audioPacketFrameRoundTripAndValidation() {
        val payload = byteArrayOf(10, 20, 30, 40, 50, -1, 127)
        val original = PartyProtocol.AudioPacketFrame(
            sequenceNumber = 42,
            presentationTimeMs = 123_456L,
            streamId = 7,
            payload = payload
        )
        val encoded = PartyProtocol.encodeAudioFrame(original)
        val decoded = PartyProtocol.decodeAudioFrame(encoded)

        assertNotNull(decoded)
        assertEquals(42, decoded!!.sequenceNumber)
        assertEquals(123_456L, decoded.presentationTimeMs)
        assertEquals(7, decoded.streamId)
        assertArrayEquals(payload, decoded.payload)

        // Corrupt magic header must be safely rejected
        encoded[0] = 0x00
        assertNull(PartyProtocol.decodeAudioFrame(encoded))
    }

    @Test
    fun udpSyncPacketRoundTrip() {
        val bytes = PartyProtocol.encodeUdpSyncReply(1000L, 1505L, 1507L)
        val parsed = PartyProtocol.decodeUdpSyncPacket(bytes)
        assertNotNull(parsed)
        assertEquals(Triple(1000L, 1505L, 1507L), parsed)
    }

    @Test
    fun clockSyncEngineEstimatesOffsetAndRejectsRttOutliers() {
        val engine = ClockSyncEngine(maxSamples = 8)
        // Suppose Host clock is +500ms ahead of Client clock, RTT = 20ms
        engine.recordSample(t1ClientSend = 1000L, t2HostRecv = 1510L, t3HostSend = 1510L, t4ClientRecv = 1020L)
        engine.recordSample(t1ClientSend = 2000L, t2HostRecv = 2510L, t3HostSend = 2510L, t4ClientRecv = 2020L)
        // High-RTT Wi-Fi spike sample (RTT 160ms) with skewed asymmetry
        engine.recordSample(t1ClientSend = 3000L, t2HostRecv = 3640L, t3HostSend = 3640L, t4ClientRecv = 3160L)
        engine.recordSample(t1ClientSend = 4000L, t2HostRecv = 4510L, t3HostSend = 4510L, t4ClientRecv = 4020L)

        assertEquals(500L, engine.estimatedOffsetMs)
        assertEquals(20L, engine.medianRttMs)
        assertEquals(5500L, engine.localToHostTime(5000L))
        assertEquals(5000L, engine.hostToLocalTime(5500L))
    }

    @Test
    fun driftCorrectionChoosesDeadbandSpeedBendOrHardSeek() {
        val engine = ClockSyncEngine()

        // Within +/-4ms (< 5ms) deadband -> no adjustment
        val inSync = engine.evaluateDriftCorrection(expectedPositionMs = 10_000L, actualClientPositionMs = 9_997L)
        assertEquals(DriftCorrectionAction.None, inSync)

        // Sub-12ms drift (8ms behind) -> gentle micro speed-up to keep < 5ms lock
        val slightBehind = engine.evaluateDriftCorrection(expectedPositionMs = 10_008L, actualClientPositionMs = 10_000L)
        assertTrue(slightBehind is DriftCorrectionAction.AdjustPlaybackSpeed)
        assertTrue((slightBehind as DriftCorrectionAction.AdjustPlaybackSpeed).speed > 1.0f)

        // Moderate drift (80ms behind) -> gentle speed up
        val behind = engine.evaluateDriftCorrection(expectedPositionMs = 10_080L, actualClientPositionMs = 10_000L)
        assertTrue(behind is DriftCorrectionAction.AdjustPlaybackSpeed)
        assertTrue((behind as DriftCorrectionAction.AdjustPlaybackSpeed).speed > 1.0f)

        // Large drift (350ms ahead, > 120ms threshold) -> hard seek back to expected timeline
        val farAhead = engine.evaluateDriftCorrection(expectedPositionMs = 10_000L, actualClientPositionMs = 10_350L)
        assertTrue(farAhead is DriftCorrectionAction.HardSeek)
        assertEquals(10_000L, (farAhead as DriftCorrectionAction.HardSeek).targetPositionMs)
    }

    @Test
    fun clientAudioReceiverBuildsAuthenticatedStreamCommand() {
        val connection = GuestConnectionState.Connected(
            roomCode = "748291",
            roomName = "Sunset Jam",
            hostName = "DJ Host",
            hostIp = "192.168.43.1",
            streamPort = 49211,
            udpSyncPort = 49212,
            sessionToken = "tok123456"
        )

        val cmd = ClientAudioReceiver.buildRemoteSyncCommand(
            type = PartyProtocol.TYPE_PLAY_SYNC,
            trackId = "trk-9",
            title = "Midnight Pulse",
            artist = "Neon Waves",
            album = "Afterhours",
            durationMs = 215_000L,
            mimeType = "audio/mpeg",
            streamPath = "",
            positionMs = 42_500L,
            hostTimeMs = 900_000L,
            isPlaying = true,
            connection = connection
        )

        assertNotNull(cmd)
        assertEquals("http://192.168.43.1:49211/stream?token=tok123456&trackId=trk-9", cmd!!.streamUrl)
        assertEquals("Midnight Pulse", cmd.track.title)
        assertEquals("Neon Waves", cmd.track.artist)
        assertEquals(42_500L, cmd.anchorPositionMs)
        assertEquals(900_000L, cmd.scheduledHostTimeMs)
        assertTrue(cmd.isPlaying)

        // Non-playback message types should be ignored by parse helper
        val ignored = ClientAudioReceiver.buildRemoteSyncCommand(
            type = PartyProtocol.TYPE_HEARTBEAT,
            trackId = "trk-9",
            title = "",
            artist = "",
            album = "",
            durationMs = 0L,
            mimeType = "",
            streamPath = "",
            positionMs = 0L,
            hostTimeMs = 0L,
            isPlaying = false,
            connection = connection
        )
        assertNull(ignored)
    }

    @Test
    fun adManagerStrictlyEnforcesOfflineAndPlaybackIsolation() {
        val adManager = AdManager(null)
        assertTrue(adManager.bannerAdUnitId.startsWith("ca-app-pub-"))
        assertTrue(adManager.nativeAdUnitId.startsWith("ca-app-pub-"))
        assertTrue(adManager.interstitialAdUnitId.startsWith("ca-app-pub-"))
        assertTrue(adManager.appOpenAdUnitId.startsWith("ca-app-pub-"))

        adManager.setOfflinePartyModeState(true)
        assertFalse(adManager.canServeAds())
        assertFalse(adManager.loadBannerAd())
        assertFalse(adManager.loadNativeAd())
        assertFalse(adManager.loadInterstitialAd())
        assertFalse(adManager.loadAppOpenAd())
        assertEquals(AdState.OFFLINE_ISOLATED, adManager.adState.value)

        adManager.setOfflinePartyModeState(false)
        assertTrue(adManager.canServeAds())

        // Suppressing full-screen ads during playback/party keeps passive banners eligible while blocking popups
        adManager.setFullScreenAdsSuppressed(true)
        assertTrue(adManager.canServeAds())
        assertFalse(adManager.showNaturalTransitionInterstitial(activity = null))
        assertTrue(AdManager.MIN_INTERSTITIAL_INTERVAL_MS >= 90_000L)
        assertTrue(AdManager.MIN_GAP_AFTER_APP_OPEN_MS >= 45_000L)
        assertTrue(AdManager.NATURAL_TRANSITION_STEP_THRESHOLD >= 3)
    }

    @Test
    fun wifiDirectTxtRecordAndPeerServiceMergePrioritizesHosts() {
        val room = PartyRoom(
            roomCode = "748291",
            roomName = "Rooftop Bass",
            hostName = "DJ Pixel",
            hostIp = "192.168.49.1",
            controlPort = 49210,
            streamPort = 49211,
            udpSyncPort = 49212,
            sessionToken = PartyProtocol.generateSessionToken()
        )
        val txt = WifiDirectP2pManager.buildTxtRecord(room)
        val parsed = WifiDirectP2pManager.parseTxtRecord(txt)
        assertNotNull(parsed)
        assertEquals("748291", parsed!!.roomCode)
        assertEquals("Rooftop Bass", parsed.roomName)
        assertEquals("DJ Pixel", parsed.hostName)
        assertEquals(49210, parsed.controlPort)

        // Invalid room code should be ignored safely
        assertNull(WifiDirectP2pManager.parseTxtRecord(mapOf("code" to "BAD", "name" to "X")))

        val peerA = WifiDirectPeer(
            deviceAddress = "aa:bb:cc:dd:ee:01",
            deviceName = "Alpha Phone",
            status = WifiDirectPeerStatus.AVAILABLE
        )
        val peerB = WifiDirectPeer(
            deviceAddress = "aa:bb:cc:dd:ee:02",
            deviceName = "Zeta Phone",
            status = WifiDirectPeerStatus.AVAILABLE
        )
        val merged = WifiDirectP2pManager.mergePeersWithServices(
            rawPeers = listOf(peerA, peerB),
            servicesByAddress = mapOf(peerB.deviceAddress to parsed)
        )

        assertEquals(2, merged.size)
        // Peer B hosts SyncParty, so it must sort first ahead of alphabetically earlier Peer A
        assertEquals(peerB.deviceAddress, merged[0].deviceAddress)
        assertTrue(merged[0].isSyncPartyHost)
        assertEquals("748291", merged[0].partyRoomCode)
        assertFalse(merged[1].isSyncPartyHost)
    }

    @Test
    fun qrPayloadPreservesHotspotSsidPassphraseAndHostIp() {
        val payload = QrCodeUtils.buildPayload(
            code = "654321",
            ip = "192.168.43.1",
            controlPort = 49210,
            streamPort = 49211,
            udpSyncPort = 49212,
            token = "abcdef1234567890",
            ssid = "SyncParty_Live",
            passphrase = "party-pass-99",
            roomName = "Rooftop Sync"
        )
        assertNotNull(payload)
        assertEquals("SyncParty_Live", payload!!.ssid)
        assertEquals("party-pass-99", payload.passphrase)
        assertEquals("192.168.43.1", payload.hostIp)
        assertEquals("654321", payload.roomCode)
        assertEquals("Rooftop Sync", payload.roomName)

        // Invalid room code should return null
        assertNull(
            QrCodeUtils.buildPayload(
                code = "123",
                ip = "192.168.43.1",
                controlPort = 49210,
                streamPort = 49211,
                udpSyncPort = 49212,
                token = "abcdef1234567890",
                ssid = "SyncParty_Live",
                passphrase = "party-pass-99",
                roomName = "Rooftop Sync"
            )
        )
    }

    @Test
    fun adaptiveSizingScalesAcrossSmallAndLargeScreens() {
        val small = computeSyncPartyDimens(maxWidth = 320.dp, maxHeight = 568.dp)
        val regular = computeSyncPartyDimens(maxWidth = 400.dp, maxHeight = 840.dp)
        val tablet = computeSyncPartyDimens(maxWidth = 960.dp, maxHeight = 1280.dp)

        assertEquals(SyncWindowSizeClass.COMPACT_SMALL, small.sizeClass)
        assertEquals(SyncWindowSizeClass.COMPACT, regular.sizeClass)
        assertEquals(SyncWindowSizeClass.EXPANDED, tablet.sizeClass)

        assertTrue(small.scaleFactor < regular.scaleFactor)
        assertTrue(regular.scaleFactor < tablet.scaleFactor)
        assertTrue(small.buttonHeight >= 48.dp)
        assertTrue(small.qrCodeSize < tablet.qrCodeSize)
        assertTrue(small.heroArtworkSize < tablet.heroArtworkSize)
    }

    @Test
    fun guestCandidateHostIpsAndQrSecurityTypeSanitization() {
        // Loopback 127.0.0.1 must be deprioritized when a real Wi-Fi gateway IP is available
        val resolved = GuestPartyClient.resolveCandidateHostIps(
            primaryIp = "127.0.0.1",
            fallbackIps = listOf("192.168.43.1", "192.168.43.1", "")
        )
        assertEquals(listOf("192.168.43.1"), resolved)

        // When both primary and gateway exist, both are tried in order without duplicates
        val dual = GuestPartyClient.resolveCandidateHostIps(
            primaryIp = "192.168.221.1",
            fallbackIps = listOf("192.168.1.10", "192.168.221.1")
        )
        assertEquals(listOf("192.168.221.1", "192.168.1.10"), dual)

        // Quoted SSID and WPA3 security type are preserved cleanly in QrJoinPayload
        val payload = QrCodeUtils.buildPayload(
            code = "987654",
            ip = "192.168.43.1",
            controlPort = 49210,
            streamPort = 49211,
            udpSyncPort = 49212,
            token = "tok9876543210",
            ssid = "\"AndroidShare_42\"",
            passphrase = "secret-pass",
            roomName = "Club Sync",
            securityType = "WPA3"
        )
        assertNotNull(payload)
        assertEquals("AndroidShare_42", payload!!.ssid)
        assertEquals("wpa3", payload.securityType)
    }

    @Test
    fun clockSeedAndSmoothDriftPreventsPrematureHardSeek() {
        val engine = ClockSyncEngine()
        assertFalse(engine.hasSyncLock)

        // Seeding from AUTH_OK immediately locks approximate offset before UDP arrives
        engine.seedInitialOffset(hostMonotonicMs = 5_000_000L, localMonotonicMs = 1_000_000L)
        assertTrue(engine.hasSyncLock)
        assertEquals(4_000_000L, engine.estimatedOffsetMs)

        // 200ms drift uses smooth speed bend (not a stuttering HardSeek)
        val mediumDrift = engine.evaluateDriftCorrection(
            expectedPositionMs = 20_200L,
            actualClientPositionMs = 20_000L,
            deadbandMs = 18L,
            hardSeekThresholdMs = 350L
        )
        assertTrue(mediumDrift is DriftCorrectionAction.AdjustPlaybackSpeed)

        // 12ms drift within 18ms smooth deadband leaves playback speed untouched
        val tinyDrift = engine.evaluateDriftCorrection(
            expectedPositionMs = 20_012L,
            actualClientPositionMs = 20_000L,
            deadbandMs = 18L,
            hardSeekThresholdMs = 350L
        )
        assertEquals(DriftCorrectionAction.None, tinyDrift)
    }

    @Test
    fun guestTrackCacheDownloadsAtomicallyAndClearsOnPartyEnd() {
        val tempDir = File(System.getProperty("java.io.tmpdir"), "syncparty_cache_test_${System.nanoTime()}")
        val payloadBytes = ByteArray(16_384) { (it % 127).toByte() }

        val server = ServerSocket(0)
        val serverThread = thread(isDaemon = true) {
            runCatching {
                server.accept().use { client ->
                    val reader = client.getInputStream().bufferedReader()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val out = client.getOutputStream()
                    val header = "HTTP/1.1 200 OK\r\nContent-Length: ${payloadBytes.size}\r\nConnection: close\r\n\r\n"
                    out.write(header.toByteArray(Charsets.US_ASCII))
                    out.write(payloadBytes)
                    out.flush()
                }
            }
        }

        try {
            val cache = GuestTrackCacheManager(customCacheDir = tempDir)
            assertFalse(cache.isTrackCached("trk-42"))

            val url = "http://127.0.0.1:${server.localPort}/stream?token=abc&trackId=trk-42"
            val downloaded = cache.downloadTrackBlocking("trk-42", url)
            assertNotNull(downloaded)
            assertTrue(downloaded!!.exists())
            assertEquals(payloadBytes.size.toLong(), downloaded.length())
            assertTrue(cache.isTrackCached("trk-42"))
            assertArrayEquals(payloadBytes, downloaded.readBytes())
            assertEquals("PREFETCH_TRACK", PartyProtocol.TYPE_PREFETCH_TRACK)
            assertEquals("track_42_mp3", GuestTrackCacheManager.sanitizeTrackId("track/42:mp3"))

            // Leaving party wipes temporary cached tracks cleanly
            cache.clearPartyCache()
            assertFalse(cache.isTrackCached("trk-42"))
            assertEquals(0L, cache.totalCachedBytes())
        } finally {
            runCatching { server.close() }
            serverThread.join(1000L)
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun guestSongShareHeaderEncodingSanitizesCrlfAndPreservesUnicode() {
        val encoded = com.example.network.client.GuestSongShareUploader.encodeHeader("Party Mix\r\nEvil: 1 • বাংলা")
        assertFalse(encoded.contains("\r"))
        assertFalse(encoded.contains("\n"))
        val decoded = java.net.URLDecoder.decode(encoded, "UTF-8")
        assertEquals("Party MixEvil: 1 • বাংলা", decoded)
        assertEquals(50L * 1024L * 1024L, com.example.network.server.HostPartyServer.MAX_GUEST_UPLOAD_BYTES)
    }

    @Test
    fun radioBrowserStreamUrlSecurityAndTrackMapping() {
        assertTrue(com.example.online.RadioBrowserRepository.isSafePublicStreamUrl("https://stream.radiomusic.org/live.mp3"))
        assertTrue(com.example.online.RadioBrowserRepository.isSafePublicStreamUrl("http://media.example.com:8000/bengali"))
        // Private/loopback SSRF and playlist wrappers must be rejected
        assertFalse(com.example.online.RadioBrowserRepository.isSafePublicStreamUrl("http://127.0.0.1:8080/live.mp3"))
        assertFalse(com.example.online.RadioBrowserRepository.isSafePublicStreamUrl("http://192.168.43.1/stream"))
        assertFalse(com.example.online.RadioBrowserRepository.isSafePublicStreamUrl("http://10.0.0.1/stream"))
        assertFalse(com.example.online.RadioBrowserRepository.isSafePublicStreamUrl("https://stream.example.com/live.m3u8"))
        assertFalse(com.example.online.RadioBrowserRepository.isSafePublicStreamUrl("file:///etc/passwd"))

        val station = com.example.online.RadioStation(
            stationUuid = "abc-123-xyz",
            name = "Mirchi Bangla Live",
            streamUrl = "https://stream.example.com/mirchi.mp3",
            country = "India",
            codec = "MP3",
            bitrateKbps = 128
        )
        val track = station.toPartyTrack()
        assertTrue(track.id.startsWith("radio_"))
        assertEquals(0L, track.durationMs)
        assertEquals("Mirchi Bangla Live", track.title)
        assertEquals("audio/mpeg", track.mimeType)
    }

    @Test
    fun dualIpQrPreservesSecondaryHostIpAndProbeFindsReachablePort() {
        val payload = QrCodeUtils.buildPayload(
            code = "246810",
            ip = "192.168.221.1",
            secondaryIp = "192.168.1.25",
            controlPort = 49210,
            streamPort = 49211,
            udpSyncPort = 49212,
            token = "tok246810abcdef",
            ssid = "AndroidShare_99",
            passphrase = "pass-1234",
            roomName = "Living Room Party"
        )
        assertNotNull(payload)
        assertEquals("192.168.221.1", payload!!.hostIp)
        assertEquals("192.168.1.25", payload.secondaryHostIp)

        // Probe must skip unreachable candidates cleanly and return null for loopback-only inputs
        val loopbackOnly = kotlinx.coroutines.runBlocking {
            GuestPartyClient.probeReachableHostIp(
                candidateIps = listOf("127.0.0.1", "0.0.0.0", ""),
                port = 49210,
                timeoutMs = 200
            )
        }
        assertNull(loopbackOnly)
    }

    @Test
    fun liveRadioRelayHubFollowsRedirectsAndFansOutToMultipleClients() {
        assertEquals(
            "https://cdn.radio.org/live.mp3",
            com.example.network.server.LiveRadioRelayHub.resolveRedirectUrl(
                "http://start.radio.org/stream",
                "https://cdn.radio.org/live.mp3"
            )
        )
        assertEquals(
            "http://start.radio.org/audio/channel1.mp3",
            com.example.network.server.LiveRadioRelayHub.resolveRedirectUrl(
                "http://start.radio.org/stream",
                "/audio/channel1.mp3"
            )
        )

        val audioFrame = ByteArray(4096) { ((it * 7) % 121).toByte() }
        val upstreamConnections = java.util.concurrent.atomic.AtomicInteger(0)
        val mockUpstream = ServerSocket(0)
        val serverThread = thread(isDaemon = true) {
            runCatching {
                // Hop 1: 302 redirect to /live
                mockUpstream.accept().use { s1 ->
                    val r = s1.getInputStream().bufferedReader()
                    while (true) {
                        val line = r.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val resp = "HTTP/1.1 302 Found\r\nLocation: /live\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                    s1.getOutputStream().write(resp.toByteArray(Charsets.US_ASCII))
                    s1.getOutputStream().flush()
                }
                // Hop 2: single shared upstream audio stream
                mockUpstream.accept().use { s2 ->
                    upstreamConnections.incrementAndGet()
                    val r = s2.getInputStream().bufferedReader()
                    while (true) {
                        val line = r.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val out = s2.getOutputStream()
                    val headers = "HTTP/1.1 200 OK\r\nContent-Type: audio/mpeg\r\nConnection: close\r\n\r\n"
                    out.write(headers.toByteArray(Charsets.US_ASCII))
                    repeat(4) {
                        out.write(audioFrame)
                        out.flush()
                        Thread.sleep(25L)
                    }
                }
            }
        }

        val hub = com.example.network.server.LiveRadioRelayHub(context = null)
        com.example.network.server.LiveRadioRelayHub.allowLoopbackForTests = true
        try {
            val radioTrack = com.example.core.model.Track(
                id = "radio_test_station",
                title = "Test Live Radio",
                artist = "Live Radio",
                album = "Live Online Radio",
                durationMs = 0L,
                uriString = "http://127.0.0.1:${mockUpstream.localPort}/start",
                mimeType = "audio/mpeg"
            )
            hub.ensureActive(radioTrack)

            val client1Out = java.io.ByteArrayOutputStream()
            val client2Out = java.io.ByteArrayOutputStream()
            val dummySocket1 = java.net.Socket()
            val dummySocket2 = java.net.Socket()

            val t1 = thread(isDaemon = true) {
                hub.streamToClient(radioTrack, "GET", client1Out, dummySocket1)
            }
            val t2 = thread(isDaemon = true) {
                hub.streamToClient(radioTrack, "GET", client2Out, dummySocket2)
            }
            t1.join(4_000L)
            t2.join(4_000L)

            val resp1 = client1Out.toByteArray()
            val resp2 = client2Out.toByteArray()
            assertTrue(String(resp1, Charsets.US_ASCII).startsWith("HTTP/1.1 200 OK"))
            assertTrue(String(resp2, Charsets.US_ASCII).startsWith("HTTP/1.1 200 OK"))
            assertTrue("Client 1 should receive relayed audio bytes", resp1.size > audioFrame.size)
            assertTrue("Client 2 should receive relayed audio bytes", resp2.size > audioFrame.size)
            assertEquals("Only ONE shared upstream connection should be opened for Host + Guests", 1, upstreamConnections.get())
        } finally {
            com.example.network.server.LiveRadioRelayHub.allowLoopbackForTests = false
            hub.stop()
            runCatching { mockUpstream.close() }
            serverThread.join(1_000L)
        }
    }
}




