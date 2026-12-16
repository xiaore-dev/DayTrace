package org.daytrace.android

/** A typed, loss-minimizing view of UsageEvents. It is deliberately not a schema-1 event. */
sealed interface NormalizedUsageObservation {
    val eventTimeEpochMs: Long
    val originalType: String
    val dayTraceDisposition: DayTraceDisposition
    val displayLabel: String
    val limitation: String

    data class ActivityTransition(
        override val eventTimeEpochMs: Long,
        override val originalType: String,
        val packageName: String,
        val phase: Phase,
    ) : NormalizedUsageObservation {
        override val dayTraceDisposition = DayTraceDisposition.NO_UNIQUE_WINDOW_MAPPING
        override val displayLabel: String get() = when (phase) {
            Phase.RESUMED -> "Activity resumed"
            Phase.PAUSED -> "Activity paused"
            Phase.STOPPED -> "Activity stopped"
        }
        override val limitation = "Lifecycle signal; not a unique foreground window."
        enum class Phase { RESUMED, PAUSED, STOPPED }
    }

    data class KeyguardTransition(
        override val eventTimeEpochMs: Long,
        override val originalType: String,
        val locked: Boolean,
    ) : NormalizedUsageObservation {
        override val dayTraceDisposition = DayTraceDisposition.CANDIDATE_SCREEN_SIGNAL
        override val displayLabel: String get() = if (locked) "Keyguard shown" else "Keyguard hidden"
        override val limitation = "Candidate screen signal; not verified as a universal lock state."
    }

    data class DisplayInteractivity(
        override val eventTimeEpochMs: Long,
        override val originalType: String,
        val interactive: Boolean,
    ) : NormalizedUsageObservation {
        override val dayTraceDisposition = DayTraceDisposition.NOT_SCREEN_LOCK_STATE
        override val displayLabel: String get() = if (interactive) "Screen interactive" else "Screen non-interactive"
        override val limitation = "Display signal; not a lock-state or system-sleep event."
    }

    data class DeviceLifecycleMarker(
        override val eventTimeEpochMs: Long,
        override val originalType: String,
        val startup: Boolean,
    ) : NormalizedUsageObservation {
        override val dayTraceDisposition = DayTraceDisposition.APPROXIMATE_BOOT_BOUNDARY
        override val displayLabel: String get() = if (startup) "Device startup marker" else "Device shutdown marker"
        override val limitation = "UsageStats marker; not an exact boot boundary."
    }

    data class UserInteraction(
        override val eventTimeEpochMs: Long,
        override val originalType: String,
        val packageName: String,
    ) : NormalizedUsageObservation {
        override val dayTraceDisposition = DayTraceDisposition.NOT_IDLE_TRANSITION
        override val displayLabel = "User interaction reported"
        override val limitation = "Per-package event; not a continuous input-idle transition."
    }
}

enum class DayTraceDisposition {
    NO_UNIQUE_WINDOW_MAPPING,
    CANDIDATE_SCREEN_SIGNAL,
    NOT_SCREEN_LOCK_STATE,
    APPROXIMATE_BOOT_BOUNDARY,
    NOT_IDLE_TRANSITION,
}

/** Normalizes stored Android event names without fabricating DayTrace state, run, or elapsed time. */
internal object UsageObservationNormalizer {
    fun normalize(rows: List<StoredUsageRow>): List<NormalizedUsageObservation> = rows.mapNotNull { row ->
        when (row.eventType) {
            "ACTIVITY_RESUMED" -> NormalizedUsageObservation.ActivityTransition(
                row.eventTimeMs, row.eventType, row.packageName,
                NormalizedUsageObservation.ActivityTransition.Phase.RESUMED,
            )
            "ACTIVITY_PAUSED" -> NormalizedUsageObservation.ActivityTransition(
                row.eventTimeMs, row.eventType, row.packageName,
                NormalizedUsageObservation.ActivityTransition.Phase.PAUSED,
            )
            "ACTIVITY_STOPPED" -> NormalizedUsageObservation.ActivityTransition(
                row.eventTimeMs, row.eventType, row.packageName,
                NormalizedUsageObservation.ActivityTransition.Phase.STOPPED,
            )
            "KEYGUARD_SHOWN" -> NormalizedUsageObservation.KeyguardTransition(row.eventTimeMs, row.eventType, locked = true)
            "KEYGUARD_HIDDEN" -> NormalizedUsageObservation.KeyguardTransition(row.eventTimeMs, row.eventType, locked = false)
            "SCREEN_INTERACTIVE" -> NormalizedUsageObservation.DisplayInteractivity(row.eventTimeMs, row.eventType, interactive = true)
            "SCREEN_NON_INTERACTIVE" -> NormalizedUsageObservation.DisplayInteractivity(row.eventTimeMs, row.eventType, interactive = false)
            "DEVICE_STARTUP" -> NormalizedUsageObservation.DeviceLifecycleMarker(row.eventTimeMs, row.eventType, startup = true)
            "DEVICE_SHUTDOWN" -> NormalizedUsageObservation.DeviceLifecycleMarker(row.eventTimeMs, row.eventType, startup = false)
            "USER_INTERACTION" -> NormalizedUsageObservation.UserInteraction(row.eventTimeMs, row.eventType, row.packageName)
            else -> null
        }
    }
}

internal data class PackageResumeCount(val packageName: String, val count: Int)

/** Counts observed lifecycle markers only; it does not estimate foreground duration. */
internal object UsageObservationSummary {
    fun resumedByPackage(rows: List<StoredUsageRow>): List<PackageResumeCount> = rows
        .asSequence()
        .filter { it.eventType == "ACTIVITY_RESUMED" && it.packageName.isNotBlank() }
        .groupingBy { it.packageName }
        .eachCount()
        .map { (packageName, count) -> PackageResumeCount(packageName, count) }
        .sortedWith(compareByDescending<PackageResumeCount> { it.count }.thenBy { it.packageName })
}
