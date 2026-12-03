package com.example.sync

import kotlin.math.abs

data class ClockSample(
    val offsetMs: Long,
    val rttMs: Long
)

sealed class DriftCorrectionAction {
    data object None : DriftCorrectionAction()
    data class AdjustPlaybackSpeed(val speed: Float, val driftMs: Long) : DriftCorrectionAction()
    data class HardSeek(val targetPositionMs: Long, val driftMs: Long) : DriftCorrectionAction()
}

/**
 * Pure monotonic clock synchronization and drift correction engine.
 *
 * Uses NTP 4-timestamp offset estimation:
 *   t1 = client send time (client monotonic clock)
 *   t2 = host receive time (host monotonic clock)
 *   t3 = host reply time (host monotonic clock)
 *   t4 = client receive time (client monotonic clock)
 *
 *   rtt = (t4 - t1) - (t3 - t2)
 *   offset (host - client) = ((t2 - t1) + (t3 - t4)) / 2
 */
class ClockSyncEngine(private val maxSamples: Int = 12) {

    private val samples = ArrayDeque<ClockSample>()

    @Volatile
    var estimatedOffsetMs: Long = 0L
        private set

    @Volatile
    var medianRttMs: Long = 0L
        private set

    @Volatile
    var jitterMs: Long = 0L
        private set

    @Synchronized
    fun recordSample(t1ClientSend: Long, t2HostRecv: Long, t3HostSend: Long, t4ClientRecv: Long): ClockSample {
        val rtt = ((t4ClientRecv - t1ClientSend) - (t3HostSend - t2HostRecv)).coerceAtLeast(0L)
        val offset = ((t2HostRecv - t1ClientSend) + (t3HostSend - t4ClientRecv)) / 2L
        val sample = ClockSample(offsetMs = offset, rttMs = rtt)

        if (samples.size >= maxSamples) {
            samples.removeFirst()
        }
        samples.addLast(sample)

        // Filter to lowest-RTT half to reject Wi-Fi queuing spikes
        val sortedByRtt = samples.sortedBy { it.rttMs }
        val bestHalfCount = ((sortedByRtt.size + 1) / 2).coerceAtLeast(1)
        val bestHalf = sortedByRtt.take(bestHalfCount)

        estimatedOffsetMs = bestHalf.map { it.offsetMs }.sorted()[bestHalf.size / 2]
        medianRttMs = sortedByRtt[sortedByRtt.size / 2].rttMs

        if (samples.size >= 2) {
            val diffs = samples.zipWithNext { a, b -> abs(b.rttMs - a.rttMs) }
            jitterMs = diffs.sum() / diffs.size
        }
        return sample
    }

    @Synchronized
    fun reset() {
        samples.clear()
        estimatedOffsetMs = 0L
        medianRttMs = 0L
        jitterMs = 0L
    }

    /** Converts a local client monotonic timestamp to estimated Host monotonic time. */
    fun localToHostTime(localMonotonicMs: Long): Long = localMonotonicMs + estimatedOffsetMs

    /** Converts a Host scheduled timestamp into the client's local monotonic clock. */
    fun hostToLocalTime(hostMonotonicMs: Long): Long = hostMonotonicMs - estimatedOffsetMs

    /**
     * Computes expected track playback position at current host time given the anchor
     * (anchorTrackPositionMs at anchorHostTimeMs).
     */
    fun computeExpectedPositionMs(
        anchorTrackPositionMs: Long,
        anchorHostTimeMs: Long,
        currentHostTimeMs: Long,
        isPlaying: Boolean
    ): Long {
        if (!isPlaying) return anchorTrackPositionMs.coerceAtLeast(0L)
        val elapsed = (currentHostTimeMs - anchorHostTimeMs).coerceAtLeast(0L)
        return (anchorTrackPositionMs + elapsed).coerceAtLeast(0L)
    }

    /**
     * Decides how a client should correct synchronization drift without harsh audio artifacts:
     *  - |drift| <= 20ms : in-sync deadband, maintain 1.0x playback speed
     *  - 20ms < |drift| <= 140ms : gentle pitch-preserving speed bend (0.98x..1.02x)
     *  - |drift| > 140ms : hard seek directly to expected position
     */
    fun evaluateDriftCorrection(
        expectedPositionMs: Long,
        actualClientPositionMs: Long
    ): DriftCorrectionAction {
        val driftMs = expectedPositionMs - actualClientPositionMs
        val absDrift = abs(driftMs)
        return when {
            absDrift <= 20L -> DriftCorrectionAction.None
            absDrift <= 140L -> {
                // Positive drift means client is behind host -> speed up slightly
                val delta = (driftMs / 140.0f) * 0.025f
                val targetSpeed = (1.0f + delta).coerceIn(0.975f, 1.025f)
                DriftCorrectionAction.AdjustPlaybackSpeed(speed = targetSpeed, driftMs = driftMs)
            }
            else -> DriftCorrectionAction.HardSeek(
                targetPositionMs = expectedPositionMs.coerceAtLeast(0L),
                driftMs = driftMs
            )
        }
    }
}
