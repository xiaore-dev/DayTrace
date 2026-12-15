package org.daytrace.core

import org.junit.Assert.assertEquals
import org.junit.Test

class WallElapsedClockBridgeTest {
    @Test
    fun mapsOnlyWithinSameBootAnchorRange() {
        assertEquals(
            ClockMappingResult.Mapped(600),
            WallElapsedClockBridge.map(1_500, anchor(1_000, 100), anchor(2_000, 1_100), 0),
        )
    }

    @Test
    fun boundedAnchorDriftUsesIntegerInterpolation() {
        assertEquals(
            ClockMappingResult.Mapped(550),
            WallElapsedClockBridge.map(1_500, anchor(1_000, 100), anchor(2_000, 1_000), 100),
        )
    }

    @Test
    fun exactAnchorTimesMapToExactElapsedReadings() {
        val a = anchor(10_000, 5_000)
        val b = anchor(20_000, 15_000)
        assertEquals(ClockMappingResult.Mapped(5_000), WallElapsedClockBridge.map(10_000, a, b, 0))
        assertEquals(ClockMappingResult.Mapped(15_000), WallElapsedClockBridge.map(20_000, a, b, 0))
    }

    @Test
    fun refusesMissingOrDifferentBootIdentity() {
        val a = anchor(1_000, 100)
        assertRejected(ClockMappingResult.Reason.MISSING_BOOT_IDENTITY) {
            WallElapsedClockBridge.map(1_500, a.copy(bootEpochId = null), anchor(2_000, 1_100), 0)
        }
        assertRejected(ClockMappingResult.Reason.CROSS_BOOT) {
            WallElapsedClockBridge.map(1_500, a, anchor(2_000, 1_100, "boot-b"), 0)
        }
    }

    @Test
    fun rejectsClockOrElapsedRegressionAndExcessiveDrift() {
        val a = anchor(2_000, 100)
        assertRejected(ClockMappingResult.Reason.WALL_CLOCK_BACKWARD) {
            WallElapsedClockBridge.map(1_500, a, anchor(1_000, 1_100), 10_000)
        }
        assertRejected(ClockMappingResult.Reason.ELAPSED_NOT_INCREASING) {
            WallElapsedClockBridge.map(1_500, anchor(1_000, 500), anchor(2_000, 500), 10_000)
        }
        assertRejected(ClockMappingResult.Reason.DRIFT_OVER_LIMIT) {
            WallElapsedClockBridge.map(1_500, anchor(1_000, 100), anchor(2_000, 1_000), 99)
        }
    }

    @Test
    fun rejectsOutOfRangeAndNegativeInputsInsteadOfExtrapolating() {
        val a = anchor(1_000, 100)
        val b = anchor(2_000, 1_100)
        assertRejected(ClockMappingResult.Reason.EVENT_OUTSIDE_ANCHORS) {
            WallElapsedClockBridge.map(999, a, b, 0)
        }
        assertRejected(ClockMappingResult.Reason.EVENT_OUTSIDE_ANCHORS) {
            WallElapsedClockBridge.map(2_001, a, b, 0)
        }
        assertRejected(ClockMappingResult.Reason.NEGATIVE_INPUT) {
            WallElapsedClockBridge.map(-1, a, b, 0)
        }
    }

    private fun anchor(wallMs: Long, elapsedMs: Long, boot: String = "synthetic-boot") =
        ClockAnchor(wallMs, elapsedMs, boot)

    private fun assertRejected(reason: ClockMappingResult.Reason, action: () -> ClockMappingResult) {
        assertEquals(ClockMappingResult.Rejected(reason), action())
    }
}
