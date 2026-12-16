package org.daytrace.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class UsageObservationNormalizerTest {
    @Test
    fun allPrototypeUsageEventsNormalizeToTypedFactsWithoutDayTraceClaims() {
        val types = listOf(
            "ACTIVITY_RESUMED", "ACTIVITY_PAUSED", "ACTIVITY_STOPPED", "KEYGUARD_SHOWN", "KEYGUARD_HIDDEN",
            "SCREEN_INTERACTIVE", "SCREEN_NON_INTERACTIVE", "DEVICE_SHUTDOWN", "DEVICE_STARTUP", "USER_INTERACTION",
        )
        val rows = types.mapIndexed { index, type -> StoredUsageRow(100L + index, type, "org.example.synthetic") }

        val normalized = UsageObservationNormalizer.normalize(rows)

        assertEquals(types.size, normalized.size)
        assertEquals(types, normalized.map { it.originalType })
        assertEquals(rows.map { it.eventTimeMs }, normalized.map { it.eventTimeEpochMs })
        assertTrue(normalized.take(3).all { it is NormalizedUsageObservation.ActivityTransition })
        assertEquals(
            listOf(
                DayTraceDisposition.NO_UNIQUE_WINDOW_MAPPING,
                DayTraceDisposition.NO_UNIQUE_WINDOW_MAPPING,
                DayTraceDisposition.NO_UNIQUE_WINDOW_MAPPING,
                DayTraceDisposition.CANDIDATE_SCREEN_SIGNAL,
                DayTraceDisposition.CANDIDATE_SCREEN_SIGNAL,
                DayTraceDisposition.NOT_SCREEN_LOCK_STATE,
                DayTraceDisposition.NOT_SCREEN_LOCK_STATE,
                DayTraceDisposition.APPROXIMATE_BOOT_BOUNDARY,
                DayTraceDisposition.APPROXIMATE_BOOT_BOUNDARY,
                DayTraceDisposition.NOT_IDLE_TRANSITION,
            ),
            normalized.map { it.dayTraceDisposition },
        )
        assertEquals("org.example.synthetic", (normalized.first() as NormalizedUsageObservation.ActivityTransition).packageName)
        assertEquals("org.example.synthetic", (normalized.last() as NormalizedUsageObservation.UserInteraction).packageName)
    }

    @Test
    fun normalizationDoesNotSortOrInventIdleSleepOrWindowState() {
        val rows = listOf(
            StoredUsageRow(200, "KEYGUARD_HIDDEN", ""),
            StoredUsageRow(100, "ACTIVITY_RESUMED", "org.example.synthetic"),
            StoredUsageRow(150, "USER_INTERACTION", "org.example.synthetic"),
        )

        val normalized = UsageObservationNormalizer.normalize(rows)

        assertEquals(listOf(200L, 100L, 150L), normalized.map { it.eventTimeEpochMs })
        assertFalse(normalized.any { it.dayTraceDisposition == DayTraceDisposition.NOT_IDLE_TRANSITION && it !is NormalizedUsageObservation.UserInteraction })
        assertTrue(normalized.none { it is NormalizedUsageObservation.DisplayInteractivity })
        assertTrue(normalized.none { it.dayTraceDisposition == DayTraceDisposition.CANDIDATE_SCREEN_SIGNAL && it !is NormalizedUsageObservation.KeyguardTransition })
    }

    @Test
    fun resumeSummaryCountsOnlyLifecycleSignalsAndUsesStableRanking() {
        val counts = UsageObservationSummary.resumedByPackage(
            listOf(
                StoredUsageRow(100, "ACTIVITY_RESUMED", "org.example.b"),
                StoredUsageRow(101, "ACTIVITY_PAUSED", "org.example.a"),
                StoredUsageRow(102, "ACTIVITY_RESUMED", "org.example.a"),
                StoredUsageRow(103, "ACTIVITY_RESUMED", "org.example.a"),
                StoredUsageRow(104, "USER_INTERACTION", "org.example.c"),
                StoredUsageRow(105, "ACTIVITY_RESUMED", ""),
            ),
        )

        assertEquals(
            listOf(PackageResumeCount("org.example.a", 2), PackageResumeCount("org.example.b", 1)),
            counts,
        )
    }
}
