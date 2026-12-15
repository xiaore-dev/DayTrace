package org.daytrace.core

import org.junit.Assert.assertEquals
import org.junit.Test

class UnifiedStateClassifierTest {
    @Test
    fun sleepHasHighestPriority() {
        assertEquals(
            ActivityClass.SUSPENDED,
            classify(sleep = SleepDimension.PREPARING, screen = ScreenDimension.LOCKED, idle = IdleDimension.IDLE),
        )
        assertEquals(
            ActivityClass.UNKNOWN,
            classify(sleep = SleepDimension.UNKNOWN, screen = ScreenDimension.LOCKED, idle = IdleDimension.IDLE),
        )
    }

    @Test
    fun screenOutranksIdleAndWindow() {
        assertEquals(
            ActivityClass.LOCKED,
            classify(screen = ScreenDimension.LOCKED, idle = IdleDimension.IDLE, window = WindowDimension.PRESENT),
        )
        assertEquals(
            ActivityClass.UNKNOWN,
            classify(screen = ScreenDimension.UNKNOWN, idle = IdleDimension.IDLE, window = WindowDimension.PRESENT),
        )
    }

    @Test
    fun idleAndWindowDetermineOnlyTheRemainingKnownAwakeUnlockedCase() {
        assertEquals(ActivityClass.IDLE, classify(idle = IdleDimension.IDLE, window = WindowDimension.UNKNOWN))
        assertEquals(ActivityClass.ACTIVE, classify(idle = IdleDimension.ACTIVE, window = WindowDimension.PRESENT))
        assertEquals(ActivityClass.UNKNOWN, classify(idle = IdleDimension.ACTIVE, window = WindowDimension.ABSENT))
        assertEquals(ActivityClass.UNKNOWN, classify(idle = IdleDimension.UNKNOWN, window = WindowDimension.PRESENT))
    }

    @Test
    fun explicitHealthyBaselineClassifiesActive() {
        assertEquals(ActivityClass.ACTIVE, UnifiedStateClassifier.classify(HEALTHY_ACTIVE_STATE))
    }

    private fun classify(
        sleep: SleepDimension = SleepDimension.AWAKE,
        screen: ScreenDimension = ScreenDimension.UNLOCKED,
        idle: IdleDimension = IdleDimension.ACTIVE,
        window: WindowDimension = WindowDimension.PRESENT,
    ): ActivityClass = UnifiedStateClassifier.classify(UnifiedState(window, idle, screen, sleep))

    private companion object {
        val HEALTHY_ACTIVE_STATE = UnifiedState(
            window = WindowDimension.PRESENT,
            idle = IdleDimension.ACTIVE,
            screen = ScreenDimension.UNLOCKED,
            sleep = SleepDimension.AWAKE,
        )
    }
}
