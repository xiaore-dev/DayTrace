package org.daytrace.core

data class ApplicationUsage(
    val app: String,
    val durationMs: Long,
    val activeShare: Double,
    val sessionCount: Int,
)

data class ActivitySummary(
    val activeMs: Long,
    val idleMs: Long,
    val lockedMs: Long,
    val suspendedMs: Long,
    val unknownMs: Long,
    val sessionCount: Int,
    val runCount: Int,
    val applications: List<ApplicationUsage>,
    val diagnostics: List<ReplayDiagnostic>,
    val unboundedGaps: List<Pair<String, ReplayGap>>,
) {
    val classifiedMs: Long get() = activeMs + idleMs + lockedMs + suspendedMs
    val coverageMs: Long get() = classifiedMs + unknownMs
    val classifiedShare: Double? get() = if (coverageMs == 0L) null else classifiedMs.toDouble() / coverageMs
}

/** Sums half-open Session intervals; gaps between runs never become UNKNOWN time. */
object StatisticsEngine {
    fun summarize(result: SessionOutput): ActivitySummary {
        val durations = ActivityClass.entries.associateWith { 0L }.toMutableMap()
        val applicationMs = mutableMapOf<String, Long>()
        val applicationSessions = mutableMapOf<String, Int>()
        val unbounded = mutableListOf<Pair<String, ReplayGap>>()
        var count = 0
        result.runs.forEach { batch ->
            batch.run.gaps.filter { it.afterMs == null || it.beforeMs == null }
                .forEach { unbounded += batch.run.runId to it }
            count += batch.sessions.size
            batch.sessions.forEach { session ->
                require(session.durationMs > 0) { "non-positive session" }
                durations[session.state] = durations.getValue(session.state) + session.durationMs
                if (session.state == ActivityClass.ACTIVE) {
                    val app = requireNotNull(session.app) { "active session missing application" }
                    applicationMs[app] = (applicationMs[app] ?: 0L) + session.durationMs
                    applicationSessions[app] = (applicationSessions[app] ?: 0) + 1
                }
            }
        }
        val active = durations.getValue(ActivityClass.ACTIVE)
        val apps = applicationMs.entries.sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { it.key })
            .map { (app, ms) -> ApplicationUsage(app, ms, ms.toDouble() / active, applicationSessions.getValue(app)) }
        return ActivitySummary(
            active, durations.getValue(ActivityClass.IDLE), durations.getValue(ActivityClass.LOCKED),
            durations.getValue(ActivityClass.SUSPENDED), durations.getValue(ActivityClass.UNKNOWN),
            count, result.runs.size, apps, result.diagnostics, unbounded,
        )
    }
}
