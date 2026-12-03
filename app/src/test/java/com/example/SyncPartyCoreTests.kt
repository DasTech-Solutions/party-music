package com.example

import app.syncparty.dts.ads.manager.AdManager
import app.syncparty.dts.ads.manager.AdState
import com.example.network.protocol.PartyProtocol
import com.example.sync.ClockSyncEngine
import com.example.sync.DriftCorrectionAction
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

        // Within +/-20ms deadband -> no adjustment
        val inSync = engine.evaluateDriftCorrection(expectedPositionMs = 10_000L, actualClientPositionMs = 9_988L)
        assertEquals(DriftCorrectionAction.None, inSync)

        // Moderate drift (80ms behind) -> gentle speed up
        val behind = engine.evaluateDriftCorrection(expectedPositionMs = 10_080L, actualClientPositionMs = 10_000L)
        assertTrue(behind is DriftCorrectionAction.AdjustPlaybackSpeed)
        assertTrue((behind as DriftCorrectionAction.AdjustPlaybackSpeed).speed > 1.0f)

        // Large drift (350ms ahead) -> hard seek back to expected timeline
        val farAhead = engine.evaluateDriftCorrection(expectedPositionMs = 10_000L, actualClientPositionMs = 10_350L)
        assertTrue(farAhead is DriftCorrectionAction.HardSeek)
        assertEquals(10_000L, (farAhead as DriftCorrectionAction.HardSeek).targetPositionMs)
    }

    @Test
    fun adManagerStrictlyEnforcesOfflineAndPlaybackIsolation() {
        val adManager = AdManager(null)
        adManager.setOfflinePartyModeState(true)
        assertFalse(adManager.loadBannerAd())
        assertEquals(AdState.OFFLINE_ISOLATED, adManager.adState.value)
    }
}
