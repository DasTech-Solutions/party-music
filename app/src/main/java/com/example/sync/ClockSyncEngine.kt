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

    @Volatile
    var hasSyncLock: Boolean = false
        private set

    /**
     * Immediately seeds an approximate clock offset from TCP AUTH_OK hostTimeMs before the first
     * UDP NTP reply arrives, preventing wild boot-clock seeks when joining a live song.
     */
    @Synchronized
    fun seedInitialOffset(hostMonotonicMs: Long, localMonotonicMs: Long) {
        if (samples.isEmpty() && hostMonotonicMs > 0L) {
            estimatedOffsetMs = hostMonotonicMs - localMonotonicMs
            hasSyncLock = true
        }
    }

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

        val candidateMedian = bestHalf.map { it.offsetMs }.sorted()[bestHalf.size / 2]
        estimatedOffsetMs = if (samples.size <= 3 || abs(candidateMedian - estimatedOffsetMs) > 60L) {
            candidateMedian
        } else {
            // Smooth small Wi-Fi jitter to avoid oscillating playback speed
            ((estimatedOffsetMs * 2L) + candidateMedian) / 3L
        }
        medianRttMs = sortedByRtt[sortedByRtt.size / 2].rttMs
        hasSyncLock = true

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
        hasSyncLock = false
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
     * Decides how a client should correct synchronization drift smoothly without audio cuts:
     *  - |drift| < deadbandMs : locked in sync, maintain 1.0x playback speed
     *  - deadbandMs <= |drift| <= hardSeekThresholdMs : smooth pitch-preserving speed bend (0.96x..1.04x)
     *  - |drift| > hardSeekThresholdMs : hard seek directly to expected host timeline position
     */
    fun evaluateDriftCorrection(
        expectedPositionMs: Long,
        actualClientPositionMs: Long,
        deadbandMs: Long = 5L,
        hardSeekThresholdMs: Long = 320L
    ): DriftCorrectionAction {
        val driftMs = expectedPositionMs - actualClientPositionMs
        val absDrift = abs(driftMs)
        return when {
            absDrift < deadbandMs -> DriftCorrectionAction.None
            absDrift <= hardSeekThresholdMs -> {
                // Positive drift means client is behind host -> nudge speed slightly above 1.0x
                val proportional = (absDrift / hardSeekThresholdMs.toFloat()) * 0.04f
                val step = proportional.coerceIn(0.005f, 0.04f)
                val signedDelta = if (driftMs > 0L) step else -step
                val targetSpeed = (1.0f + signedDelta).coerceIn(0.96f, 1.04f)
                DriftCorrectionAction.AdjustPlaybackSpeed(speed = targetSpeed, driftMs = driftMs)
            }
            else -> DriftCorrectionAction.HardSeek(
                targetPositionMs = expectedPositionMs.coerceAtLeast(0L),
                driftMs = driftMs
            )
        }
    }
}
