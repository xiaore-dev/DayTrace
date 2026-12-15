package org.daytrace.core

import java.math.BigInteger

/** Paired wall/monotonic readings from one positively identified device boot epoch. */
data class ClockAnchor(
    val wallTimeMs: Long,
    val elapsedRealtimeMs: Long,
    val bootEpochId: String?,
)

sealed interface ClockMappingResult {
    data class Mapped(val elapsedMs: Long) : ClockMappingResult
    data class Rejected(val reason: Reason) : ClockMappingResult

    enum class Reason {
        NEGATIVE_INPUT,
        MISSING_BOOT_IDENTITY,
        CROSS_BOOT,
        WALL_CLOCK_BACKWARD,
        ELAPSED_NOT_INCREASING,
        DRIFT_OVER_LIMIT,
        EVENT_OUTSIDE_ANCHORS,
        OVERFLOW,
    }
}

/**
 * Maps only event times bracketed by two anchors on the same known boot epoch. No extrapolation is
 * allowed: a current sync cannot safely assign elapsed time to arbitrarily old UsageEvents.
 */
object WallElapsedClockBridge {
    fun map(
        eventWallTimeMs: Long,
        earlier: ClockAnchor,
        later: ClockAnchor,
        maxAnchorDriftMs: Long,
    ): ClockMappingResult {
        if (eventWallTimeMs < 0 || earlier.wallTimeMs < 0 || later.wallTimeMs < 0 ||
            earlier.elapsedRealtimeMs < 0 || later.elapsedRealtimeMs < 0 || maxAnchorDriftMs < 0
        ) return rejected(ClockMappingResult.Reason.NEGATIVE_INPUT)

        val bootA = earlier.bootEpochId?.takeIf(String::isNotBlank)
            ?: return rejected(ClockMappingResult.Reason.MISSING_BOOT_IDENTITY)
        val bootB = later.bootEpochId?.takeIf(String::isNotBlank)
            ?: return rejected(ClockMappingResult.Reason.MISSING_BOOT_IDENTITY)
        if (bootA != bootB) return rejected(ClockMappingResult.Reason.CROSS_BOOT)

        val wallSpan = BigInteger.valueOf(later.wallTimeMs).subtract(BigInteger.valueOf(earlier.wallTimeMs))
        val elapsedSpan = BigInteger.valueOf(later.elapsedRealtimeMs)
            .subtract(BigInteger.valueOf(earlier.elapsedRealtimeMs))
        if (wallSpan.signum() < 0) return rejected(ClockMappingResult.Reason.WALL_CLOCK_BACKWARD)
        if (wallSpan.signum() == 0 || elapsedSpan.signum() <= 0) {
            return rejected(ClockMappingResult.Reason.ELAPSED_NOT_INCREASING)
        }

        val drift = wallSpan.subtract(elapsedSpan).abs()
        if (drift > BigInteger.valueOf(maxAnchorDriftMs)) {
            return rejected(ClockMappingResult.Reason.DRIFT_OVER_LIMIT)
        }
        val eventDelta = BigInteger.valueOf(eventWallTimeMs).subtract(BigInteger.valueOf(earlier.wallTimeMs))
        if (eventDelta.signum() < 0 || eventDelta > wallSpan) {
            return rejected(ClockMappingResult.Reason.EVENT_OUTSIDE_ANCHORS)
        }

        val mapped = BigInteger.valueOf(earlier.elapsedRealtimeMs)
            .add(eventDelta.multiply(elapsedSpan).divide(wallSpan))
        val elapsed = try {
            mapped.longValueExact()
        } catch (_: ArithmeticException) {
            return rejected(ClockMappingResult.Reason.OVERFLOW)
        }
        return ClockMappingResult.Mapped(elapsed)
    }

    private fun rejected(reason: ClockMappingResult.Reason) = ClockMappingResult.Rejected(reason)
}
